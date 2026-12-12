package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MathTest {

    private fun math(operation: String, spec: Any?): Any? = compute(returns("math", mapOf(operation to spec)))

    private fun fails(operation: String, spec: Any?): ComputeException = assertFailsWith<ComputeException> { math(operation, spec) }

    @Test
    fun `add any number of numbers`() {
        assertEquals(6, math("add", listOf(1, 2, 3)))
        assertEquals(0, math("add", emptyList<Any?>()))
        assertEquals(3.5, math("add", listOf(1, 2.5)))
    }

    @Test
    fun `subtract multiply divide`() {
        assertEquals(7, math("subtract", listOf(10, 3)))
        assertEquals(24, math("multiply", listOf(2, 3, 4)))
        assertEquals(1, math("multiply", emptyList<Any?>()))
        assertEquals(2, math("divide", listOf(6, 3)))
        assertEquals(3.5, math("divide", listOf(7, 2)))
        assertEquals(2.5, math("divide", listOf(5.0, 2)))
    }

    @Test
    fun `whole answers from integers are integers`() {
        assertIs<Int>(math("add", listOf(1, 2)))
        assertIs<Int>(math("divide", listOf(6, 3)))
        assertIs<Double>(math("divide", listOf(6.0, 3)))
        assertIs<Long>(math("add", listOf(Int.MAX_VALUE, 1)))
        assertEquals(Int.MAX_VALUE.toLong() + 1, math("add", listOf(Int.MAX_VALUE, 1)))
        // Past a Long, a double, rather than overflowing.
        assertIs<Double>(math("multiply", listOf(Long.MAX_VALUE, 2)))
        assertIs<Double>(math("add", listOf(Long.MAX_VALUE, 1)))
    }

    @Test
    fun `binary operations take two numbers`() {
        fails("subtract", listOf(1))
        fails("divide", listOf(1, 2, 3))
        fails("subtract", listOf(1, "2"))
    }

    @Test
    fun `division by zero fails so the default applies`() {
        fails("divide", listOf(1, 0))
        fails("divide", listOf(1.5, 0.0))
        fails("modulo", listOf(1, 0))
        assertEquals("–", compute(returns("math", mapOf("divide" to listOf(1, 0)), default = "–")))
    }

    @Test
    fun `modulo takes the divisor's sign`() {
        assertEquals(1, math("modulo", listOf(7, 3)))
        assertEquals(2, math("modulo", listOf(-1, 3)))
        assertEquals(1.5, math("modulo", listOf(5.5, 2)))
    }

    @Test
    fun `modulo of a tiny number of the other sign stays inside the cycle`() {
        assertEquals(0.0, math("modulo", listOf(-1e-20, 3)))
        assertEquals(0.0, math("modulo", listOf(1e-20, -3)))
    }

    @Test
    fun `power`() {
        assertEquals(1024, math("power", listOf(2, 10)))
        assertIs<Long>(math("power", listOf(2, 40)))
        assertEquals(0.25, math("power", listOf(2, -2)))
        assertEquals(3.0, math("power", listOf(9, 0.5)))
        assertEquals(-1, math("power", listOf(-1, 1001)))
        assertIs<Double>(math("power", listOf(10, 30)))
        fails("power", listOf(-8, 0.5))
        fails("power", listOf(10, 400))
    }

    @Test
    fun `negate`() {
        assertEquals(-5, math("negate", 5))
        assertEquals(1.5, math("negate", -1.5))
        assertIs<Double>(math("negate", Long.MIN_VALUE))
    }

    @Test
    fun `round to places`() {
        assertEquals(3, math("round", mapOf("value" to 2.5)))
        assertIs<Int>(math("round", mapOf("value" to 2.5)))
        assertEquals(-3, math("round", mapOf("value" to -2.5)))
        assertEquals(3.14, math("round", mapOf("value" to 3.14159, "places" to 2)))
        // Rounded as written in decimal, not as its binary value, 1.00499999999999989...
        assertEquals(1.01, math("round", mapOf("value" to 1.005, "places" to 2)))
        assertEquals(1200, math("round", mapOf("value" to 1234, "places" to -2)))
        assertEquals(1300, math("round", mapOf("value" to 1250.0, "places" to -2)))
        assertEquals(5, math("round", mapOf("value" to 5, "places" to 2)))
        assertEquals(0, math("round", mapOf("value" to 0.0001)))
        assertEquals(1, math("round", mapOf("value" to 0.0001, "rounding" to "up")))
        assertEquals(0.001, math("round", mapOf("value" to 1e-7, "places" to 3, "rounding" to "ceiling")))
    }

    @Test
    fun `round with each rounding`() {
        fun round(value: Any, rounding: String) = math("round", mapOf("value" to value, "rounding" to rounding))
        assertEquals(2, round(2.5, "half_even"))
        assertEquals(4, round(3.5, "half_even"))
        assertEquals(2, round(2.5, "half_down"))
        assertEquals(3, round(2.51, "half_down"))
        assertEquals(3, round(2.1, "ceiling"))
        assertEquals(-2, round(-2.9, "ceiling"))
        assertEquals(-3, round(-2.1, "floor"))
        assertEquals(-2, round(-2.9, "down"))
        assertEquals(-3, round(-2.1, "up"))
        assertEquals(10, round(9.5, "half_up"))
        fails("round", mapOf("value" to 1.5, "rounding" to "sideways"))
        fails("round", mapOf("value" to 1.5, "places" to 99))
    }

    @Test
    fun `clamp`() {
        assertEquals(10, math("clamp", mapOf("value" to 15, "min" to 0, "max" to 10)))
        assertEquals(0, math("clamp", mapOf("value" to -3, "min" to 0, "max" to 10)))
        assertEquals(2.5, math("clamp", mapOf("value" to 2.5, "min" to 0, "max" to 10)))
        fails("clamp", mapOf("value" to 1, "min" to 10, "max" to 0))
        fails("clamp", mapOf("value" to 1, "min" to 0))
    }

    @Test
    fun `interpolate`() {
        assertEquals(5.0, math("interpolate", mapOf("from" to 0, "to" to 10, "amount" to 0.5)))
        assertEquals(20, math("interpolate", mapOf("from" to 10, "to" to 20, "amount" to 1)))
        assertEquals(-10.0, math("interpolate", mapOf("from" to 10, "to" to 20, "amount" to -2.0)))
    }

    @Test
    fun `sum average min and max of numbers`() {
        assertEquals(10, math("sum", listOf(1, 2, 3, 4)))
        assertEquals(0, math("sum", emptyList<Any?>()))
        assertEquals(2, math("average", listOf(1, 2, 3)))
        assertEquals(2.5, math("average", listOf(1, 2, 3, 4)))
        assertEquals(1, math("min", listOf(3, 1, 2)))
        assertEquals(3.5, math("max", listOf(3, 3.5, 2)))
        fails("average", emptyList<Any?>())
        fails("max", emptyList<Any?>())
        fails("min", listOf(1, "2"))
    }

    @Test
    fun `totals of a basket by key path`() {
        val basket = listOf(
            mapOf("name" to "Tea", "price" to mapOf("amount" to 3.5)),
            mapOf("name" to "Cake", "price" to mapOf("amount" to 2.25)),
            mapOf("name" to "Jam", "price" to mapOf("amount" to 4)),
        )
        fun total(operation: String) = math(operation, mapOf("array" to basket, "key_path" to listOf("price", "amount")))
        assertEquals(9.75, total("sum"))
        assertEquals(3.25, total("average"))
        assertEquals(2.25, total("min"))
        assertEquals(4, total("max"))
        assertEquals(6, math("sum", mapOf("array" to listOf(1, 2, 3))))
    }

    @Test
    fun `a missing or wrong number in an element fails with where`() {
        val e = fails("sum", mapOf("array" to listOf(mapOf("price" to 1), mapOf("cost" to 2)), "key_path" to listOf("price")))
        assertEquals(listOf("math", "sum", "array", 1), e.path)
        fails("sum", mapOf("array" to listOf(mapOf("price" to "1")), "key_path" to listOf("price")))
        fails("sum", "1, 2")
    }

    @Test
    fun `sum of array_map`() {
        // Each line's price times its quantity, then the total.
        val lines = listOf(mapOf("price" to 2, "quantity" to 3), mapOf("price" to 1.5, "quantity" to 2))
        val subtotals = returns(
            "array_map",
            mapOf(
                "over" to lines,
                "copy" to listOf(
                    mapOf(
                        "value" to returns("math", mapOf("multiply" to listOf(returns("item", listOf("price")), returns("item", listOf("quantity"))))),
                        "to" to listOf("subtotal"),
                    ),
                ),
            ),
        )
        assertEquals(9.0, math("sum", mapOf("array" to subtotals, "key_path" to listOf("subtotal"))))
    }

    @Test
    fun `operands may be expressions with defaults`() {
        val count = returns("count", mapOf("of" to listOf(1, 2, 3)))
        val missing = returns("array_subscript", mapOf("index" to 9, "of" to listOf(1)), default = 10)
        assertEquals(13, math("add", listOf(count, missing)))
        assertEquals(true, compute(returns("comparison", mapOf("greater" to mapOf("first_operand" to returns("math", mapOf("add" to listOf(count, 1))), "second_operand" to 3)))))
    }

    @Test
    fun `wrong types fail`() {
        val e = fails("add", listOf(1, "two"))
        assertEquals(listOf("math", "add", 1), e.path)
        fails("negate", "1")
        fails("add", listOf(1, null))
        fails("add", listOf(1, Double.NaN))
        fails("round", mapOf("value" to "1.5"))
    }

    @Test
    fun `one operation and only one`() {
        assertFailsWith<ComputeException> { compute(returns("math", mapOf("add" to listOf(1), "negate" to 1))) }
        assertFailsWith<ComputeException> { compute(returns("math", mapOf("plus" to listOf(1)))) }
    }

    @Test
    fun `random integer between min and max`() {
        repeat(50) {
            val n = math("random", mapOf("min" to 1, "max" to 6))
            assertIs<Int>(n)
            assertTrue(n in 1..6)
        }
        assertEquals(4, math("random", mapOf("min" to 4, "max" to 4)))
        fails("random", mapOf("min" to 6, "max" to 1))
        fails("random", mapOf("min" to 1.5, "max" to 2))
    }
}
