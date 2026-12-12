package spellbook

import kotlin.test.Test

class ArraySortTest {

    private val unsorted = listOf(3, 1, 2, 5, 4)

    private fun predicate(order: String, keyPath: List<Any>? = null): Map<String, Any?> =
        if (keyPath == null) mapOf("order" to order) else mapOf("key_path" to keyPath, "order" to order)

    @Test
    fun `sort on empty`() {
        assertJson(unsorted, compute(returns("array_sort", mapOf("array" to unsorted))))
    }

    @Test
    fun `sort on missing key path`() {
        val spec = mapOf("array" to unsorted, "predicates" to listOf(predicate("descending")))
        assertJson(listOf(5, 4, 3, 2, 1), compute(returns("array_sort", spec)))
    }

    @Test
    fun `sort on empty key path`() {
        val spec = mapOf("array" to unsorted, "predicates" to listOf(predicate("descending", emptyList())))
        assertJson(listOf(5, 4, 3, 2, 1), compute(returns("array_sort", spec)))
    }

    @Test
    fun `sort on bad key path`() {
        val spec = mapOf("array" to unsorted, "predicates" to listOf(predicate("descending", listOf("bad"))))
        assertJson(unsorted, compute(returns("array_sort", spec)))
    }

    @Test
    fun `sort on one bad and one good key path`() {
        val spec = mapOf(
            "array" to unsorted,
            "predicates" to listOf(predicate("descending", listOf("bad")), predicate("descending", emptyList())),
        )
        assertJson(listOf(5, 4, 3, 2, 1), compute(returns("array_sort", spec)))
    }

    @Test
    fun `sort objects`() {
        val array = listOf(
            mapOf("point" to mapOf("x" to 1, "y" to 3)),
            mapOf("point" to mapOf("x" to 2, "y" to 3)),
            mapOf("point" to mapOf("x" to 3, "y" to 3)),
            mapOf("point" to mapOf("x" to 3, "y" to 2)),
            mapOf("point" to mapOf("x" to 3, "y" to 1)),
        )
        val spec = mapOf(
            "array" to array.shuffled(),
            "predicates" to listOf(predicate("ascending", listOf("point", "x")), predicate("descending", listOf("point", "y"))),
        )
        assertJson(array, compute(returns("array_sort", spec)))
    }
}
