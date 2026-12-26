package spellbook.reactive

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReactiveTest {

    /** A store whose routes stay loading until set, and which counts who is listening to each. */
    /** A store of values at routes that, like a real one, gives a route above them the map of what is beneath. */
    private class FakeStore : Source {
        private object Absent

        private val leaves = MutableStateFlow<Map<Route, Any?>>(emptyMap())
        val listeners = HashMap<Route, Int>()

        operator fun set(vararg route: Any, value: Any?) {
            leaves.value = leaves.value + (route.toList() to value)
        }

        fun listening(vararg route: Any): Int = listeners[route.toList()] ?: 0

        private fun at(route: Route, leaves: Map<Route, Any?>): Any? {
            if (route in leaves) return leaves[route]
            // Inside a value set above this route.
            for (n in route.size - 1 downTo 1) {
                val above = route.subList(0, n)
                if (above !in leaves) continue
                var value = leaves[above]
                for (key in route.subList(n, route.size)) value = (value as? Map<*, *>)?.get(key) ?: return null
                return value
            }
            // The map of what is set beneath it.
            val beneath = leaves.filterKeys { it.size > route.size && it.subList(0, route.size) == route }
            if (beneath.isEmpty()) return Absent
            return beneath.keys.map { it[route.size] }.distinct().associate { key -> key.toString() to at(route + key, leaves) }
        }

        override fun stream(route: Route): Flow<Any?> = flow {
            listeners[route] = (listeners[route] ?: 0) + 1
            try {
                leaves.map { at(route, it) }.distinctUntilChanged().collect { if (it !== Absent) emit(it) }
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
    private fun TestScope.trusting(keywords: Map<String, Keyword> = Compute.standard) =
        Reactive(store, keywords, expressionsAt = { true }, scope = backgroundScope)

    private fun TestScope.collecting(expression: Any?, reactive: Reactive = Reactive(store, scope = backgroundScope)): MutableList<Computed> {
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
        val out = collecting(from("user", "premium"), trusting())
        assertEquals(Computed.Value(true), out.last())
        assertEquals(1, store.listening("user", "tier"))
        update { this["user", "tier"] = "bronze" }
        assertEquals(Computed.Value(false), out.last())
    }

    @Test
    fun `a cycle among stored expressions fails and says where`() = runTest {
        store["a"] = from("b")
        store["b"] = from("a")
        val failed = assertIs<Computed.Failed>(collecting(from("a"), trusting()).single())
        // Which end it is told from depends on which value arrived first.
        val message = failed.exception.message
        assertTrue("Cycle: [a] → [b] → [a]" in message || "Cycle: [b] → [a] → [b]" in message, message)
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
        val reactive = trusting(Compute.standard + ("counting" to counting))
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
        collecting(returns("counting", listOf(from("a"), from("b"))), Reactive(store, Compute.standard + ("counting" to counting), scope = backgroundScope))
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
        val job = backgroundScope.launch { Reactive(store, scope = backgroundScope).stream(from("a")).collect {} }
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
        val out = collecting(returns("from", listOf("bad"), default = "fallback"), Reactive(failing, scope = backgroundScope))
        assertEquals<List<Computed>>(listOf(Computed.Value("fallback")), out)
        val failed = assertIs<Computed.Failed>(collecting(from("bad"), Reactive(failing, scope = backgroundScope)).last())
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
        val ended = collecting(returns("from", listOf("ends"), default = "gone"), Reactive(ending, scope = backgroundScope))
        assertEquals(Computed.Value("gone"), ended.last())
        val timedOut = collecting(returns("from", listOf("slow"), default = "gone"), Reactive(ending, scope = backgroundScope))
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
        ))), Reactive(store, Compute.standard + ("counting" to counting), scope = backgroundScope))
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
            trusting(Compute.standard + ("failing" to failing)))
        assertEquals(1, computed)
    }

    @Test
    fun `a keyword named from is refused`() {
        kotlin.test.assertFailsWith<IllegalArgumentException> { Reactive(store, Compute.standard + ("from" to Keyword { null })) }
    }

    @Test
    fun `a stored expression is computed once for every stream that reads it`() = runTest {
        var computed = 0
        val counting = Keyword { spec -> computed++; value(spec) }
        store["n"] = 1
        store["doubled"] = returns("counting", from("n"))
        val reactive = trusting(Compute.standard + ("counting" to counting))
        val first = collecting(from("doubled"), reactive)
        val second = collecting(returns("count", mapOf("of" to returns("list", listOf(from("doubled"), from("doubled"))))), reactive)
        assertEquals(Computed.Value(1), first.last())
        assertEquals(Computed.Value(2), second.last())
        val started = computed
        update { this["n"] = 2 }
        assertEquals(started + 1, computed)
        assertEquals(1, store.listening("n"))
    }

    @Test
    fun `what reads a stored expression computes again only when its value changes`() = runTest {
        var computed = 0
        val counting = Keyword { spec -> computed++; value(spec) }
        store["n"] = 1
        store["positive"] = returns("comparison", mapOf("greater" to mapOf("first_operand" to from("n"), "second_operand" to 0)))
        collecting(returns("counting", from("positive")), trusting(Compute.standard + ("counting" to counting)))
        val started = computed
        update { this["n"] = 2 }
        update { this["n"] = 3 }
        assertEquals(started, computed)
        update { this["n"] = -1 }
        assertEquals(started + 1, computed)
    }

    @Test
    fun `a route inside a stored expression reads into its value`() = runTest {
        store["tier"] = "gold"
        store["screen"] = returns("object", mapOf("title" to "Home", "badge" to from("tier")))
        val out = collecting(from("screen", "badge"), trusting())
        assertEquals(Computed.Value("gold"), out.last())
        update { this["tier"] = "silver" }
        assertEquals(Computed.Value("silver"), out.last())
        val missing = assertIs<Computed.Failed>(collecting(from("screen", "nope"), trusting()).last())
        assertTrue("Nothing at [screen, nope]" in missing.exception.message, missing.exception.message)
    }

    @Test
    fun `a cycle made by changing content is caught across shared values`() = runTest {
        store["a"] = from("b")
        store["b"] = 1
        val reactive = trusting()
        val out = collecting(from("a"), reactive)
        assertEquals(Computed.Value(1), out.last())
        update { this["b"] = from("a") }
        val failed = assertIs<Computed.Failed>(out.last())
        assertTrue("Cycle" in failed.exception.message, failed.exception.message)
        update { this["b"] = 2 }
        assertEquals(Computed.Value(2), out.last())
    }

    @Test
    fun `nothing is listened to once no stream reads a stored expression`() = runTest {
        store["n"] = 1
        store["copy"] = from("n")
        val job = backgroundScope.launch { trusting().stream(from("copy")).collect {} }
        settle()
        assertEquals(1, store.listening("n"))
        job.cancel()
        settle()
        assertEquals(0, store.listening("n"))
        assertEquals(0, store.listening("copy"))
    }

    @Test
    fun `a change beneath a prefix that holds no expression computes nothing again`() = runTest {
        var computed = 0
        val counting = Keyword { spec -> computed++; value(spec) }
        store["user", "tier"] = "gold"
        store["user", "history"] = 1
        collecting(returns("counting", from("user", "tier")), trusting(Compute.standard + ("counting" to counting)))
        val started = computed
        update { this["user", "history"] = 2 }
        assertEquals(started, computed)
    }

    @Test
    fun `an expression may be computed with a current element`() = runTest {
        store["prices", "x"] = 3
        val reactive = Reactive(store, scope = backgroundScope)
        val out = mutableListOf<Computed>()
        backgroundScope.launch { reactive.stream(returns("from", listOf("prices", returns("item", listOf("id")))), mapOf("id" to "x")).toList(out) }
        settle()
        assertEquals(Computed.Value(3), out.last())
    }

    @Test
    fun `once its scope is cancelled streams end and send returns false rather than hang`() = runTest {
        store["n"] = 1
        val scope = CoroutineScope(coroutineContext + Job())
        val reactive = Reactive(store, scope = scope)
        val running = backgroundScope.async { reactive.stream(from("n")).toList() }
        settle()
        scope.cancel()
        settle()
        assertEquals(listOf<Computed>(Computed.Value(1)), running.await())
        assertEquals(emptyList(), reactive.stream(from("n")).toList())
        assertFalse(reactive.send("wss://live.test/x", "hi"))
    }

    @Test
    fun `a scope cancelled before anything streams ends streams at once`() = runTest {
        val scope = CoroutineScope(coroutineContext + Job()).also { it.cancel() }
        val reactive = Reactive(store, scope = scope)
        assertEquals(emptyList(), reactive.stream(from("n")).toList())
        assertFalse(reactive.send("wss://live.test/x", "hi"))
    }

    @Test
    fun `a stream can be collected again and by two collectors at once`() = runTest {
        store["user", "tier"] = "gold"
        val flow = Reactive(store, scope = backgroundScope).stream(from("user", "tier"))
        val first = mutableListOf<Computed>()
        val job = backgroundScope.launch { flow.toList(first) }
        settle()
        job.cancel()
        settle()

        val again = mutableListOf<Computed>()
        val other = mutableListOf<Computed>()
        backgroundScope.launch { flow.toList(again) }
        backgroundScope.launch { flow.toList(other) }
        settle()
        update { this["user", "tier"] = "silver" }

        assertEquals<List<Computed>>(listOf(Computed.Value("gold")), first)
        assertEquals<List<Computed>>(listOf(Computed.Value("gold"), Computed.Value("silver")), again)
        assertEquals<List<Computed>>(listOf(Computed.Value("gold"), Computed.Value("silver")), other)
    }

    @Test
    fun `a route below others that a store gives nothing for is read where expressions may be`() = runTest {
        // A store of keys and values, which has nothing at the routes above a key.
        val flat = object : Source {
            override fun stream(route: Route): Flow<Any?> =
                flow { if (route == listOf("content", "home", "title")) emit("Hello"); awaitCancellation() }
        }
        val out = mutableListOf<Computed>()
        backgroundScope.launch { Reactive(flat, expressionsAt = { true }, scope = backgroundScope).stream(from("content", "home", "title")).toList(out) }
        settle()

        assertEquals(Computed.Value("Hello"), out.last())
    }

    @Test
    fun `elements that differ a level or two down hash apart`() {
        fun distinct(rows: List<Any?>) = rows.map { elementHash(it) }.toSet().size
        assertEquals(2000, distinct((0 until 2000).map { mapOf("url" to "https://api.test/$it") }))
        assertEquals(2000, distinct((0 until 2000).map { mapOf("node" to mapOf("url" to "https://api.test/$it")) }))
        assertEquals(2000, distinct((0 until 2000).map { mapOf("type" to "row", "node" to mapOf("id" to it, "tags" to listOf("a", "b")), "seen" to false) }))
        assertEquals(2000, distinct((0 until 2000).map { listOf(listOf(it, "x"), listOf("y")) }))
        assertEquals(2000, distinct((0 until 2000).map { listOf(mapOf("id" to it)) }))
    }

    @Test
    fun `elements that are equal as JSON hash alike`() {
        val pairs = listOf<Pair<Any?, Any?>>(
            mapOf("a" to 1, "b" to mapOf("c" to 2, "d" to listOf(3, 4))) to mapOf("b" to mapOf("d" to listOf(3.0, 4L), "c" to 2.0), "a" to 1L),
            listOf(0.0, Double.NaN, mapOf("x" to 1.5f)) to listOf(-0.0, Double.NaN, mapOf("x" to 1.5)),
            mapOf("n" to mapOf("m" to mapOf("deep" to listOf(1, mapOf("k" to 2))))) to mapOf("n" to mapOf("m" to mapOf("deep" to listOf(1.0, mapOf("k" to 2L))))),
            (0 until 100).associate { "k$it" to mapOf("v" to it) } to (99 downTo 0).associate { "k$it" to mapOf("v" to it.toDouble()) },
            (0 until 50).map { it } to (0 until 50).map { it.toDouble() },
        )
        for ((a, b) in pairs) {
            assertTrue(spellbook.jsonEquals(a, b), "$a and $b")
            assertEquals(elementHash(a), elementHash(b), "$a and $b")
        }
    }
}
