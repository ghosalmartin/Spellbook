package spellbook

import kotlin.test.Test

class ArraySubscriptTest {

    private val oneToTen = (1..10).toList()

    @Test
    fun `returns subscript`() {
        // "of" was a placeholder, replaced by its value, 1...10.
        assertJson(4, compute(returns("array_subscript", mapOf("index" to 3, "of" to oneToTen))))
    }

    @Test
    fun `returns first`() {
        assertJson(1, compute(returns("array_subscript", mapOf("index" to 0, "of" to oneToTen))))
    }

    @Test
    fun `returns last`() {
        assertJson(10, compute(returns("array_subscript", mapOf("index" to 0, "of" to oneToTen, "reversed" to true))))
    }

    @Test
    fun `returns default`() {
        assertJson(
            0,
            compute(returns("array_subscript", mapOf("index" to 100, "of" to oneToTen, "reversed" to true), default = 0)),
        )
    }

    @Test
    fun `computes only the element asked for`() {
        var computed = 0
        val counting = Compute(Compute.standard + ("tick" to Keyword { spec -> computed++; spec }))
        val ticks = (0 until 100).map { returns("tick", it) }
        assertJson(3, counting.compute(returns("array_subscript", mapOf("index" to 3, "of" to ticks))))
        assertJson(96, counting.compute(returns("array_subscript", mapOf("index" to 3, "of" to ticks, "reversed" to true))))
        kotlin.test.assertEquals(2, computed)
    }
}
