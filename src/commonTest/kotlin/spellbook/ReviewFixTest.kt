package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Fixes from review, each kept by a test. */
class ReviewFixTest {

    private val waits = mutableListOf<String>()
    private val wait = Keyword { spec -> string(spec).let { waits += it; loading("Waiting for $it") } }
    private val swallow = Keyword { spec ->
        @Suppress("SwallowedException")
        try { value(spec) } catch (e: Exception) { "swallowed" }
    }
    private class Resource : AutoCloseable { override fun close() = throw IllegalStateException("close") }
    private val using = Keyword { spec -> Resource().use { value(spec) } }
    private val cache = HashMap<Any?, Any?>()
    private val cached = Keyword { spec ->
        val hit = cache.getOrPut(spec) { capture { value(spec) } }
        if (hit is Failure) fail(hit) else hit
    }
    private val engine = Compute(Compute.standard + mapOf("wait" to wait, "swallow" to swallow, "using" to using, "cached" to cached))

    private fun failure(value: Any?) = assertFailsWith<ComputeException> { engine.compute(value) }

    @Test
    fun `either remembers a failure before a branch that declines`() {
        val e = failure(returns("either", listOf(emptyMap<String, Any?>(), mapOf("condition" to false, "value" to 1))))
        assertEquals(listOf("either", 0, "value"), e.path)
        assertEquals("No branch succeeded; the last failed because Missing value", e.reason)
    }

    @Test
    fun `either says when there are no branches or none applies`() {
        assertEquals("No branches", failure(returns("either", emptyList<Any?>())).reason)
        assertEquals("No branch's condition is true", failure(returns("either", listOf(mapOf("condition" to false, "value" to 1)))).reason)
    }

    @Test
    fun `an unknown comparison names itself in the path`() {
        assertEquals(listOf("comparison", "bogus"), failure(returns("comparison", mapOf("bogus" to emptyMap<String, Any?>()))).path)
    }

    @Test
    fun `an index written as a decimal reads as an integer in messages`() {
        val e = assertFailsWith<ComputeException> { engine.compute(returns("item", listOf(2.0)), listOf(1)) }
        assertEquals("No value at 2 in a list of 1", e.reason)
    }

    @Test
    fun `catching Exception in a keyword doesn't swallow a failure`() {
        assertEquals(listOf("swallow", "error"), failure(returns("swallow", returns("error", mapOf("message" to "no")))).path)
    }

    @Test
    fun `use around a reader still reports the reader's failure`() {
        repeat(3) {
            val e = failure(returns("using", returns("error", mapOf("message" to "no"))))
            assertEquals(listOf("using", "error"), e.path)
        }
    }

    @Test
    fun `a failure captured once fails the same way again`() {
        val failing = returns("cached", returns("error", mapOf("message" to "no")))
        val first = failure(failing)
        val second = failure(failing)
        assertEquals(first.path, second.path)
        assertEquals(first.reason, second.reason)
    }

    @Test
    fun `a filter finds every value it waits for in one evaluation`() {
        val e = failure(returns("array_filter", mapOf("array" to listOf("a", "b", "c"), "predicate" to returns("wait", returns("item", emptyList<Any?>())))))
        assertTrue(e.loading)
        assertEquals(listOf("a", "b", "c"), waits)
        assertEquals(listOf("array_filter", 0, "predicate", "wait"), e.path)
    }

    @Test
    fun `map array_map and yes read on past a value that is loading`() {
        failure(returns("map", mapOf("src" to emptyMap<String, Any?>(), "copy" to listOf(
            mapOf("value" to returns("wait", "x"), "to" to listOf("x")),
            mapOf("value" to returns("wait", "y"), "to" to listOf("y")),
        ))))
        failure(returns("array_map", mapOf("over" to listOf("p", "q"), "copy" to listOf(mapOf("value" to returns("wait", returns("item", emptyList<Any?>())), "to" to listOf("v"))))))
        failure(returns("yes", mapOf("if" to listOf(returns("wait", "i")), "unless" to listOf(returns("wait", "u")))))
        failure(returns("comparison", mapOf("equal" to mapOf("first_operand" to returns("wait", "l"), "second_operand" to returns("wait", "r")))))
        assertEquals(listOf("x", "y", "p", "q", "i", "u", "l", "r"), waits)
    }

    @Test
    fun `yes is false when a later condition decides it whatever is loading`() {
        assertEquals(false, engine.compute(returns("yes", mapOf("if" to listOf(returns("wait", "a"), false)))))
        assertEquals(false, engine.compute(returns("yes", mapOf("if" to listOf(returns("wait", "a")), "unless" to listOf(true)))))
        assertTrue(failure(returns("yes", mapOf("if" to listOf(returns("wait", "a"), true)))).loading)
    }

    @Test
    fun `a failure outright beats a value that is loading`() {
        val e = failure(returns("array_filter", mapOf("array" to listOf(1, 2), "predicate" to returns("either", listOf(
            mapOf("condition" to returns("comparison", mapOf("equal" to mapOf("first_operand" to returns("item", emptyList<Any?>()), "second_operand" to 1))), "value" to returns("wait", "one")),
            mapOf("value" to "not a boolean"),
        )))))
        assertTrue(!e.loading, e.message)
    }

    @Test
    fun `NaN equals itself as JSON and hashes agree with equality`() {
        assertTrue(jsonEquals(Double.NaN, Double.NaN))
        assertEquals(jsonHash(1), jsonHash(1.0))
        assertEquals(jsonHash(mapOf("a" to listOf(1, 0.0))), jsonHash(mapOf("a" to listOf(1L, -0.0))))
    }

    @Test
    fun `the same list is equal to itself without comparing its elements`() {
        var compared = 0
        val element = object { override fun equals(other: Any?): Boolean { compared++; return other === this }; override fun hashCode() = 0 }
        val list = List(1000) { element }
        assertTrue(jsonEquals(list, list))
        assertEquals(0, compared)
        assertTrue(jsonEquals(listOf(mapOf("a" to 1)), listOf(mapOf("a" to 1.0))), "a copy is still compared by what it holds")
    }

    @Test
    fun `an integer shape's bounds must be in order`() {
        assertFailsWith<IllegalArgumentException> { Shape.Integer(minimum = 2, maximum = 1) }
    }
}
