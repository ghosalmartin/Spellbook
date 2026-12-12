package spellbook.reactive

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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

    // Every route may hold an expression, for the tests of stored expressions.
    private val trusting = Reactive(store, expressionsAt = { true })

    private fun TestScope.collecting(expression: Any?, reactive: Reactive = Reactive(store)): MutableList<Computed> {
        val out = mutableListOf<Computed>()
        backgroundScope.launch { reactive.stream(expression).toList(out) }
        settle()
        return out
    }

    // Long enough for any settle window to pass, in virtual time.
    private fun TestScope.settle() {
        advanceTimeBy(5_000)
        runCurrent()
    }

    private fun TestScope.update(block: FakeStore.() -> Unit) {
        store.block()
        settle()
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
        val out = collecting(from("user", "premium"), trusting)
        assertEquals(Computed.Value(true), out.last())
        assertEquals(1, store.listening("user", "tier"))
        update { this["user", "tier"] = "bronze" }
        assertEquals(Computed.Value(false), out.last())
    }

    @Test
    fun `a cycle among stored expressions fails and says where`() = runTest {
        store["a"] = from("b")
        store["b"] = from("a")
        val failed = assertIs<Computed.Failed>(collecting(from("a"), trusting).single())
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
        val reactive = Reactive(store, Compute.standard + ("counting" to counting), expressionsAt = { true })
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

    @Test
    fun `an expression stored where expressions aren't allowed is only data`() = runTest {
        store["note"] = returns("error", mapOf("message" to "would fail if run"))
        assertEquals(Computed.Value(returns("error", mapOf("message" to "would fail if run"))), collecting(from("note")).last())
    }

    @Test
    fun `a source that throws fails its route so a default applies`() = runTest {
        val failing = Source { route -> if (route == listOf("bad")) flow { throw IllegalStateException("boom") } else store.stream(route) }
        val out = collecting(returns("from", listOf("bad"), default = "fallback"), Reactive(failing))
        assertEquals<List<Computed>>(listOf(Computed.Value("fallback")), out)
        val failed = assertIs<Computed.Failed>(collecting(from("bad"), Reactive(failing)).last())
        assertTrue("boom" in failed.exception.message, failed.exception.message)
    }

    @Test
    fun `a source that ends or times out inside fails its route instead of loading forever`() = runTest {
        val ending = Source { route ->
            when (route) {
                listOf("ends") -> flow { emit(1) }
                else -> flow { kotlinx.coroutines.withTimeout(10) { kotlinx.coroutines.awaitCancellation() } }
            }
        }
        val ended = collecting(returns("from", listOf("ends"), default = "gone"), Reactive(ending))
        assertEquals(Computed.Value("gone"), ended.last())
        val timedOut = collecting(returns("from", listOf("slow"), default = "gone"), Reactive(ending))
        assertEquals(Computed.Value("gone"), timedOut.last())
    }

    @Test
    fun `routes read by every element are all found in one evaluation`() = runTest {
        var evaluations = 0
        val counting = Keyword { spec -> evaluations++; value(spec) }
        for (i in 0 until 300) store["users", "u$i"] = i
        val out = collecting(returns("counting", returns("array_map", mapOf(
            "over" to (0 until 300).map { "u$it" },
            "copy" to listOf(mapOf("value" to returns("from", listOf("users", returns("item", emptyList<Any>()))), "to" to emptyList<Any>())),
        ))), Reactive(store, Compute.standard + ("counting" to counting)))
        assertEquals(Computed.Value((0 until 300).toList()), out.single())
        assertTrue(evaluations <= 3, "Took $evaluations evaluations")
    }

    @Test
    fun `waiting on something new is a new loading`() = runTest {
        store["a"] = "b"
        val out = collecting(returns("this", mapOf("value" to returns("from", listOf(from("a"))))))
        assertTrue("[b]" in assertIs<Computed.Loading>(out.last()).exception.message)
        update { this["a"] = "c" }
        assertTrue("[c]" in assertIs<Computed.Loading>(out.last()).exception.message)
    }

    @Test
    fun `a failing stored expression read many times is computed once`() = runTest {
        var computed = 0
        val failing = Keyword { computed++; fail("no") }
        store["broken"] = returns("failing", null)
        collecting(returns("array_filter", mapOf("array" to (0 until 100).toList(), "predicate" to returns("exists", mapOf("value" to from("broken"))))),
            Reactive(store, Compute.standard + ("failing" to failing), expressionsAt = { true }))
        assertEquals(1, computed)
    }

    @Test
    fun `a keyword named from is refused`() {
        kotlin.test.assertFailsWith<IllegalArgumentException> { Reactive(store, Compute.standard + ("from" to Keyword { null })) }
    }
}
