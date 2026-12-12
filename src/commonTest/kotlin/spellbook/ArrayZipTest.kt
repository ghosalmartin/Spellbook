package spellbook

import kotlin.test.Test

class ArrayZipTest {

    private fun thisValue(value: Any?): Map<String, Any?> = returns("this", mapOf("value" to value))

    @Test
    fun zip2() {
        val spec = mapOf("together" to listOf((1..3).map { mapOf("l" to it) }, (1..3).map { mapOf("r" to it) }))
        assertJson(
            (1..3).map { listOf(mapOf("l" to it), mapOf("r" to it)) },
            compute(returns("array_zip", spec)),
        )
    }

    @Test
    fun zip3() {
        val spec = mapOf("together" to listOf((11..13).toList(), (21..23).toList(), (31..37).toList()))
        assertJson(listOf(listOf(11, 21, 31), listOf(12, 22, 32), listOf(13, 23, 33)), compute(returns("array_zip", spec)))
    }

    @Test
    fun `zip3 flattened`() {
        val spec = mapOf("together" to listOf((11..13).toList(), (21..23).toList(), (31..37).toList()), "flattened" to true)
        assertJson(listOf(11, 21, 31, 12, 22, 32, 13, 23, 33), compute(returns("array_zip", spec)))
    }

    @Test
    fun zip1() {
        assertJson(listOf(listOf(1), listOf(2), listOf(3)), compute(returns("array_zip", mapOf("together" to listOf((1..3).toList())))))
    }

    @Test
    fun `zip1 flattened`() {
        val spec = mapOf("together" to listOf((1..3).toList()), "flattened" to true)
        assertJson(listOf(1, 2, 3), compute(returns("array_zip", spec)))
    }

    @Test
    fun `zip empty`() {
        assertJson(emptyList<Any?>(), compute(returns("array_zip", mapOf("together" to emptyList<Any?>()))))
    }

    @Test
    fun `zip empty because one array is empty`() {
        val spec = mapOf("together" to listOf(emptyList<Int>(), listOf(1, 2)))
        assertJson(emptyList<Any?>(), compute(returns("array_zip", spec)))
    }

    @Test
    fun composition() {
        val together = thisValue(
            listOf(
                (1..3).map { mapOf("l" to it) },
                thisValue((1..3).map { thisValue(mapOf("r" to it)) }),
            ),
        )
        assertJson(
            (1..3).map { listOf(mapOf("l" to it), mapOf("r" to it)) },
            compute(returns("array_zip", mapOf("together" to together))),
        )
    }
}
