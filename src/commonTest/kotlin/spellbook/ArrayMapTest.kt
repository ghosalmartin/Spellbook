package spellbook

// Not covered yet: copy with formatted price (needs text)
// Not covered yet: copy with formatted date (needs text)
// Not covered yet: copy with formatted numbers (needs text)

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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

    @Test
    fun `copies of one key, of a literal or of an item, write as any copy does and fail as one does`() {
        val rows = listOf(mapOf("name" to "a", "nothing" to null), mapOf("name" to "b", "nothing" to null))
        val copy = { value: Any?, to: List<Any?> -> mapOf("value" to value, "to" to to) }
        val value = returns("array_map", mapOf("over" to rows, "copy" to listOf(
            copy("x", listOf("literal")), copy(item(listOf("name")), listOf("name")), copy(item(listOf("nothing")), listOf("nothing")),
            copy(mapOf("kept" to true), listOf("map")), copy(item(listOf("name")), listOf("deep", "name")),
        )))
        assertJson(listOf(
            mapOf("literal" to "x", "name" to "a", "nothing" to null, "map" to mapOf("kept" to true), "deep" to mapOf("name" to "a")),
            mapOf("literal" to "x", "name" to "b", "nothing" to null, "map" to mapOf("kept" to true), "deep" to mapOf("name" to "b")),
        ), compute(value))
        val missing = assertFailsWith<ComputeException> {
            compute(returns("array_map", mapOf("over" to rows, "copy" to listOf(copy(item(listOf("absent")), listOf("name"))))))
        }
        assertJson(listOf("array_map", 0, "copy", 0, "value", "item"), missing.path)
        assertJson(listOf(mapOf("name" to "fallback")), compute(returns("array_map", mapOf("over" to rows.take(1), "copy" to listOf(
            copy(returns("item", listOf("absent"), "fallback"), listOf("name")))))))
    }

    @Test
    fun `an app's own item keyword is used in copies too`() {
        val own = Compute(Compute.standard + ("item" to keyword(Signature("Always 7", Shape.Anything)) { 7 }))
        assertJson(listOf(mapOf("n" to 7)), own.compute(returns("array_map", mapOf("over" to listOf(mapOf("n" to 1)),
            "copy" to listOf(mapOf("value" to item(listOf("n")), "to" to listOf("n")))))))
    }

    @Test
    fun `a copy of an item nests as deep as any other expression`() {
        // The array_map is as deep as an expression may be, so the item it copies is one too deep.
        val nested = { over: List<Any?> ->
            var expression: Any? = returns("array_map", mapOf("over" to over, "copy" to listOf(mapOf("value" to item(listOf("n")), "to" to listOf("n")))))
            repeat(MAX_DEPTH - 1) { expression = returns("list", listOf(expression)) }
            expression
        }
        val present = assertFailsWith<ComputeException> { compute(nested(listOf(mapOf("n" to 1)))) }
        val absent = assertFailsWith<ComputeException> { compute(nested(listOf(mapOf("n" to null)))) }
        assertEquals(absent.message, present.message)
    }
}
