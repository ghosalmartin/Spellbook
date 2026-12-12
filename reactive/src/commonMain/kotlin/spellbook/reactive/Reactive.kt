package spellbook.reactive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
 * The work runs in one coroutine in [scope], started by the first stream; cancel the scope to stop it.
 */
public class Reactive(
    private val source: Source,
    private val keywords: Map<String, Keyword> = Compute.standard,
    private val expressionsAt: (Route) -> Boolean = { false },
    private val settle: Duration = 100.milliseconds,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {

    init {
        require(FROM !in keywords) { "The keywords already have a `$FROM`, which this would replace" }
    }

    /** The keywords expressions may use here, `from` included, as for [spellbook.Schema.of]. */
    public val vocabulary: Map<String, Keyword> get() = keywords + (FROM to graph.from)

    private val events = Channel<Event>(Channel.UNLIMITED)
    private val graph = Graph()
    private val started by lazy { scope.launch { graph.run() } }

    /**
     * Streams what [expression] computes to: once when collected, then whenever it changes. Updates that arrive
     * together are computed together, once. A collector that falls behind gets the latest value.
     */
    public fun stream(expression: Any?): Flow<Computed> = streaming(Root(expression, NoElement))

    /**
     * Streams what [expression] computes to with [element] as the current element, for `item` to read: what an
     * action does with the component it was tapped on, say.
     */
    public fun stream(expression: Any?, element: Any?): Flow<Computed> = streaming(Root(expression, element))

    private fun streaming(root: Root): Flow<Computed> = flow {
        started.start()
        events.send(Event.Watch(root))
        try {
            for (computed in root.out) emit(computed)
        } finally {
            events.trySend(Event.Unwatch(root))
        }
    }

    private sealed interface Event {
        class Watch(val root: Root) : Event
        class Unwatch(val root: Root) : Event
        class Deliver(val subscription: Subscription, val delivery: Delivery) : Event
        class Expired(val window: Int) : Event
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
    }

    /** A route's subscription to the store. */
    private class Subscription(val route: Route) : Node() {
        var job: Job? = null
        var delivery: Delivery? = null
        var givenUp = false
        val pending get() = delivery == null && !givenUp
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
        private val roots = LinkedHashSet<Root>()
        private val computing = ArrayList<Node>()
        private val unread = LinkedHashSet<Node>()
        private var batch = 0L
        private var pending = 0
        private var window = 0
        private var open = false
        private var expiry: Job? = null
        val from: Keyword = keyword(
            Signature(
                "The value at a route in the store, kept up to date: the expression computes again when it changes. Where the store allows, a value that is itself an expression is computed, and a route inside one reads into its value.",
                Shape.keyPath(),
                computed = true,
            ),
        ) { spec -> read(spec) }

        private val engine = Compute(keywords + (FROM to from))

        suspend fun run() {
            try {
                while (true) {
                    val first = if (open) withTimeoutOrNull(settle) { events.receive() } ?: Event.Expired(window) else events.receive()
                    batch++
                    handle(first)
                    while (true) handle(events.tryReceive().getOrNull() ?: break)
                    for (root in roots) pull(root)
                    if (!open && pending > 0) {
                        open = true
                        val opened = ++window
                        expiry = scope.launch { delay(settle * MAX_SETTLE_WINDOWS); events.send(Event.Expired(opened)) }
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
                }
            } finally {
                for (root in roots) root.out.close()
                for (subscription in subscriptions.values) subscription.job?.cancel()
            }
        }

        private fun handle(event: Event) {
            when (event) {
                is Event.Watch -> {
                    roots += event.root
                    event.root.stale = true
                }
                is Event.Unwatch -> if (roots.remove(event.root)) forget(event.root)
                is Event.Deliver -> {
                    val subscription = event.subscription
                    if (subscriptions[subscription.route] !== subscription) return
                    if (subscription.pending) pending--
                    val before = subscription.delivery
                    subscription.delivery = event.delivery
                    if (before == null || !before.same(event.delivery)) {
                        subscription.changedAt = batch
                        stale(subscription)
                    }
                }
                is Event.Expired -> if (open && event.window == window) {
                    // Whatever hasn't come by now is loading.
                    for (subscription in subscriptions.values) if (subscription.pending) {
                        subscription.givenUp = true
                        pending--
                    }
                    close()
                }
            }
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

        /** Whether [root] reads, however indirectly, a route the store may yet deliver. */
        private fun waiting(root: Root): Boolean {
            val seen = HashSet<Node>()
            fun walk(node: Node): Boolean {
                if (!seen.add(node)) return false
                if (node is Subscription) return node.pending
                return node.reads.any { walk(it) }
            }
            return walk(root)
        }

        /** Brings [node] up to date: computes it again if anything it read has changed since it last did. */
        private fun pull(node: Node) {
            if (node is Subscription || node.verifiedAt == batch || node in computing) return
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
            computing += node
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
                    else -> false
                }
            } finally {
                computing.removeAt(computing.lastIndex)
            }
            for (read in before) if (read !in node.reads) {
                read.readers -= node
                unread += read
            }
            for (read in node.reads) read.readers += node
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
            null -> Result.Waiting("Waiting for ${node.route}")
            is Delivery.Raw -> Result.Ok(delivery.value.isExpression())
            is Delivery.Ended -> Result.Ok(false)
        }

        /** Records that what is computing reads [node], and brings it up to date. */
        private fun <N : Node> depend(node: N): N {
            computing.lastOrNull()?.reads?.add(node)
            pull(node)
            return node
        }

        private fun subscription(route: Route): Subscription = subscriptions.getOrPut(route) {
            Subscription(route).also { subscription ->
                pending++
                subscription.job = scope.launch {
                    val ended = try {
                        source.stream(route).collect { events.send(Event.Deliver(subscription, Delivery.Raw(it))) }
                        Delivery.Ended(null)
                    } catch (e: CancellationException) {
                        // Cancelled from outside: nothing to say. From inside, such as a timeout in the source: ended.
                        if (!currentCoroutineContext().isActive) throw e
                        Delivery.Ended(e)
                    } catch (e: Exception) {
                        Delivery.Ended(e)
                    }
                    events.send(Event.Deliver(subscription, ended))
                }
            }
        }

        /** Stops reading what nothing reads any more, and unsubscribes from routes nothing reads. */
        private fun forget(node: Node) {
            for (read in node.reads) {
                read.readers -= node
                unread += read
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
                }
                forget(node)
            }
        }

        /** What a stored expression or route holds, after checking that reading it wouldn't close a cycle. */
        private fun Context.result(node: Node, route: Route): Result {
            if (node in computing) {
                val from = computing.indexOf(node)
                val cycle = computing.subList(from, computing.size).map { (it as? Stored)?.route } + listOf(route)
                // Built now, not lazily: the stack will have changed by the time a lazy reason is read.
                computing.last().reads.add(node)
                fail("Cycle: ${cycle.filterNotNull().joinToString(" → ")}")
            }
            depend(node)
            return when (node) {
                is Stored -> node.result
                is Probe -> node.result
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
    }

    private object NoElement

    private companion object {
        const val FROM = "from"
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

private fun Any?.isExpression(): Boolean = this is Map<*, *> && Compute.RETURNS in this
