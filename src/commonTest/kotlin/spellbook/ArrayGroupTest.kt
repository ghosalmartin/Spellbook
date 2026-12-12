package spellbook

import kotlin.test.Test

class ArrayGroupTest {

    private val oneToNine = (1..9).toList()

    private fun thisValue(value: Any?): Map<String, Any?> = returns("this", mapOf("value" to value))

    private fun item(vararg path: Any): Map<String, Any?> = returns("item", path.toList())

    @Test
    fun `into 1 2 3`() {
        val spec = mapOf("array" to oneToNine, "into" to mapOf("counts" to listOf(1, 2, 3)))
        assertJson(listOf(listOf(1), listOf(2, 3), listOf(4, 5, 6)), compute(returns("array_group", spec)))
    }

    @Test
    fun `into 1 2 3 with patterned overflow`() {
        val spec = mapOf("array" to oneToNine, "into" to mapOf("counts" to listOf(1, 2, 3), "overflow" to "patterned"))
        assertJson(
            listOf(listOf(1), listOf(2, 3), listOf(4, 5, 6), listOf(7), listOf(8, 9)),
            compute(returns("array_group", spec)),
        )
    }

    @Test
    fun `into 1 2 3 with computed overflow and reminder`() {
        val spec = mapOf(
            "array" to oneToNine,
            "into" to mapOf(
                "counts" to listOf(1, 2, 3),
                "overflow" to thisValue("patterned"),
                "remainder" to thisValue("trimmed"),
            ),
        )
        assertJson(
            listOf(listOf(1), listOf(2, 3), listOf(4, 5, 6), listOf(7), listOf(8, 9)),
            compute(returns("array_group", spec)),
        )
    }

    @Test
    fun `into 1 2 3 with grouped overflow`() {
        val spec = mapOf("array" to oneToNine, "into" to mapOf("counts" to listOf(1, 2, 3), "overflow" to "grouped"))
        assertJson(
            listOf(listOf(1), listOf(2, 3), listOf(4, 5, 6), listOf(7, 8, 9)),
            compute(returns("array_group", spec)),
        )
    }

    @Test
    fun `by name`() {
        val spec = mapOf(
            "array" to listOf(1, 2, 3, 1, 2, 3).shuffled().map { mapOf("name" to "No $it") },
            "by" to mapOf("value" to item("name"), "order" to "descending"),
        )
        assertJson(
            listOf(listOf(3, 3), listOf(2, 2), listOf(1, 1)).map { group -> group.map { mapOf("name" to "No $it") } },
            compute(returns("array_group", spec)),
        )
    }

    @Test
    fun `by name with computed order`() {
        val spec = mapOf(
            "array" to listOf(1, 2, 3, 1, 2, 3).shuffled().map { mapOf("name" to "No $it") },
            "by" to mapOf("value" to item("name"), "order" to thisValue("descending")),
        )
        assertJson(
            listOf(listOf(3, 3), listOf(2, 2), listOf(1, 1)).map { group -> group.map { mapOf("name" to "No $it") } },
            compute(returns("array_group", spec)),
        )
    }

    @Test
    fun `group array map and zip using map to reuse computed results`() {
        val src = listOf(
            mapOf("category" to "1", "name" to "A"),
            mapOf("category" to "1", "name" to "B"),
            mapOf("category" to "2", "name" to "C"),
        )
        // [[{name: A, category: 1}, {category: 1, name: B}], [{category: 2, name: C}]]
        val grouped = returns("array_group", mapOf("array" to src, "by" to mapOf("value" to item("category"))))
        // ["1", "2"]
        val categories = returns(
            "array_map",
            mapOf(
                "over" to item(),
                "flattened" to true,
                "copy" to listOf(mapOf("value" to item(0, "category"), "to" to emptyList<Any>())),
            ),
        )
        // [["A", "B"], ["C"]]
        val names = returns(
            "array_map",
            mapOf(
                "over" to item(),
                "copy" to listOf(
                    mapOf(
                        "value" to returns(
                            "array_map",
                            mapOf("over" to item(), "copy" to listOf(mapOf("value" to item("name"), "to" to emptyList<Any>()))),
                        ),
                        "to" to emptyList<Any>(),
                    ),
                ),
            ),
        )
        val zipped = returns(
            "map",
            mapOf(
                "src" to grouped,
                "dst" to returns("array_zip", mapOf("together" to listOf(categories, names), "flattened" to true)),
            ),
        )
        val dst = returns("array_map", mapOf("over" to zipped, "flattened" to true))
        assertJson(listOf("1", "A", "B", "2", "C"), compute(dst))
    }
}
