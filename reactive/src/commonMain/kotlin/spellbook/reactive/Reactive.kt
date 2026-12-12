package spellbook.reactive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import spellbook.Compute
import spellbook.ComputeException
import spellbook.Failure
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
 * A route for which [expressionsAt] is true may hold an expression, which is computed where it is read, with its own
 * reads followed in turn, so a store can define values in terms of other values; a cycle among them fails. Elsewhere
 * an expression in the store is only data, so that values from users can't run as expressions.
 *
 * A new subscription is given up to [settle] to deliver what the store already holds before the stream says it is
 * loading, so that an expression whose values are there doesn't stream a moment of loading first.
 */
public class Reactive(
    private val source: Source,
    private val keywords: Map<String, Keyword> = Compute.standard,
    private val expressionsAt: (Route) -> Boolean = { false },
    private val settle: Duration = 100.milliseconds,
) {

    init {
        require(FROM !in keywords) { "The keywords already have a `$FROM`, which this would replace" }
    }

    /** The keywords expressions may use here, `from` included, as for [spellbook.Schema.of]. */
    public val vocabulary: Map<String, Keyword> get() = keywords + (FROM to Reads(emptyMap(), expressionsAt).keyword)

    /**
     * Streams what [expression] computes to: once when collected, then whenever it changes. Updates that arrive
     * together are computed together, once.
     */
    public fun stream(expression: Any?): Flow<Computed> = channelFlow {
        // Everything below runs in this one coroutine; subscriptions only send what they receive here.
        val updates = Channel<Update>(Channel.UNLIMITED)
        val latest = HashMap<Route, Any?>()
        val subscriptions = HashMap<Route, Subscription>()
        val reads = Reads(latest, expressionsAt)
        val engine = Compute(keywords + (FROM to reads.keyword))
        var previous: Computed? = null
        var settling = 0

        // Applies an update, if it is from a current subscription. Returns whether it changed anything.
        fun apply(update: Update): Boolean {
            val subscription = update.subscription
            if (subscriptions[subscription.route] !== subscription) return false
            subscription.delivered = true
            val route = subscription.route
            val value = if (update.ended) Ended(update.value as Throwable?) else update.value
            if (route in latest && latest[route].same(value)) return false
            latest[route] = value
            return true
        }

        // Takes every update already waiting. Returns whether any changed anything.
        fun drain(): Boolean {
            var changed = false
            while (true) changed = apply(updates.tryReceive().getOrNull() ?: return changed) || changed
        }

        while (true) {
            reads.begin()
            val computed = try {
                Computed.Value(engine.compute(expression))
            } catch (e: ComputeException) {
                if (e.loading) Computed.Loading(e) else Computed.Failed(e)
            }

            val fresh = ArrayList<Subscription>()
            for (route in reads.routes) if (route !in subscriptions) {
                val subscription = Subscription(route)
                subscription.job = launch {
                    try {
                        source.stream(route).collect { updates.send(Update(subscription, it)) }
                        updates.send(Update(subscription, null, ended = true))
                    } catch (e: CancellationException) {
                        // Cancelled from outside, by this stream: nothing to say. From inside, such as a timeout in
                        // the source: the route has ended.
                        if (!isActive) throw e
                        updates.send(Update(subscription, e, ended = true))
                    } catch (e: Exception) {
                        updates.send(Update(subscription, e, ended = true))
                    }
                }
                subscriptions[route] = subscription
                fresh += subscription
            }
            val unread = subscriptions.keys.filter { it !in reads.routes }
            for (route in unread) {
                subscriptions.remove(route)?.job?.cancel()
                latest.remove(route)
            }

            // New subscriptions get a moment to deliver what the store already holds. Bounded, in case routes never
            // settle; one evaluation finds every route a list reads, so it takes about as many rounds as the
            // expressions are deep.
            if (fresh.isNotEmpty() && settling < MAX_SETTLING) {
                settling++
                var changed = false
                withTimeoutOrNull(settle) {
                    while (fresh.any { !it.delivered }) changed = apply(updates.receive()) || changed
                }
                if (drain() || changed) continue
            }
            settling = 0

            if (computed != previous) {
                send(computed)
                previous = computed
            }

            // Waits for a change, then takes every other change already waiting, to compute once for them all.
            do {
                val changed = apply(updates.receive()) or drain()
            } while (!changed)
        }
    }

    private class Subscription(val route: Route) {
        var job: Job? = null
        var delivered = false
    }

    private class Update(val subscription: Subscription, val value: Any?, val ended: Boolean = false)

    private companion object {
        const val FROM = "from"
        const val MAX_SETTLING = 64
    }
}

/** What a route holds once its source has ended or failed. */
private class Ended(val error: Throwable?) {
    override fun equals(other: Any?): Boolean = other is Ended && other.error?.message == error?.message
    override fun hashCode(): Int = error?.message.hashCode()
}

/** Whether an update leaves a route as it was: the same object, or an equal value that isn't a collection. */
private fun Any?.same(other: Any?): Boolean =
    this === other || (this !is Map<*, *> && this !is List<*> && other !is Map<*, *> && other !is List<*> && this == other)

/** What one evaluation read through `from`, and the values it found. */
private class Reads(private val latest: Map<Route, Any?>, private val expressionsAt: (Route) -> Boolean) {
    val routes = LinkedHashSet<Route>()

    // Within one evaluation, each route is computed once, however often it is read: its value, or its failure.
    private val resolved = HashMap<Route, Any?>()

    // The routes whose stored expressions are being computed, to catch one that needs itself.
    private val resolving = ArrayList<Route>()

    fun begin() {
        routes.clear()
        resolved.clear()
        resolving.clear()
    }

    val keyword: Keyword = keyword(
        Signature(
            "The value at a route in the store, kept up to date: the expression computes again when it changes. Where the store allows, a value that is itself an expression is computed.",
            Shape.keyPath(),
            computed = true,
        ),
    ) { spec ->
        val route = list(spec).map { key ->
            when (key) {
                is String -> key
                is Number -> key.toInt().takeIf { it.toDouble() == key.toDouble() && it >= 0 } ?: fail { "Bad index $key" }
                else -> fail { "Bad key ${key ?: "null"}" }
            }
        }
        routes += route
        if (route in resolved) {
            val known = resolved[route]
            return@keyword if (known is Failure) fail(known) else known
        }
        // Built now, not lazily: the routes being resolved will have changed by the time a lazy reason is read.
        if (route in resolving) fail("Cycle: ${(resolving.subList(resolving.indexOf(route), resolving.size) + listOf(route)).joinToString(" → ")}")
        if (route !in latest) loading("Waiting for $route")
        val stored = latest[route]
        if (stored is Ended) fail("The source of $route ended" + (stored.error?.let { ": ${it.message ?: it::class.simpleName}" } ?: ""))
        if (stored == null) fail("Nothing at $route")
        val value = if (stored is Map<*, *> && Compute.RETURNS in stored && expressionsAt(route)) {
            resolving += route
            try {
                withoutElement().capture { value(stored) }
            } finally {
                resolving.removeAt(resolving.lastIndex)
            }
        } else {
            stored
        }
        resolved[route] = value
        if (value is Failure) fail(value) else value
    }
}
