package playground

import anysubscripts.Route
import anysubscripts.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import spellbook.jsonEquals
import spellbook.reactive.Computed
import spellbook.reactive.Reactive
import spellbook.reactive.Source
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The whole stack on real dispatchers: an AnySubscripts store holding the app's data and content, and a [Reactive]
 * stream for each watched route. Keeps its own copy of the data, so [Oracle] can say what the streams should show.
 */
class Lab(
    private val data: Map<String, Any?> = App.data(),
    private val content: Map<String, Any?> = App.content,
    val watched: List<String> = App.watched,
) {
    val store = Store(Dispatchers.Default)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The data as it should be now: every [set] is applied here too. */
    var model: Map<String, Any?> = data
        private set

    // How much the store is asked for.
    val subscriptions = AtomicInteger()
    val peakSubscriptions = AtomicInteger()
    val deliveries = AtomicLong()

    private val source = Source { route ->
        flow {
            val now = subscriptions.incrementAndGet()
            peakSubscriptions.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            emitAll(store.stream(Route(*route.toTypedArray())))
        }.onCompletion { subscriptions.decrementAndGet() }
            .let { stream -> flow { stream.collect { deliveries.incrementAndGet(); emit(it) } } }
    }

    // Only the content's routes may hold expressions; data from users and backends is only ever data.
    val reactive = Reactive(source, expressionsAt = { it.firstOrNull() in setOf("derived", "screens", "analytics") }, scope = scope)

    /** The latest of each watched route, and when it arrived (nanoTime) and how many have. */
    val latest = watched.associateWith { MutableStateFlow<Pair<Computed?, Long>>(null to 0L) }
    val emissions = watched.associateWith { AtomicInteger() }

    /** Everything each watched route has emitted, in order. */
    val emitted = watched.associateWith { java.util.concurrent.CopyOnWriteArrayList<Computed>() }
    private val jobs = mutableListOf<Job>()

    suspend fun load() {
        for ((key, value) in data) store.set(Route(key), value)
        for ((path, expression) in content) store.set(Route(*route(path).toTypedArray()), expression)
    }

    fun watch() {
        for (path in watched) jobs += scope.launch {
            reactive.stream(from(path)).collect {
                emissions.getValue(path).incrementAndGet()
                emitted.getValue(path) += it
                if (System.getenv("TRACE") == "true") println("  $path → ${it::class.simpleName}" + if (it is Computed.Value) " " + (it.value.toString().take(60)) else (it as? Computed.Loading)?.exception?.message ?: (it as? Computed.Failed)?.exception?.message ?: "")
                latest.getValue(path).value = it to System.nanoTime()
            }
        }
    }

    /** Sets [value] at [path] in the store, and in the model. */
    suspend fun set(path: String, value: Any?) {
        model = model.setting(route(path), value)
        store.set(Route(*route(path).toTypedArray()), value)
    }

    fun expected(): Map<String, Any?> = Oracle.expected(model)

    /** Waits until every watched route shows what the oracle expects. Returns false on timeout. */
    suspend fun converged(timeoutMillis: Long = 30_000): Boolean {
        val expected = expected()
        return withTimeoutOrNull(timeoutMillis) {
            for (path in watched) latest.getValue(path).first { (computed, _) -> computed.matches(expected[path]) }
            true
        } ?: false
    }

    /** Waits until [path] emits after [since] (nanoTime). Returns the time it arrived, or null on timeout. */
    suspend fun emittedAfter(path: String, since: Long, timeoutMillis: Long = 10_000): Long? =
        withTimeoutOrNull(timeoutMillis) { latest.getValue(path).first { it.second > since }.second }

    /** What is wrong, route by route, for a failure message. */
    fun differences(): String {
        val expected = expected()
        return watched.filterNot { latest.getValue(it).value.first.matches(expected[it]) }.joinToString("\n") { path ->
            "$path:\n  expected ${expected[path].toString().take(400)}\n  but was  ${latest.getValue(path).value.first.toString().take(400)}"
        }
    }

    suspend fun quiet(millis: Long = 200) = delay(millis)

    fun close() = scope.cancel()

    private fun Computed?.matches(expected: Any?) = this is Computed.Value && jsonEquals(value, expected)
}

/** [this] with [value] at [route], creating maps on the way down; a copy, so the original is untouched. */
@Suppress("UNCHECKED_CAST")
fun Any?.setting(route: List<Any>, value: Any?): Map<String, Any?> = setAt(this, route, 0, value) as Map<String, Any?>

private fun setAt(target: Any?, route: List<Any>, i: Int, value: Any?): Any? {
    if (i == route.size) return value
    return when (val key = route[i]) {
        is Int -> {
            val list = (target as? List<*>)?.toMutableList() ?: mutableListOf()
            while (list.size <= key) list += null
            list[key] = setAt(list[key], route, i + 1, value)
            list
        }
        else -> {
            val map = LinkedHashMap((target as? Map<*, *>)?.mapKeys { it.key.toString() } ?: emptyMap())
            map[key.toString()] = setAt(map[key.toString()], route, i + 1, value)
            map
        }
    }
}
