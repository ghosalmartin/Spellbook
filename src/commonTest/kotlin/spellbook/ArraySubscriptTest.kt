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
}
