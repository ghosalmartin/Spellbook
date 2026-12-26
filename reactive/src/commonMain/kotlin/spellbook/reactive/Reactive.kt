package spellbook.reactive

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import spellbook.Compute
import spellbook.ComputeException
import spellbook.Context
import spellbook.Keyword
import spellbook.Shape
import spellbook.Signature
import spellbook.jsonEquals
import spellbook.jsonHash
import spellbook.keyword
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.random.Random
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** A route into a store: string keys into maps and integer indices into lists. */
public typealias Route = List<Any>

/**
 * Where `from` reads: a stream of the value at a route. It emits the current value, if there is one, then every
 * change; null means there is nothing there. Until it first emits, the value is loading. If it ends or throws, `from`
 * fails at that route, so a `default` applies, until the expression stops reading it.
 *
 * AnySubscripts' `Store` and `Pond` fit in a line:
 * ```kotlin
 * val source = Source { route -> flow { emitAll(store.stream(Route(*route.toTypedArray()))) } }
 * ```
 */
public fun interface Source {
    public fun stream(route: Route): Flow<Any?>
}

/** What an expression computes to, as it changes. */
public sealed interface Computed {
    /** A value. */
    public data class Value(val value: Any?) : Computed {
        override fun equals(other: Any?): Boolean = other is Value && jsonEquals(value, other.value)
        override fun hashCode(): Int = jsonHash(value)
    }

    /** Some value the expression needs hasn't arrived, and there's no `default` to show meanwhile. */
    public data class Loading(val exception: ComputeException) : Computed {
        override fun equals(other: Any?): Boolean = other is Loading && exception.message == other.exception.message
        override fun hashCode(): Int = exception.message.hashCode()
    }

    /** The expression failed, and has no `default`. */
    public data class Failed(val exception: ComputeException) : Computed {
        override fun equals(other: Any?): Boolean = other is Failed && exception.message == other.exception.message
        override fun hashCode(): Int = exception.message.hashCode()
    }
}

/**
 * Computes expressions that read a store with `from`, and computes them again whenever what they read changes.
 *
 * `{"{returns}": {"from": ["user", "tier"]}}` is the value at that route. Its dependencies are whatever it read last
 * time, found as it runs, so they are never declared and can't fall out of step: an `either` that switches branch
 * stops listening to the branch it left.
 *
 * A route for which [expressionsAt] is true may hold an expression. It is computed once for everything that reads it,
 * while anything does, and what reads it computes again only when its value changes. A route inside one, such as
 * `screens.home.rails` when `screens.home` holds the expression, reads into its value. Stored expressions read other
 * routes in turn, so a store can define values in terms of other values; a cycle among them fails. Elsewhere an
 * expression in the store is only data, so that values from users can't run.
 *
 * Every route of the store is subscribed to once, however many expressions read it. A change is taken through
 * everything it affects before any stream emits, each value computed at most once and only after what it reads, so a
 * stream never shows a mix of values from before and after a change.
 *
 * New subscriptions are given until [settle] passes with nothing delivered (and at most twenty times that) to deliver
 * what the store already holds before a stream says it is loading, so that an expression whose values are there
 * doesn't stream a moment of loading first, nor a `default` meant for while it loads.
 *
 * `http` fetches through [http], the app's own client, and is the response once it comes: loading meanwhile, failing
 * if none comes. A request is sent once for everything that reads it, while anything does, like a route of the store:
 * when what an expression asks for changes, the new request is sent and the old one dropped. Without [http], `http`
 * fails. A request with an `action` tells [events] when it starts and how it ends.
 *
 * `socket` listens on a WebSocket through [sockets], and is the latest message, computing again with each one. A socket
 * is opened once for everything that reads it, sends what its readers ask it to send, opens again after a while when
 * it closes or fails, and is closed when nothing reads it. [send] sends on it from outside, as for an action.
 *
 * A response computes again whatever reads it, as it comes, so an expression that reads many requests, such as one
 * for each element of a list, computes again once for each response. With [coalesce] above zero, the responses that
 * come within that long of the first, while others are still on their way, are taken together and computed once; the
 * first waits that long at most, and nothing else waits at all: a change in the store, a message on a socket or a new
 * stream is computed as it comes, with the responses so far. Zero, as it is unless given, takes each as it comes.
 *
 * [remotes] is the route in the store of remote routes: `[{"route": ["api", "programme", "{id}"], "data": …}]`. A route
 * at or beneath one that matches a pattern is served by its `data`, an expression computed with what the pattern
 * captured as `item` (`{"id": "abc"}` for `["api", "programme", "abc"]`), once for everything that reads it while
 * anything does. A remote route takes precedence over the store; the definitions themselves are only read, never run.
 *
 * [events] hears what expressions do beyond computing a value, such as `<action>.request.started`. It is called from
 * [scope], and what it does never changes what is computed: hand the event off rather than work on it there.
 *
 * The work runs in one coroutine in [scope], started by the first stream; cancel the scope to stop it, which ends
 * every stream, and after which [send] returns false.
 */
public class Reactive(
    private val source: Source,
    private val keywords: Map<String, Keyword> = Compute.standard,
    private val expressionsAt: (Route) -> Boolean = { false },
    private val settle: Duration = 100.milliseconds,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val http: Http? = null,
    private val sockets: Sockets? = null,
    private val remotes: Route? = null,
    private val coalesce: Duration = Duration.ZERO,
    private val events: (name: String, context: Map<String, Any?>) -> Unit = { _, _ -> },
) {

    init {
        require(FROM !in keywords) { "The keywords already have a `$FROM`, which this would replace" }
        require(HTTP !in keywords) { "The keywords already have an `$HTTP`, which this would replace" }
        require(SOCKET !in keywords) { "The keywords already have a `$SOCKET`, which this would replace" }
    }

    /** The keywords expressions may use here, `from`, `http` and `socket` included, as for [spellbook.Schema.of]. */
    public val vocabulary: Map<String, Keyword> get() = keywords + (FROM to graph.from) + (HTTP to graph.httpKeyword) + (SOCKET to graph.socketKeyword)

    private val inbox = Channel<Message>(Channel.UNLIMITED)
    private val graph = Graph()
    private val started by lazy {
        // However the work ends, cancelled with its scope or before it ever ran, nothing will read the inbox again:
        // closing it makes send and stream give up rather than wait for ever.
        scope.launch { graph.run() }.also { job -> job.invokeOnCompletion { shut() } }
    }

    private fun shut() {
        inbox.close()
        while (true) {
            when (val message = inbox.tryReceive().getOrNull() ?: break) {
                is Message.Send -> message.sent.complete(false)
                is Message.Watch -> message.root.out.close()
                else -> Unit
            }
        }
    }

    /**
     * Streams what [expression] computes to: once when collected, then whenever it changes. Updates that arrive
     * together are computed together, once. A collector that falls behind gets the latest value.
     */
    public fun stream(expression: Any?): Flow<Computed> = streaming(expression, NoElement)

    /**
     * Streams what [expression] computes to with [element] as the current element, for `item` to read: what an
     * action does with the component it was tapped on, say.
     */
    public fun stream(expression: Any?, element: Any?): Flow<Computed> = streaming(expression, element)

    /**
     * Sends [message] on every socket to [url] that expressions read, such as for an action that content runs: text as
     * it is, or any other value as JSON. A socket that is reconnecting sends it once it is open again. False if no
     * expression reads a socket to [url], or once [scope] is cancelled.
     */
    public suspend fun send(url: String, message: Any?): Boolean {
        val text = message as? String ?: Json.write(message)
        started.start()
        val sent = CompletableDeferred<Boolean>()
        try {
            inbox.send(Message.Send(url, text, sent))
        } catch (e: ClosedSendChannelException) {
            return false
        }
        return sent.await()
    }

    /** Each collection is a stream of its own, so a flow can be collected again, and by more than one collector. */
    private fun streaming(expression: Any?, element: Any?): Flow<Computed> = flow {
        val root = Root(expression, element)
        started.start()
        try {
            inbox.send(Message.Watch(root))
        } catch (e: ClosedSendChannelException) {
            // The scope is cancelled: there is nothing to stream.
            return@flow
        }
        try {
            for (computed in root.out) emit(computed)
        } finally {
            inbox.trySend(Message.Unwatch(root))
        }
    }

    private sealed interface Message {
        class Watch(val root: Root) : Message
        class Unwatch(val root: Root) : Message
        class Deliver(val feed: Feed, val delivery: Delivery) : Message
        class Expired(val window: Int) : Message
        /** The time to gather responses in, begun as [gathering], has passed. */
        class Gathered(val gathering: Int) : Message
        /** A socket has messages in [Socket.received]. */
        class Received(val socket: Socket) : Message
        class Send(val url: String, val text: String, val sent: CompletableDeferred<Boolean>) : Message
    }

    /**
     * Something whose value others read: a store route, a stored expression, whether a route holds one, or a stream's
     * expression. [changedAt] and [computedAt] are batch numbers, so that what reads a value can tell whether it has
     * changed since.
     */
    private abstract class Node {
        val reads = LinkedHashSet<Node>()
        val readers = HashSet<Node>()
        var changedAt = 0L
        var computedAt = 0L
        var verifiedAt = -1L
        var stale = false

        /** Whether it waits for something the store may yet deliver, as found in the batch [waitsAt]. */
        var waits = false
        var waitsAt = -1L
        var walking = false

        /** The requests and sockets it asked for when last computed, and those it asks for as it computes now. */
        var frozen: Map<Asking, Frozen> = emptyMap()
        var freezing: HashMap<Asking, Frozen>? = null
    }

    /** Where in a node's expression a request or socket is asked for: the spec, by identity, and the current element. */
    private class Asking(val spec: Any?, val element: Any?) {
        // Worked out once, from the first levels of the element only: hashing all of a large element, for every
        // request asked for with it, cost far more than asking did.
        private val hash = elementHash(element)
        override fun equals(other: Any?): Boolean = other is Asking && spec === other.spec && hash == other.hash && jsonEquals(element, other.element)
        override fun hashCode(): Int = hash
    }

    /** A request or socket as asked for, what was read to ask for it, and the batch in which it was. */
    private class Frozen(val asked: Any, val reads: Set<Node>, val at: Long)

    /** Something delivered from outside, by a coroutine of its own: a store route, or a response. */
    private abstract class Feed : Node() {
        var job: Job? = null
        var delivery: Delivery? = null
        var givenUp = false
        val pending get() = delivery == null && !givenUp
    }

    /** A route's subscription to the store. */
    private class Subscription(val route: Route) : Feed()

    /** A request `http` makes, made once for everything that reads it. */
    private class Fetch(val fetching: Fetching) : Feed()

    /**
     * A socket `socket` opens, once for everything that reads it. [sends] is what each reader asks it to send, and
     * [wanted] all of that, for the connection to send what is new; [outbox] is what [send] sends, and [unsent] a
     * message from it whose sending failed, to send first on the next connection. [history] holds the latest [keep]
     * messages.
     *
     * Messages wait in [received] until the graph takes them, and only the latest [SocketSpec.MAX_ACCUMULATE] are
     * kept, which is all that `accumulate` can ask for, so that a socket that floods faster than expressions compute
     * can't fill memory. [signalled] is whether the graph has been told there are some, so that it is told once
     * however many arrive.
     */
    private class Socket(val connecting: Connecting) : Feed() {
        val sends = HashMap<Node, LinkedHashSet<String>>()
        val wanted = MutableStateFlow<List<String>>(emptyList())
        /** What [wanted] holds, to ask whether a message is in it without reading all of it. */
        var wantedSet: Set<String> = emptySet()
        val outbox = Channel<String>(Channel.UNLIMITED)
        var unsent: String? = null
        val received = Channel<Any?>(SocketSpec.MAX_ACCUMULATE, BufferOverflow.DROP_OLDEST)
        val signalled = MutableStateFlow(false)
        val history = ArrayDeque<Any?>()
        var keep = 1

        fun publish() {
            val all = LinkedHashSet<String>()
            for (texts in sends.values) all += texts
            wantedSet = all
            wanted.value = all.toList()
        }

        /** Adds [texts] to [wanted] now, for a connection that opens before [publish] is next called. */
        fun want(texts: List<String>) {
            if (wantedSet.containsAll(texts)) return
            val all = LinkedHashSet(wanted.value)
            all += texts
            wantedSet = all
            wanted.value = all.toList()
        }
    }

    /** Which remote route serves a route, if any: decided by the definitions, so it changes when they do. */
    private class Match(val route: Route) : Node() {
        var result: Result = Result.Waiting("Waiting for $route")
    }

    /** A remote route's value: its definition's `data` computed with what its pattern captured as `item`. */
    private class Remote(val route: Route) : Node() {
        var result: Result = Result.Waiting("Waiting for $route")
    }

    /** A remote route that serves a route: the route that matched its pattern, and what the pattern captured. */
    private class Matched(val route: Route, val item: Map<String, Any?>, val data: Any?) {
        override fun equals(other: Any?): Boolean = other is Matched && route == other.route && jsonEquals(item, other.item) && jsonEquals(data, other.data)
        override fun hashCode(): Int = route.hashCode() * 31 + jsonHash(item)
    }

    /** The value at a route where expressions are allowed: what its expression computes to, or what it holds. */
    private class Stored(val route: Route) : Node() {
        var result: Result = Result.Waiting("Waiting for $route")
    }

    /** Whether a route holds an expression, for what reads a route beneath it; changes beneath it don't matter. */
    private class Probe(val route: Route) : Node() {
        var result: Result = Result.Waiting("Waiting for $route")
    }

    /** A stream's expression. */
    private class Root(val expression: Any?, val element: Any?) : Node() {
        val out = Channel<Computed>(Channel.CONFLATED)
        var result: Computed? = null
        var sent: Computed? = null
    }

    /** What a route or stored expression holds, as what reads it sees it. */
    private sealed interface Result {
        data class Ok(val value: Any?) : Result {
            override fun equals(other: Any?): Boolean = other is Ok && jsonEquals(value, other.value)
            override fun hashCode(): Int = jsonHash(value)
        }
        data class Waiting(val message: String) : Result
        data class Bad(val message: String) : Result
    }

    /** Everything below runs in the one coroutine that [run] runs in. */
    private inner class Graph {
        private val subscriptions = HashMap<Route, Subscription>()
        private val stored = HashMap<Route, Stored>()
        private val probes = HashMap<Route, Probe>()
        private val fetches = HashMap<Fetching, Fetch>()
        private val sockets = HashMap<Connecting, Socket>()
        private val matches = HashMap<Route, Match>()
        private val remoteValues = HashMap<Route, Remote>()
        private val roots = LinkedHashSet<Root>()
        private val computing = ArrayList<Node>()
        /** What each request or socket being asked for reads, innermost last, as [frozen] finds it. */
        private val tracking = ArrayList<HashSet<Node>>()
        private val unread = LinkedHashSet<Node>()
        /** Sockets whose readers have changed what they ask to send, published once when the batch is done. */
        private val republish = LinkedHashSet<Socket>()
        private var batch = 0L
        private var pending = 0
        private var window = 0
        private var open = false
        private var expiry: Job? = null
        /** Whether a response has come in this batch, and how many times responses have been gathered. */
        private var responded = false
        private var gathering = 0
        val from: Keyword = keyword(
            Signature(
                "The value at a route in the store, kept up to date: the expression computes again when it changes. Where the store allows, a value that is itself an expression is computed, and a route inside one reads into its value.",
                Shape.keyPath(),
                computed = true,
            ),
        ) { spec -> read(spec) }

        val httpKeyword: Keyword = keyword(HttpSpec.signature) { spec -> fetch(spec) }

        val socketKeyword: Keyword = keyword(SocketSpec.signature) { spec -> listen(spec) }

        private val engine = Compute(keywords + (FROM to from) + (HTTP to httpKeyword) + (SOCKET to socketKeyword))

        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        suspend fun run() {
            try {
                while (true) {
                    // A select, not a timeout around receive, which can lose a message received as the time runs out.
                    val first = if (open) select { inbox.onReceive { it }; onTimeout(settle) { Message.Expired(window) } } else inbox.receive()
                    batch++
                    responded = false
                    handle(first)
                    while (true) handle(inbox.tryReceive().getOrNull() ?: break)
                    if (responded && coalesce > Duration.ZERO) gather()
                    for (root in roots) pull(root)
                    if (!open && pending > 0) {
                        open = true
                        val opened = ++window
                        expiry = scope.launch { delay(settle * MAX_SETTLE_WINDOWS); inbox.send(Message.Expired(opened)) }
                    }
                    if (open && pending == 0) close()
                    for (root in roots) {
                        val result = root.result ?: continue
                        if (result != root.sent && (pending == 0 || !waiting(root))) {
                            root.sent = result
                            root.out.trySend(result)
                        }
                    }
                    collect()
                    // Once for each socket, however many of its readers computed again: each reader publishing for
                    // itself read what every other reader sends, every time.
                    for (socket in republish) socket.publish()
                    republish.clear()
                }
            } finally {
                for (root in roots) root.out.close()
                for (subscription in subscriptions.values) subscription.job?.cancel()
                for (fetch in fetches.values) fetch.job?.cancel()
                for (socket in sockets.values) socket.job?.cancel()
                // What is still waiting in the inbox is answered as the work completes, in shut.
            }
        }

        /**
         * Takes the responses that come within [coalesce], while requests are still on their way, into this batch, so
         * that what reads many requests computes once for the responses that come together, not once for each. Only
         * responses are waited for: anything else that comes, a change in the store, a message on a socket or a new
         * stream, is taken and ends the wait, so that it is never held up. Nor is a request waited for once it has
         * been given up as loading.
         */
        private suspend fun gather() {
            val mine = ++gathering
            val timer = scope.launch { delay(coalesce); inbox.send(Message.Gathered(mine)) }
            try {
                while (fetches.values.any { it.pending }) {
                    val message = inbox.receive()
                    handle(message)
                    if (!(message is Message.Deliver && message.feed is Fetch)) break
                }
            } finally {
                timer.cancel()
            }
        }

        private fun handle(message: Message) {
            when (message) {
                is Message.Gathered -> Unit
                is Message.Watch -> {
                    roots += message.root
                    message.root.stale = true
                }
                is Message.Unwatch -> if (roots.remove(message.root)) forget(message.root)
                is Message.Deliver -> {
                    val feed = message.feed
                    if (!live(feed)) return
                    if (feed is Fetch) responded = true
                    if (feed.pending) pending--
                    val before = feed.delivery
                    feed.delivery = message.delivery
                    // The remote routes are compared in full: every route read is matched against them again when
                    // they change, which costs far more than finding that a store sent the same ones again.
                    val delivery = message.delivery
                    val sameRemotes = feed is Subscription && feed.route == remotes && before is Delivery.Raw && delivery is Delivery.Raw &&
                        jsonEquals(before.value, delivery.value)
                    if (before == null || !(sameRemotes || before.same(delivery))) {
                        feed.changedAt = batch
                        stale(feed)
                    }
                }
                is Message.Received -> {
                    val socket = message.socket
                    if (!live(socket)) return
                    // Cleared before taking what has arrived, so that a message arriving meanwhile signals again.
                    socket.signalled.value = false
                    var any = false
                    while (true) {
                        val received = socket.received.tryReceive()
                        if (!received.isSuccess) break
                        socket.history.addLast(received.getOrNull())
                        any = true
                    }
                    if (!any) return
                    if (socket.pending) pending--
                    while (socket.history.size > socket.keep) socket.history.removeFirst()
                    socket.delivery = Delivery.Raw(null)
                    socket.changedAt = batch
                    stale(socket)
                }
                is Message.Send -> {
                    val open = sockets.values.filter { it.connecting.request.url == message.url }
                    for (socket in open) socket.outbox.trySend(message.text)
                    message.sent.complete(open.isNotEmpty())
                }
                is Message.Expired -> if (open && message.window == window) {
                    // Whatever hasn't come by now is loading.
                    for (feed in subscriptions.values + fetches.values + sockets.values) if (feed.pending) {
                        feed.givenUp = true
                        pending--
                        // Which remote routes there are is decided now: none, until some arrive. And a route asked
                        // whether it holds an expression doesn't, until something arrives there.
                        if (feed is Subscription && (feed.route == remotes || feed.readers.any { it is Probe })) {
                            feed.changedAt = batch
                            stale(feed)
                        }
                    }
                    close()
                }
            }
        }

        /** Whether [feed] is still the one for its route or request, rather than one since dropped. */
        private fun live(feed: Feed): Boolean = when (feed) {
            is Subscription -> subscriptions[feed.route] === feed
            is Fetch -> fetches[feed.fetching] === feed
            is Socket -> sockets[feed.connecting] === feed
            else -> false
        }

        private fun close() {
            open = false
            expiry?.cancel()
        }

        /** Marks everything that reads [node], however indirectly, to be checked. */
        private fun stale(node: Node) {
            for (reader in node.readers) if (!reader.stale) {
                reader.stale = true
                stale(reader)
            }
        }

        /**
         * Whether [node] reads, however indirectly, a route the store may yet deliver. Found once a batch for each
         * node, however many streams read it: every stream walking all it reads, every batch, cost the streams times
         * what they share.
         */
        private fun waiting(node: Node): Boolean {
            if (node is Feed) return node.pending
            if (node.waitsAt == batch) return node.waits
            // Reading round a cycle, which fails, comes back to a node still being walked: it adds nothing here, but
            // an answer of no that left it out isn't kept, as it may be yes once that node is walked through.
            if (node.walking) {
                unsure = true
                return false
            }
            node.walking = true
            val unsureBefore = unsure
            unsure = false
            var waits = false
            for (read in node.reads) if (waiting(read)) {
                waits = true
                break
            }
            node.walking = false
            if (waits || !unsure) {
                node.waits = waits
                node.waitsAt = batch
            }
            unsure = unsure || unsureBefore
            return waits
        }

        private var unsure = false

        /** Brings [node] up to date: computes it again if anything it read has changed since it last did. */
        private fun pull(node: Node) {
            if (node is Feed || node.verifiedAt == batch || node in computing) return
            if (node.computedAt == 0L || (node.stale && changed(node))) compute(node)
            node.stale = false
            node.verifiedAt = batch
        }

        private fun changed(node: Node): Boolean {
            for (read in node.reads.toList()) {
                if (read in computing) return true
                pull(read)
                if (read.changedAt > node.computedAt) return true
            }
            return false
        }

        private fun compute(node: Node) {
            val before = node.reads.toList()
            node.reads.clear()
            // What it asks sockets to send is found again as it computes.
            for (read in before) if (read is Socket) read.sends.remove(node)
            computing += node
            node.freezing = HashMap()
            val changed = try {
                when (node) {
                    is Root -> {
                        val result = try {
                            Computed.Value(if (node.element === NoElement) engine.compute(node.expression) else engine.compute(node.expression, node.element))
                        } catch (e: ComputeException) {
                            if (e.loading) Computed.Loading(e) else Computed.Failed(e)
                        }
                        (result != node.result).also { node.result = result }
                    }
                    is Stored -> computeStored(node).let { result -> (result != node.result).also { node.result = result } }
                    is Probe -> computeProbe(node).let { result -> (result != node.result).also { node.result = result } }
                    is Match -> computeMatch(node).let { result -> (result != node.result).also { node.result = result } }
                    is Remote -> computeRemote(node).let { result -> (result != node.result).also { node.result = result } }
                    else -> false
                }
            } finally {
                computing.removeAt(computing.lastIndex)
                // What it no longer asks for is forgotten.
                node.frozen = node.freezing ?: emptyMap()
                node.freezing = null
            }
            for (read in before) if (read !in node.reads) {
                read.readers -= node
                unread += read
            }
            for (read in node.reads) read.readers += node
            for (read in before) if (read is Socket) republish += read
            for (read in node.reads) if (read is Socket) republish += read
            if (changed || node.computedAt == 0L) node.changedAt = batch
            node.computedAt = batch
        }

        private fun computeStored(node: Stored): Result = when (val delivery = depend(subscription(node.route)).delivery) {
            null -> Result.Waiting("Waiting for ${node.route}")
            is Delivery.Ended -> Result.Bad(delivery.reason(node.route))
            is Delivery.Raw -> {
                val value = delivery.value
                when {
                    value == null -> Result.Bad("Nothing at ${node.route}")
                    !value.isExpression() -> Result.Ok(value)
                    else -> try {
                        Result.Ok(engine.compute(value))
                    } catch (e: ComputeException) {
                        if (e.loading) Result.Waiting(e.message) else Result.Bad(e.message)
                    }
                }
            }
        }

        private fun computeProbe(node: Probe): Result = when (val delivery = depend(subscription(node.route)).delivery) {
            // A source that gives nothing for this route has nothing there, and so no expression.
            null -> if (subscriptions[node.route]?.givenUp == true) Result.Ok(false) else Result.Waiting("Waiting for ${node.route}")
            is Delivery.Raw -> Result.Ok(delivery.value.isExpression())
            is Delivery.Ended -> Result.Ok(false)
        }

        private fun computeMatch(node: Match): Result {
            val route = remotes ?: return Result.Ok(null)
            val subscription = depend(subscriptions[route] ?: subscription(route))
            val definitions = when (val delivery = subscription.delivery) {
                null -> return if (subscription.givenUp) Result.Ok(null) else Result.Waiting("Waiting for the remote routes at $route")
                else -> definitions(delivery)
            }
            // The shortest route that matches decides, as the outermost stored expression does; then the first pattern.
            for (n in 1..node.route.size) {
                val prefix = node.route.subList(0, n)
                for (definition in definitions) {
                    if (definition.pattern.size != n) continue
                    val item = definition.capture(prefix) ?: continue
                    return Result.Ok(Matched(prefix, item, definition.data))
                }
            }
            return Result.Ok(null)
        }

        private var definitionsFrom: Delivery? = null
        private var definitions: List<RemoteRoute> = emptyList()

        /** The remote routes [delivery] defines, read once for every route matched against them. */
        private fun definitions(delivery: Delivery): List<RemoteRoute> {
            if (delivery !== definitionsFrom) {
                definitionsFrom = delivery
                definitions = ((delivery as? Delivery.Raw)?.value as? List<*>).orEmpty().mapNotNull { RemoteRoute.of(it) }
            }
            return definitions
        }

        private fun computeRemote(node: Remote): Result {
            val match = depend(matches.getOrPut(node.route) { Match(node.route) }).result
            val matched = (match as? Result.Ok)?.value as? Matched
            if (matched == null || matched.route != node.route) return match as? Result.Waiting ?: Result.Bad("No remote route at ${node.route}")
            return try {
                Result.Ok(engine.compute(matched.data, matched.item))
            } catch (e: ComputeException) {
                if (e.loading) Result.Waiting(e.message) else Result.Bad(e.message)
            }
        }

        /** Records that what is computing reads [node], and brings it up to date. */
        private fun <N : Node> depend(node: N): N {
            computing.lastOrNull()?.reads?.add(node)
            for (reads in tracking) reads += node
            pull(node)
            return node
        }

        private fun subscription(route: Route): Subscription = subscriptions.getOrPut(route) {
            Subscription(route).also { subscription ->
                pending++
                // Started at once, here, so that a value the store already holds is in the inbox before this batch
                // ends and is computed without waiting for another turn. After that it runs on the scope's dispatcher,
                // so a slow source, or one being cancelled, holds up only itself, never the graph or the canceller.
                subscription.job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    val ended = try {
                        source.stream(route).collect { inbox.send(Message.Deliver(subscription, Delivery.Raw(it))) }
                        Delivery.Ended(null)
                    } catch (e: CancellationException) {
                        // Cancelled from outside: nothing to say. From inside, such as a timeout in the source: ended.
                        if (!currentCoroutineContext().isActive) throw e
                        Delivery.Ended(e)
                    } catch (e: Exception) {
                        Delivery.Ended(e)
                    }
                    inbox.send(Message.Deliver(subscription, ended))
                }
            }
        }

        /** Stops reading what nothing reads any more, and unsubscribes from routes nothing reads. */
        private fun forget(node: Node) {
            node.frozen = emptyMap()
            for (read in node.reads) {
                read.readers -= node
                unread += read
                if (read is Socket && read.sends.remove(node) != null) republish += read
            }
            node.reads.clear()
        }

        private fun collect() {
            while (unread.isNotEmpty()) {
                val node = unread.first()
                unread.remove(node)
                if (node.readers.isNotEmpty()) continue
                when (node) {
                    is Subscription -> if (subscriptions[node.route] === node) {
                        subscriptions.remove(node.route)
                        node.job?.cancel()
                        if (node.pending) pending--
                    }
                    is Stored -> if (stored[node.route] === node) stored.remove(node.route)
                    is Probe -> if (probes[node.route] === node) probes.remove(node.route)
                    is Fetch -> if (fetches[node.fetching] === node) {
                        fetches.remove(node.fetching)
                        node.job?.cancel()
                        if (node.pending) pending--
                    }
                    is Socket -> if (sockets[node.connecting] === node) {
                        sockets.remove(node.connecting)
                        node.job?.cancel()
                        node.outbox.close()
                        if (node.pending) pending--
                    }
                    is Match -> if (matches[node.route] === node) matches.remove(node.route)
                    is Remote -> if (remoteValues[node.route] === node) remoteValues.remove(node.route)
                }
                forget(node)
            }
        }

        /** What a stored expression or route holds, after checking that reading it wouldn't close a cycle. */
        private fun Context.result(node: Node, route: Route): Result {
            if (node in computing) {
                val from = computing.indexOf(node)
                val cycle = computing.subList(from, computing.size).map { (it as? Stored)?.route ?: (it as? Remote)?.route } + listOf(route)
                // Built now, not lazily: the stack will have changed by the time a lazy reason is read.
                computing.last().reads.add(node)
                fail("Cycle: ${cycle.filterNotNull().joinToString(" → ")}")
            }
            depend(node)
            return when (node) {
                is Stored -> node.result
                is Probe -> node.result
                is Remote -> node.result
                is Match -> node.result
                is Subscription -> when (val delivery = node.delivery) {
                    null -> Result.Waiting("Waiting for $route")
                    is Delivery.Raw -> delivery.value?.let { Result.Ok(it) } ?: Result.Bad("Nothing at $route")
                    is Delivery.Ended -> Result.Bad(delivery.reason(route))
                }
                else -> error("Not readable")
            }
        }

        private fun Context.unwrap(result: Result): Any? = when (result) {
            is Result.Ok -> result.value
            is Result.Waiting -> loading(result.message)
            is Result.Bad -> fail(result.message)
        }

        private fun Context.read(spec: Any?): Any? {
            val route = list(spec).map { key ->
                when (key) {
                    is String -> key
                    is Number -> key.toInt().takeIf { it.toDouble() == key.toDouble() && it >= 0 } ?: fail { "Bad index $key" }
                    else -> fail { "Bad key ${key ?: "null"}" }
                }
            }
            // A remote route serves the routes at and beneath it, before the store is asked.
            if (remotes != null && !route.startsWith(remotes)) {
                when (val match = result(matches.getOrPut(route) { Match(route) }, route)) {
                    is Result.Waiting -> loading(match.message)
                    is Result.Ok -> (match.value as? Matched)?.let { matched ->
                        val inside = unwrap(result(remoteValues.getOrPut(matched.route) { Remote(matched.route) }, matched.route))
                            .lookup(route.subList(matched.route.size, route.size))
                        return if (inside === Absent) fail("Nothing at $route") else inside
                    }
                    is Result.Bad -> Unit
                }
            }
            // A route inside a stored expression reads into what it computes to: the outermost one decides. Every
            // route is read before any is waited for, so that one evaluation finds them all.
            var unknown: String? = null
            for (n in 1 until route.size) {
                val prefix = route.subList(0, n)
                if (!expressionsAt(prefix)) continue
                when (val holds = result(probes.getOrPut(prefix) { Probe(prefix) }, prefix)) {
                    is Result.Waiting -> if (unknown == null) unknown = holds.message
                    is Result.Ok -> if (holds.value == true && unknown == null) {
                        val inside = unwrap(result(stored.getOrPut(prefix) { Stored(prefix) }, prefix)).lookup(route.subList(n, route.size))
                        return if (inside === Absent) fail("Nothing at $route") else inside
                    }
                    is Result.Bad -> Unit
                }
            }
            val whole = if (expressionsAt(route)) result(stored.getOrPut(route) { Stored(route) }, route)
            else result(subscriptions[route] ?: subscription(route), route)
            if (unknown != null) loading(unknown)
            return unwrap(whole)
        }

        /** The response to the request [spec] describes, fetched once for everything that reads it. */
        private fun Context.fetch(spec: Any?): Any? {
            val client = http ?: fail("No Http was given to Reactive, so `$HTTP` can't fetch")
            val fetching = frozen(spec) { with(HttpSpec) { fetching(spec) } }
            val fetch = depend(fetches[fetching] ?: fetch(fetching, client))
            return when (val delivery = fetch.delivery) {
                null -> loading("Waiting for $fetching")
                is Delivery.Raw -> delivery.value
                is Delivery.Ended -> fail("$fetching failed: ${delivery.error?.let { it.message ?: it::class.simpleName }}")
            }
        }

        /**
         * What [spec] asks for, as [ask] computes it, or what it asked for last time if nothing it read has changed
         * since. A request or socket with a random `uuid`, a `random` number or the time `now` in it would otherwise
         * be a new one every time what reads it computes again, and so every response, or every message, would ask
         * for another, for ever. Kept like this, what is impure is drawn afresh only when something else the request
         * reads changes.
         */
        @Suppress("UNCHECKED_CAST")
        private fun <T : Any> Context.frozen(spec: Any?, ask: Context.() -> T): T {
            val reader = computing.lastOrNull() ?: return ask()
            val reads = HashSet<Node>()
            tracking += reads
            val asked = try {
                ask()
            } finally {
                tracking.removeAt(tracking.lastIndex)
            }
            val key = Asking(spec, if (hasElement) element else NoElement)
            val before = reader.frozen[key]
            // Asked for differently from the same inputs: the difference can only be what is impure, so it is kept.
            val same = before != null && before.asked != asked && before.reads == reads && reads.all { it.changedAt <= before.at }
            val kept = if (same) before!! else Frozen(asked, reads, batch)
            reader.freezing?.put(key, kept)
            return kept.asked as T
        }

        /** The latest message from the socket [spec] describes, opened once for everything that reads it. */
        private fun Context.listen(spec: Any?): Any? {
            val client = this@Reactive.sockets ?: fail("No Sockets was given to Reactive, so `$SOCKET` can't connect")
            val listening = frozen(spec) { with(SocketSpec) { listening(spec) } }
            val socket = depend(sockets[listening.connecting] ?: open(listening.connecting, client))
            computing.lastOrNull()?.let { reader -> socket.sends.getOrPut(reader) { LinkedHashSet() } += listening.sends }
            // Added as it is asked for, so that what it sends on opening is already there; never taken away while the
            // reader computes, when what it asked for before is still being asked for again, or it would be sent again.
            socket.want(listening.sends)
            val accumulate = listening.accumulate
            if (accumulate != null && accumulate > socket.keep) socket.keep = accumulate
            return when (val delivery = socket.delivery) {
                null -> loading("Waiting for a message from ${listening.connecting}")
                is Delivery.Ended -> fail(delivery.error?.message ?: "${listening.connecting} closed")
                is Delivery.Raw -> if (accumulate == null) socket.history.last() else socket.history.toList().takeLast(accumulate)
            }
        }

        private fun open(connecting: Connecting, client: Sockets): Socket = Socket(connecting).also { socket ->
            sockets[connecting] = socket
            pending++
            socket.job = scope.launch {
                val request = connecting.request
                fun event(phase: String, vararg context: Pair<String, Any?>) {
                    val action = connecting.action ?: return
                    emit("$action.socket.$phase", mapOf("url" to request.url) + context)
                }
                var attempt = 0
                while (true) {
                    // While the app says not to be connected, such as in the background, wait, keeping the last value.
                    // Coming back is a fresh start, so the backoff starts again too.
                    if (!connectedFlow.value) {
                        connectedFlow.first { it }
                        attempt = 0
                    }
                    var connection: SocketConnection? = null
                    var opened: TimeMark? = null
                    var count = 0
                    val ended = try {
                        val open = client.connect(request)
                        connection = open
                        opened = TimeSource.Monotonic.markNow()
                        event("opened")
                        coroutineScope {
                            val pausing = launch { connectedFlow.first { !it }; throw SocketPaused() }
                            val sending = launch {
                                // What readers ask to send goes first, on every connection, so that a subscription is
                                // in place before anything sent from outside; then again whenever it changes.
                                val first = socket.wanted.value
                                var previous: Set<String> = first.toHashSet()
                                for (text in first) open.send(text)
                                launch {
                                    socket.wanted.collect { wanted ->
                                        for (text in wanted) if (text !in previous) open.send(text)
                                        previous = wanted.toHashSet()
                                    }
                                }
                                // A message is kept until it is sent, so that one whose sending fails is sent on the
                                // next connection rather than lost.
                                socket.unsent?.let { text ->
                                    open.send(text)
                                    socket.unsent = null
                                }
                                for (text in socket.outbox) {
                                    socket.unsent = text
                                    open.send(text)
                                    socket.unsent = null
                                }
                            }
                            open.incoming.collect { text ->
                                if (text.length > MAX_SOCKET_MESSAGE) throw SocketMessageTooLong(text.length)
                                count++
                                event("message", "count" to count)
                                socket.received.trySend(SocketSpec.parsed(text))
                                if (socket.signalled.compareAndSet(expect = false, update = true)) inbox.send(Message.Received(socket))
                            }
                            sending.cancel()
                            pausing.cancel()
                        }
                        event("closed", "count" to count, "duration" to opened.elapsedNow().inWholeMilliseconds)
                        SocketClosed("${connecting.toString().replaceFirstChar { it.uppercase() }} closed")
                    } catch (e: SocketPaused) {
                        event("paused")
                        null
                    } catch (e: CancellationException) {
                        // Nothing reads it any more: closed on purpose.
                        if (!currentCoroutineContext().isActive) {
                            if (connection != null) event("closed")
                            throw e
                        }
                        event("failed", "error" to (e.message ?: e::class.simpleName))
                        e
                    } catch (e: Exception) {
                        event("failed", "error" to (e.message ?: e::class.simpleName))
                        e
                    } finally {
                        connection?.close()
                    }
                    // A connection that delivered a message, or stayed open a while, worked, so the backoff starts
                    // again. One that the server accepts and closes at once doesn't, or it would be opened every
                    // second for ever.
                    if (count > 0 || (opened != null && opened.elapsedNow() >= SOCKET_STABLE)) attempt = 0
                    // Paused, it closed on purpose: it opens again, at once, when connecting is allowed again.
                    if (ended == null) continue
                    inbox.send(Message.Deliver(socket, Delivery.Ended(ended)))
                    // From half the backoff to all of it, so that clients dropped together don't all come back together.
                    val backoff = (SOCKET_BACKOFF * (1 shl minOf(attempt, 5))).coerceAtMost(SOCKET_BACKOFF_MAX)
                    val wait = backoff * Random.nextDouble(0.5, 1.0)
                    attempt++
                    event("reconnecting", "attempt" to attempt, "delay" to wait.inWholeMilliseconds)
                    // The backoff is waited out, unless the app pauses and comes back meanwhile, which opens it again
                    // at once, as a fresh start.
                    val resumed = withTimeoutOrNull(wait) {
                        connectedFlow.first { !it }
                        connectedFlow.first { it }
                    }
                    if (resumed != null) attempt = 0
                }
            }
        }

        private fun fetch(fetching: Fetching, client: Http): Fetch = Fetch(fetching).also { fetch ->
            fetches[fetching] = fetch
            pending++
            fetch.job = scope.launch {
                val request = fetching.request
                val action = fetching.action
                val started = TimeSource.Monotonic.markNow()
                fun event(phase: String, status: Int? = null, error: String? = null) {
                    if (action == null) return
                    emit("$action.request.$phase", buildMap {
                        put("url", request.url)
                        put("method", request.method)
                        if (status != null) put("status", status)
                        if (error != null) put("error", error)
                        if (phase != "started") put("duration", started.elapsedNow().inWholeMilliseconds)
                    })
                }
                event("started")
                val delivery = try {
                    val timeout = request.timeout
                    val response = if (timeout == null) client.send(request)
                    else withTimeoutOrNull(timeout) { client.send(request) } ?: throw HttpTimeoutException(timeout)
                    val value = HttpSpec.value(request, response)
                    val error = value["error"] as String?
                    event(if (error == null) "succeeded" else "failed", response.status, error)
                    Delivery.Raw(value)
                } catch (e: CancellationException) {
                    // Cancelled from outside, because nothing reads it any more: nothing to deliver.
                    if (!currentCoroutineContext().isActive) {
                        event("cancelled")
                        throw e
                    }
                    event("failed", error = e.message ?: e::class.simpleName)
                    Delivery.Ended(e)
                } catch (e: Exception) {
                    event("failed", error = e.message ?: e::class.simpleName)
                    Delivery.Ended(e)
                }
                inbox.send(Message.Deliver(fetch, delivery))
            }
        }
    }

    /** Tells the app [name] happened, without letting what it does with it change anything here. */
    private fun emit(name: String, context: Map<String, Any?>) {
        try {
            events(name, context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // An event never changes what is computed.
        }
    }

    private class SocketClosed(message: String) : Exception(message)

    private class SocketPaused : Exception("paused")

    private class SocketMessageTooLong(length: Int) : Exception("A message of $length characters is longer than the most, $MAX_SOCKET_MESSAGE")

    private val connectedFlow = MutableStateFlow(true)

    /**
     * Whether sockets may be open: false closes every socket, keeping its latest value, with a `paused` event for
     * those with an action, and true opens them again. For an app going into the background and coming back.
     */
    public var connected: Boolean
        get() = connectedFlow.value
        set(value) { connectedFlow.value = value }

    private class HttpTimeoutException(timeout: Duration) : Exception("No response within $timeout")

    private object NoElement

    private companion object {
        const val FROM = "from"
        const val HTTP = "http"
        const val SOCKET = "socket"
        val SOCKET_BACKOFF = 1.seconds
        val SOCKET_BACKOFF_MAX = 30.seconds

        /** How long a connection must stay open, without a message, for the backoff to start again. */
        val SOCKET_STABLE = 10.seconds

        /** The longest message a socket takes; a longer one fails the connection, which opens again after a while. */
        const val MAX_SOCKET_MESSAGE = 1024 * 1024
        const val MAX_SETTLE_WINDOWS = 20
    }
}

/** What the store sends for a route. */
private sealed interface Delivery {
    class Raw(val value: Any?) : Delivery

    /** The source ended or failed. */
    class Ended(val error: Throwable?) : Delivery {
        fun reason(route: Route) = "The source of $route ended" + (error?.let { ": ${it.message ?: it::class.simpleName}" } ?: "")
    }

    /** Whether this leaves a route as [other] had it, so that nothing need be computed again. */
    fun same(other: Delivery): Boolean = when {
        this is Raw && other is Raw -> value === other.value ||
            (value !is Map<*, *> && value !is List<*> && other.value !is Map<*, *> && other.value !is List<*> && value == other.value) ||
            // A store may send the same expression again; computing it afresh would only repeat the work.
            (value.isExpression() && other.value.isExpression() && jsonEquals(value, other.value))
        this is Ended && other is Ended -> error?.message == other.error?.message
        else -> false
    }
}

/**
 * A hash that agrees with [jsonEquals] and reads only so much of [value]: what [budget] allows, shared out evenly
 * among what each list or map holds, so that rows which differ a level or two down, as `{"node": {"id": …}}` do, hash
 * apart without reading all of each. Past the budget a list or map counts only by its size.
 *
 * Every entry of a map it reads is given the same share, and the entries are added up, so that the order of the
 * entries doesn't matter, as it doesn't to jsonEquals; of a list, only the first [ELEMENT_HASH_ELEMENTS] are read.
 */
internal fun elementHash(value: Any?, budget: Int = ELEMENT_HASH_BUDGET): Int = when (value) {
    is Map<*, *> -> if (budget <= 0 || value.isEmpty()) value.size else {
        val each = (budget - 1) / value.size
        var hash = value.size
        for ((key, inside) in value) hash += (key.hashCode() * 31) xor elementHash(inside, each)
        hash
    }
    is List<*> -> if (budget <= 0 || value.isEmpty()) value.size else {
        val read = minOf(value.size, ELEMENT_HASH_ELEMENTS)
        val each = (budget - 1) / read
        var hash = value.size
        for (i in 0 until read) hash = hash * 31 + elementHash(value[i], each)
        hash
    }
    else -> jsonHash(value)
}

/** How many lists and maps inside an element [elementHash] may read into, about, and how many elements of a list. */
private const val ELEMENT_HASH_BUDGET = 64
private const val ELEMENT_HASH_ELEMENTS = 8

private object Absent

/** The value at [path] inside this, or [Absent]. */
private fun Any?.lookup(path: List<Any>): Any? {
    var value = this
    for (key in path) {
        value = when (key) {
            is String -> (value as? Map<*, *>)?.let { if (key in it) it[key] else return Absent } ?: return Absent
            is Int -> (value as? List<*>)?.let { if (key in it.indices) it[key] else return Absent } ?: return Absent
            else -> return Absent
        }
    }
    return value
}

private fun Route.startsWith(prefix: Route): Boolean = size >= prefix.size && subList(0, prefix.size) == prefix

/** A remote route's definition: a [pattern] of keys, `{name}` capturing a key, and the [data] it serves. */
private class RemoteRoute(val pattern: List<Any?>, val data: Any?) {

    /** The name each segment captures, or null where it is a key to match: read once, not for every route matched. */
    private val names: List<String?> = pattern.map { segment -> (segment as? String)?.let { parameter.matchEntire(it)?.groupValues?.get(1) } }

    /** What the pattern captures from [route], of the same length, or null if it doesn't match. */
    fun capture(route: Route): Map<String, Any?>? {
        var item: MutableMap<String, Any?>? = null
        for (i in pattern.indices) {
            val name = names[i]
            if (name != null) (item ?: LinkedHashMap<String, Any?>().also { item = it })[name] = route[i]
            else if (!jsonEquals(pattern[i], route[i])) return null
        }
        return item ?: emptyMap()
    }

    companion object {
        private val parameter = Regex("""\{([A-Za-z_][A-Za-z0-9_]*)\}""")

        /** The definition [value] holds, or null if it isn't one: `{"route": [...], "data": ...}`. */
        fun of(value: Any?): RemoteRoute? {
            val map = value as? Map<*, *> ?: return null
            val pattern = map["route"] as? List<*> ?: return null
            if (pattern.isEmpty() || "data" !in map || pattern.any { it !is String && it !is Number }) return null
            return RemoteRoute(pattern, map["data"])
        }
    }
}

private fun Any?.isExpression(): Boolean = this is Map<*, *> && Compute.RETURNS in this
