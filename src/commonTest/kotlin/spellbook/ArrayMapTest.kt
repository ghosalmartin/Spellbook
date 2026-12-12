package spellbook

// Not covered yet: copy with formatted price (needs text)
// Not covered yet: copy with formatted date (needs text)
// Not covered yet: copy with formatted numbers (needs text)

import kotlin.test.Test

class ArrayMapTest {

    private val item = { path: List<Any?> -> returns("item", path) }

    @Test
    fun identity() {
        assertJson((1..9).toList(), compute(returns("array_map", mapOf("over" to (1..9).toList()))))
    }

    @Test
    fun `flat map`() {
        val value = returns("array_map", mapOf(
            "over" to listOf(0, (1..9).toList(), (10..19).toList(), 20),
            "flattened" to true,
        ))
        assertJson((0..20).toList(), compute(value))
    }

    @Test
    fun `flat map over empty array`() {
        val value = returns("array_map", mapOf("over" to listOf<Any?>(), "flattened" to true))
        assertJson(listOf<Any?>(), compute(value))
    }

    @Test
    fun `copy into self false`() {
        val value = returns("array_map", mapOf(
            "over" to (1..9).toList(),
            "copy" to listOf(mapOf("value" to item(listOf()), "to" to listOf("int"))),
        ))
        assertJson((1..9).map { mapOf("int" to it) }, compute(value))
    }

    @Test
    fun `flattening multidimensional arrays implicitly`() {
        val value = returns("array_map", mapOf(
            "over" to listOf(listOf(1), listOf(2, 3), listOf(4, 5, 6)),
            "flattened" to true,
        ))
        assertJson(listOf(1, 2, 3, 4, 5, 6), compute(value))
    }

    @Test
    fun `flattening multidimensional arrays explicitly`() {
        val value = returns("array_map", mapOf(
            "over" to listOf(listOf(1), listOf(2, 3), listOf(4, 5, 6)),
            "flattened" to true,
            "copy" to listOf(mapOf("value" to item(listOf()), "to" to listOf<Any?>())),
        ))
        assertJson(listOf(1, 2, 3, 4, 5, 6), compute(value))
    }

    @Test
    fun `flattening multidimensional arrays from subpaths`() {
        val value = returns("array_map", mapOf(
            "over" to listOf(
                mapOf("items" to listOf(1)),
                mapOf("items" to listOf(2, 3)),
                mapOf("items" to listOf(4, 5, 6)),
            ),
            "flattened" to true,
            "copy" to listOf(mapOf("value" to item(listOf("items")), "to" to listOf<Any?>())),
        ))
        assertJson(listOf(1, 2, 3, 4, 5, 6), compute(value))
    }

    @Test
    fun `flattening multidimensional arrays from indexed subpaths`() {
        val value = returns("array_map", mapOf(
            "over" to listOf(
                mapOf("items" to listOf(mapOf("y" to "a", "x" to 1))),
                mapOf("items" to listOf(mapOf("y" to "b", "x" to 2), mapOf("y" to "c", "x" to 3))),
                mapOf("items" to listOf(mapOf("y" to "d", "x" to 4))),
            ),
            "flattened" to true,
            "copy" to listOf(mapOf("value" to item(listOf("items", 0, "x")), "to" to listOf<Any?>())),
        ))
        assertJson(listOf(1, 2, 4), compute(value))
    }

    @Test
    fun `copy into self true`() {
        val value = returns("array_map", mapOf(
            "over" to (1..9).map { mapOf("int" to it) },
            "copy" to listOf(mapOf(
                "value" to returns("exists", mapOf("value" to item(listOf("int")))),
                "to" to listOf("has", "int"),
            )),
            "into_self" to true,
        ))
        assertJson((1..9).map { mapOf("int" to it, "has" to mapOf("int" to true)) }, compute(value))
    }

    @Test
    fun `zip then map`() {
        val value = returns("array_map", mapOf(
            "over" to returns("array_zip", mapOf(
                "together" to listOf(
                    returns("this", mapOf("value" to (1..3).map { mapOf("l" to it) })),
                    (1..5).map { mapOf("r" to it) },
                ),
            )),
            "copy" to listOf(
                mapOf("value" to item(listOf(0, "l")), "to" to listOf("l")),
                mapOf("value" to item(listOf(1, "r")), "to" to listOf("r")),
            ),
        ))
        assertJson((1..3).map { mapOf("l" to it, "r" to it) }, compute(value))
    }

    @Test
    fun `zip then map into`() {
        val value = returns("array_map", mapOf(
            "over" to returns("array_zip", mapOf(
                "together" to listOf(
                    (1..3).map { mapOf("l" to it, "x" to 5) },
                    (1..5).map { mapOf("r" to it) },
                ),
            )),
            "copy" to listOf(
                mapOf("value" to item(listOf(0)), "to" to returns("this", mapOf("value" to listOf<Any?>()))),
                mapOf("value" to item(listOf(1, "r")), "to" to listOf("r")),
            ),
        ))
        assertJson((1..3).map { mapOf("l" to it, "r" to it, "x" to 5) }, compute(value))
    }

    @Test
    fun `index to puts each result's index in it, and leaves results that aren't maps alone`() {
        val value = returns("array_map", mapOf(
            "over" to listOf("a", "b", 3),
            "copy" to listOf(mapOf("value" to item(listOf()), "to" to listOf("v"))),
            "index_to" to "at",
        ))
        assertJson(listOf(mapOf("v" to "a", "at" to 0), mapOf("v" to "b", "at" to 1), mapOf("v" to 3, "at" to 2)), compute(value))
        assertJson(listOf(1, 2), compute(returns("array_map", mapOf("over" to listOf(1, 2), "index_to" to "at"))))
    }
}
