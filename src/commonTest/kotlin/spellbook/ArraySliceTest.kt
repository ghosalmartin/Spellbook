package spellbook

import kotlin.test.Test
import kotlin.test.assertFailsWith

class ArraySliceTest {

    private val oneToTen = (1..10).toList()

    @Test
    fun `empty range`() {
        assertJson(emptyList<Int>(), compute(returns("array_slice", mapOf("from" to 7, "to" to 7, "of" to oneToTen))))
    }

    @Test
    fun `mid range`() {
        assertJson(listOf(4, 5, 6, 7), compute(returns("array_slice", mapOf("from" to 3, "to" to 7, "of" to oneToTen))))
    }

    @Test
    fun `mid range objects`() {
        val of = listOf(mapOf("a" to 1), mapOf("b" to 2), mapOf("c" to 3), mapOf("d" to 4))
        assertJson(
            listOf(mapOf("b" to 2), mapOf("c" to 3)),
            compute(returns("array_slice", mapOf("from" to 1, "to" to 3, "of" to of))),
        )
    }

    @Test
    fun `mid range reversed`() {
        assertJson(
            listOf(7, 6, 5, 4),
            compute(returns("array_slice", mapOf("from" to 3, "to" to 7, "of" to oneToTen, "reversed" to true))),
        )
    }

    @Test
    fun `end range`() {
        assertJson(listOf(4, 5, 6, 7, 8, 9, 10), compute(returns("array_slice", mapOf("from" to 3, "of" to oneToTen))))
    }

    @Test
    fun `end range reversed`() {
        assertJson(
            listOf(7, 6, 5, 4, 3, 2, 1),
            compute(returns("array_slice", mapOf("from" to 3, "of" to oneToTen, "reversed" to true))),
        )
    }

    @Test
    fun `start range`() {
        assertJson(listOf(1, 2, 3), compute(returns("array_slice", mapOf("to" to 3, "of" to oneToTen))))
    }

    @Test
    fun `start range reversed`() {
        assertJson(listOf(10, 9, 8), compute(returns("array_slice", mapOf("to" to 3, "of" to oneToTen, "reversed" to true))))
    }

    @Test
    fun `full range`() {
        assertJson(oneToTen, compute(returns("array_slice", mapOf("of" to oneToTen))))
    }

    @Test
    fun `full range reversed`() {
        assertJson(oneToTen.reversed(), compute(returns("array_slice", mapOf("of" to oneToTen, "reversed" to true))))
    }

    @Test
    fun `missing of`() {
        // This fails.
        assertFailsWith<ComputeException> { compute(returns("array_slice", mapOf("from" to 7, "to" to 3))) }
    }

    @Test
    fun `from greater than to`() {
        // This fails.
        assertFailsWith<ComputeException> { compute(returns("array_slice", mapOf("from" to 7, "to" to 3, "of" to oneToTen))) }
    }

    @Test
    fun `from less than start index`() {
        assertJson(listOf(1, 2, 3), compute(returns("array_slice", mapOf("from" to -7, "to" to 3, "of" to oneToTen))))
    }

    @Test
    fun `to greater than end index`() {
        assertJson(listOf(8, 9, 10), compute(returns("array_slice", mapOf("from" to 7, "to" to 30, "of" to oneToTen))))
    }

    @Test
    fun `negative indices`() {
        // -7..<-3 is clamped to 0..<0, an empty slice rather than a failure.
        assertJson(emptyList<Int>(), compute(returns("array_slice", mapOf("from" to -7, "to" to -3, "of" to oneToTen))))
    }

    @Test
    fun `from negative to oversised`() {
        assertJson(oneToTen, compute(returns("array_slice", mapOf("from" to -7, "to" to 30, "of" to oneToTen))))
    }
}
