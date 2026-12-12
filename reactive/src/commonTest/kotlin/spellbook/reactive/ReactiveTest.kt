package spellbook.reactive

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import spellbook.Compute
import spellbook.Keyword
import spellbook.Schema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReactiveTest {

    /** A store whose routes stay loading until set, and which counts who is listening to each. */
    private class FakeStore : Source {
        private object Absent

        private val values = HashMap<Route, MutableStateFlow<Any?>>()
        val listeners = HashMap<Route, Int>()

        private fun state(route: Route) = values.getOrPut(route) { MutableStateFlow(Absent) }

        operator fun set(vararg route: Any, value: Any?) {
            state(route.toList()).value = value
        }

        fun listening(vararg route: Any): Int = listeners[route.toList()] ?: 0

        override fun stream(route: Route): Flow<Any?> = flow {
            listeners[route] = (listeners[route] ?: 0) + 1
            try {
                state(route).collect { if (it !== Absent) emit(it) }
            } finally {
                listeners[route] = listeners.getValue(route) - 1
            }
        }
    }

    private fun returns(keyword: String, spec: Any?, default: Any? = null) =
        if (default == null) mapOf(Compute.RETURNS to mapOf(keyword to spec))
        else mapOf(Compute.RETURNS to mapOf(keyword to spec), Compute.DEFAULT to default)

    private fun from(vararg route: Any) = returns("from", route.toList())

    private val store = FakeStore()

    private fun TestScope.collecting(expression: Any?, reactive: Reactive = Reactive(store)): MutableList<Computed> {
        val out = mutableListOf<Computed>()
        backgroundScope.launch { reactive.stream(expression).toList(out) }
        runCurrent()
        return out
    }

    private fun TestScope.update(block: FakeStore.() -> Unit) {
        store.block()
        runCurrent()
    }

    @Test
    fun `a route is loading until it has a value then follows it`() = runTest {
        val out = collecting(from("user", "tier"))
        assertIs<Computed.Loading>(out.single())
        update { this["user", "tier"] = "gold" }
        update { this["user", "tier"] = "silver" }
        assertEquals<List<Computed>>(listOf(Computed.Value("gold"), Computed.Value("silver")), out.drop(1))
    }

    @Test
    fun `a default shows while loading`() = runTest {
        val out = collecting(returns("from", listOf("user", "name"), default = "Guest"))
        update { this["user", "name"] = "Ada" }
        assertEquals<List<Computed>>(listOf(Computed.Value("Guest"), Computed.Value("Ada")), out)
    }

    @Test
    fun `nothing at a route is a failure which exists can test`() = runTest {
        store["user", "name"] = null
        val out = collecting(returns("exists", mapOf("value" to from("user", "name"))))
        assertEquals<List<Computed>>(listOf(Computed.Value(false)), out)
        update { this["user", "name"] = "Ada" }
        assertEquals(Computed.Value(true), out.last())
    }

    @Test
    fun `it listens to what it read last and stops listening to what it no longer reads`() = runTest {
        store["flag"] = true
        store["a"] = "A"
        store["b"] = "B"
        val out = collecting(returns("either", listOf(
            mapOf("condition" to from("flag"), "value" to from("a")),
            mapOf("value" to from("b")),
        )))
        assertEquals(Computed.Value("A"), out.last())
        assertEquals(listOf(1, 1, 0), listOf(store.listening("flag"), store.listening("a"), store.listening("b")))

        update { this["flag"] = false }
        assertEquals(Computed.Value("B"), out.last())
        assertEquals(listOf(1, 0, 1), listOf(store.listening("flag"), store.listening("a"), store.listening("b")))

        // A change to a route it no longer reads doesn't compute anything.
        update { this["a"] = "A2" }
        assertEquals(2, out.size)
    }

    @Test
    fun `a value that doesn't change isn't streamed again`() = runTest {
        store["n"] = 1
        val out = collecting(returns("comparison", mapOf("greater" to mapOf("first_operand" to from("n"), "second_operand" to 0))))
        update { this["n"] = 2 }
        update { this["n"] = 3 }
        assertEquals<List<Computed>>(listOf(Computed.Value(true)), out)
    }

    @Test
    fun `an expression stored at a route is computed and what it reads is followed`() = runTest {
        store["user", "tier"] = "gold"
        store["user", "premium"] = returns("comparison", mapOf("equal" to mapOf("first_operand" to from("user", "tier"), "second_operand" to "gold")))
        val out = collecting(from("user", "premium"))
        assertEquals(Computed.Value(true), out.last())
        assertEquals(1, store.listening("user", "tier"))
        update { this["user", "tier"] = "bronze" }
        assertEquals(Computed.Value(false), out.last())
    }

    @Test
    fun `a cycle among stored expressions fails and says where`() = runTest {
        store["a"] = from("b")
        store["b"] = from("a")
        val failed = assertIs<Computed.Failed>(collecting(from("a")).single())
        assertTrue("Cycle: [a] → [b] → [a]" in failed.exception.message, failed.exception.message)
    }

    @Test
    fun `routes may be computed as from the current element`() = runTest {
        store["prices", "x"] = 3
        store["prices", "y"] = 5
        val out = collecting(returns("array_map", mapOf(
            "over" to listOf(mapOf("id" to "x"), mapOf("id" to "y")),
            "copy" to listOf(mapOf("value" to returns("from", listOf("prices", returns("item", listOf("id")))), "to" to listOf("price"))),
        )))
        assertEquals(Computed.Value(listOf(mapOf("price" to 3), mapOf("price" to 5))), out.last())
    }

    @Test
    fun `each route is listened to and computed once however often it is read`() = runTest {
        var computed = 0
        val counting = Keyword { spec -> computed++; if (spec is List<*>) list(spec) else value(spec) }
        val reactive = Reactive(store, Compute.standard + ("counting" to counting))
        store["threshold"] = returns("counting", 2)
        val out = collecting(returns("array_filter", mapOf(
            "array" to (0 until 100).toList(),
            "predicate" to returns("comparison", mapOf("less" to mapOf("first_operand" to returns("item", emptyList<Any>()), "second_operand" to from("threshold")))),
        )), reactive)
        assertEquals(Computed.Value(listOf(0, 1)), out.last())
        assertEquals(1, computed)
        assertEquals(1, store.listening("threshold"))
    }

    @Test
    fun `changes that arrive together are computed once`() = runTest {
        var computed = 0
        val counting = Keyword { spec -> computed++; if (spec is List<*>) list(spec) else value(spec) }
        store["a"] = 1
        store["b"] = 1
        collecting(returns("counting", listOf(from("a"), from("b"))), Reactive(store, Compute.standard + ("counting" to counting)))
        computed = 0
        update { this["a"] = 2; this["b"] = 2 }
        assertEquals(1, computed)
    }

    @Test
    fun `the vocabulary's schema includes from`() {
        val keywords = Schema.of(Reactive(store).vocabulary)
        assertTrue("from" in keywords.toString())
    }

    @Test
    fun `cancelling the stream stops listening`() = runTest {
        store["a"] = 1
        val job = backgroundScope.launch { Reactive(store).stream(from("a")).collect {} }
        runCurrent()
        assertEquals(1, store.listening("a"))
        job.cancel()
        runCurrent()
        assertEquals(0, store.listening("a"))
    }
}
