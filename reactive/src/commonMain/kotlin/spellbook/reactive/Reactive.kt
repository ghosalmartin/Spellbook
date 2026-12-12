package spellbook.reactive

import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import spellbook.Compute
import spellbook.ComputeException
import spellbook.Keyword
import spellbook.Shape
import spellbook.Signature
import spellbook.jsonEquals
import spellbook.keyword

/** A route into a store: string keys into maps and integer indices into lists. */
public typealias Route = List<Any>

/**
 * Where `from` reads: a stream of the value at a route. It emits the current value, if there is one, then every
 * change; null means there is nothing there. Until it first emits, the value is loading.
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
        override fun hashCode(): Int = 0
    }

    /** Some value the expression needs hasn't arrived, and there's no `default` to show meanwhile. */
    public data class Loading(val exception: ComputeException) : Computed {
        override fun equals(other: Any?): Boolean = other is Loading
        override fun hashCode(): Int = 1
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
 * stops listening to the branch it left. A route whose value is itself an expression is computed in place, with its
 * own reads followed in turn, so a store can define values in terms of other values; a cycle among them fails.
 */
public class Reactive(
    private val source: Source,
    private val keywords: Map<String, Keyword> = Compute.standard,
) {

    /** The keywords expressions may use here, `from` included, as for [spellbook.Schema.of]. */
    public val vocabulary: Map<String, Keyword> get() = keywords + (FROM to Reads(emptyMap()).keyword)

    /**
     * Streams what [expression] computes to: once when collected, then whenever it changes. Updates that arrive
     * together are computed together, once.
     */
    public fun stream(expression: Any?): Flow<Computed> = channelFlow {
        // Everything below runs in this one coroutine; subscriptions only send what they receive here.
        val updates = Channel<Pair<Route, Any?>>(Channel.UNLIMITED)
        val latest = HashMap<Route, Any?>()
        val subscriptions = HashMap<Route, Job>()
        val reads = Reads(latest)
        val engine = Compute(keywords + (FROM to reads.keyword))
        var previous: Computed? = null
        var settling = 0

        // Takes every change already waiting. Returns whether there was any.
        fun drain(): Boolean {
            var any = false
            while (true) {
                val (route, value) = updates.tryReceive().getOrNull() ?: return any
                // A subscription just cancelled may have sent something on its way out.
                if (route in subscriptions) {
                    latest[route] = value
                    any = true
                }
            }
        }

        while (true) {
            reads.begin()
            val computed = try {
                Computed.Value(engine.compute(expression))
            } catch (e: ComputeException) {
                if (e.loading) Computed.Loading(e) else Computed.Failed(e)
            }

            var subscribed = false
            for (route in reads.routes) if (route !in subscriptions) {
                subscriptions[route] = launch { source.stream(route).collect { updates.send(route to it) } }
                subscribed = true
            }
            val unread = subscriptions.keys.filter { it !in reads.routes }
            for (route in unread) {
                subscriptions.remove(route)?.cancel()
                latest.remove(route)
            }

            // New subscriptions get a moment to deliver what the store already holds, so that an expression whose
            // values are there doesn't stream a moment of loading first. Bounded, in case routes never settle.
            if (subscribed && settling < MAX_SETTLING) {
                settling++
                yield()
                if (drain()) continue
            }
            settling = 0

            if (computed != previous) {
                send(computed)
                previous = computed
            }

            // Waits for a change, then takes every other change already waiting, to compute once for them all.
            val (route, value) = updates.receive()
            if (route in subscriptions) latest[route] = value
            drain()
        }
    }

    private companion object {
        const val FROM = "from"
        const val MAX_SETTLING = 64
    }
}

/** What one evaluation read through `from`, and the values it found. */
private class Reads(private val latest: Map<Route, Any?>) {
    val routes = LinkedHashSet<Route>()

    // Within one evaluation, each route is computed once, however often it is read.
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
            "The value at a route in the store, kept up to date: the expression computes again when it changes. A value that is itself an expression is computed.",
            Shape.keyPath(),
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
        if (route in resolved) return@keyword resolved[route]
        // Built now, not lazily: the routes being resolved will have changed by the time a lazy reason is read.
        if (route in resolving) fail("Cycle: ${(resolving.subList(resolving.indexOf(route), resolving.size) + listOf(route)).joinToString(" → ")}")
        if (route !in latest) loading("Waiting for $route")
        val stored = latest[route] ?: fail { "Nothing at $route" }
        val value = if (stored is Map<*, *> && Compute.RETURNS in stored) {
            resolving += route
            try {
                withoutElement().value(stored)
            } finally {
                resolving.removeAt(resolving.lastIndex)
            }
        } else {
            stored
        }
        resolved[route] = value
        value
    }
}
