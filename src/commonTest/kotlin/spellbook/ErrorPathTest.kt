package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Failures say where in the expression they happened. */
class ErrorPathTest {

    private fun failure(value: Any?, element: Any? = null) = assertFailsWith<ComputeException> { compute(value, element) }

    @Test
    fun `a wrong type names the field it was read from`() {
        val e = failure(returns("comparison", mapOf("less" to mapOf("first_operand" to "abc", "second_operand" to listOf(1)))))
        assertEquals(listOf("comparison", "less"), e.path)
        assertEquals("comparison.less: Cannot tell which of \"abc\" and a list of 1 is less", e.message)
    }

    @Test
    fun `a missing field is named`() {
        val e = failure(returns("array_subscript", mapOf("of" to listOf(1))))
        assertEquals(listOf("array_subscript", "index"), e.path)
        assertEquals("array_subscript.index: Missing index", e.message)
    }

    @Test
    fun `list elements are indexed`() {
        val e = failure(returns("yes", mapOf("if" to listOf(true, "yes"))))
        assertEquals(listOf("yes", "if", 1), e.path)
        assertEquals("yes.if[1]: Expected a boolean but got \"yes\"", e.message)
    }

    @Test
    fun `nested expressions add their keywords`() {
        val e = failure(
            returns("yes", mapOf("if" to listOf(
                returns("comparison", mapOf("greater" to mapOf(
                    "first_operand" to returns("number", mapOf("from" to mapOf("abs" to "ten"))),
                    "second_operand" to 1,
                )))
            )))
        )
        assertEquals(listOf("yes", "if", 0, "comparison", "greater", "first_operand", "number", "from", "abs"), e.path)
        assertEquals("yes.if[0].comparison.greater.first_operand.number.from.abs: Expected a number but got \"ten\"", e.message)
    }

    @Test
    fun `either reports its last branch`() {
        val e = failure(returns("either", listOf(
            mapOf("condition" to false, "value" to 1),
            mapOf("condition" to "maybe", "value" to 2),
        )))
        assertEquals(listOf("either", 1, "condition"), e.path)
        assertEquals("either[1].condition: No branch succeeded; the last failed because Expected a boolean but got \"maybe\"", e.message)
    }

    @Test
    fun `elements of a filtered array are indexed`() {
        val e = failure(returns("array_filter", mapOf(
            "array" to listOf(mapOf("n" to 1), mapOf("m" to 2)),
            "predicate" to returns("comparison", mapOf("equal" to mapOf("first_operand" to returns("item", listOf("n")), "second_operand" to 1))),
        )))
        assertEquals(listOf("array_filter", 1, "predicate", "comparison", "equal", "first_operand", "item"), e.path)
    }

    @Test
    fun `copies of a map are indexed`() {
        val e = failure(returns("map", mapOf(
            "src" to mapOf("a" to 1),
            "copy" to listOf(
                mapOf("value" to 1, "to" to listOf("x")),
                mapOf("value" to 2),
            ),
        )))
        assertEquals(listOf("map", "copy", 1, "to"), e.path)
        assertEquals("map.copy[1].to: Missing to", e.message)
    }

    @Test
    fun `a keyword that throws something else fails like any other`() {
        val e = failure(returns("comparison", mapOf("matching" to mapOf("first_operand" to "a", "second_operand" to "("))))
        assertEquals(listOf("comparison", "matching"), e.path)
    }

    @Test
    fun `an unknown keyword is named`() {
        val e = failure(returns("yes", mapOf("if" to listOf(returns("nope", null)))))
        assertEquals(listOf("yes", "if", 0), e.path)
        assertEquals("yes.if[0]: Unknown keyword 'nope'", e.message)
    }

    @Test
    fun `a failing default says so`() {
        val e = failure(returns("error", mapOf("message" to "first"), default = returns("array_subscript", mapOf("index" to 9, "of" to listOf(1)))))
        assertEquals(listOf("default", "array_subscript"), e.path)
    }

    @Test
    fun `a default hides the failure`() {
        assertJson(false, compute(returns("yes", mapOf("if" to listOf("yes")), default = false)))
    }
}
