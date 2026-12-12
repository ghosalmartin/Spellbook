package spellbook

import kotlin.test.Test
import kotlin.test.assertFailsWith

class ArrayFilterTest {

    private val element = returns("item", listOf<Any?>())

    private fun comparison(operation: String, first: Any?, second: Any?, not: Boolean? = null): Map<String, Any?> {
        val operands = mutableMapOf("first_operand" to first, "second_operand" to second)
        if (not != null) operands["not"] = not
        return returns("comparison", mapOf(operation to operands))
    }

    @Test
    fun `filter ints`() {
        val value = returns("array_filter", mapOf(
            "array" to (1..9).toList(),
            "predicate" to returns("yes", mapOf(
                "if" to listOf(
                    comparison("less", element, 7),
                    comparison("equal", element, 5, not = true),
                ),
                "unless" to listOf(comparison("less", element, 4)),
            )),
        ))
        assertJson(listOf(4, 6), compute(value))
    }

    @Test
    fun `filter ints eith empty key path`() {
        val value = returns("array_filter", mapOf(
            "array" to (1..9).toList(),
            "predicate" to comparison("less", element, 4),
        ))
        assertJson(listOf(1, 2, 3), compute(value))
    }

    @Test
    fun `filter objects`() {
        val value = returns("array_filter", mapOf(
            "array" to (1..9).map { mapOf("int" to it) },
            "predicate" to comparison("less", returns("item", listOf("int")), 4, not = false),
        ))
        assertJson(listOf(1, 2, 3).map { mapOf("int" to it) }, compute(value))
    }

    @Test
    fun `filter objects where key path exists`() {
        val value = returns("array_filter", mapOf(
            "array" to (1..9).map { mapOf("int" to it) } + listOf(mapOf("bad" to "thing")),
            "predicate" to comparison("equal", returns("exists", mapOf("value" to returns("item", listOf("int")))), true),
        ))
        assertJson((1..9).map { mapOf("int" to it) }, compute(value))
    }

    @Test
    fun `filter objects by count at key path`() {
        fun nested(n: Int) = mapOf("deeply" to mapOf("nested" to mapOf("ints" to List(n) { 1 })))
        val value = returns("array_filter", mapOf(
            "array" to (1..9).map { nested(it) },
            "predicate" to comparison(
                "less",
                returns("count", mapOf("of" to returns("item", listOf("deeply", "nested", "ints")))),
                4,
            ),
        ))
        assertJson((1..3).map { nested(it) }, compute(value))
    }

    @Test
    fun `filter objects by count of string at key path`() {
        val value = returns("array_filter", mapOf(
            "array" to listOf(mapOf("name" to ""), mapOf("title" to ""), mapOf("title" to "ok"), mapOf("title" to "ok")),
            "predicate" to mapOf(
                "default" to false,
                Compute.RETURNS to mapOf("comparison" to mapOf("greater" to mapOf(
                    "first_operand" to returns("count", mapOf("of" to returns("item", listOf("title")))),
                    "second_operand" to 0,
                ))),
            ),
        ))
        assertJson(listOf(mapOf("title" to "ok"), mapOf("title" to "ok")), compute(value))
    }

    @Test
    fun `filter objects by boolean field`() {
        val value = returns("array_filter", mapOf(
            "array" to listOf(mapOf("display" to false), mapOf("display" to true), mapOf("display" to true), mapOf("display" to false)),
            "predicate" to returns("item", listOf("display"), default = true),
        ))
        assertJson(listOf(mapOf("display" to true), mapOf("display" to true)), compute(value))
    }

    @Test
    fun `filter objects by negated boolean field`() {
        val value = returns("array_filter", mapOf(
            "array" to listOf(mapOf("hide" to false), mapOf("hide" to true), mapOf("slide" to true), mapOf("hide" to false)),
            "predicate" to returns("yes", mapOf("unless" to listOf(returns("item", listOf("hide")))), default = true),
        ))
        assertJson(listOf(mapOf("hide" to false), mapOf("slide" to true), mapOf("hide" to false)), compute(value))
    }

    @Test
    fun `empty filter with predicate literal`() {
        val value = returns("array_filter", mapOf("array" to (1..9).toList(), "predicate" to true))
        assertJson((1..9).toList(), compute(value))
    }

    @Test
    fun `empty filter with default true`() {
        val value = returns("array_filter", mapOf(
            "array" to (1..9).toList(),
            "predicate" to mapOf("default" to true, Compute.RETURNS to "?"),
        ))
        assertJson((1..9).toList(), compute(value))
    }

    @Test
    fun `empty filter with default nil`() {
        // An empty map is a literal, not a boolean, so the predicate fails.
        val value = returns("array_filter", mapOf("array" to (1..9).toList(), "predicate" to mapOf<String, Any?>()))
        assertFailsWith<ComputeException> { compute(value) }
    }

    @Test
    fun `empty filter with default false`() {
        // A map without {returns} is a literal, not a boolean, so its default is never read and the predicate fails.
        val value = returns("array_filter", mapOf("array" to (1..9).toList(), "predicate" to mapOf("default" to false)))
        assertFailsWith<ComputeException> { compute(value) }
    }

    @Test
    fun `computed array`() {
        val value = returns("array_filter", mapOf(
            "array" to returns("this", mapOf("value" to (1..9).toList())),
            "predicate" to true,
        ))
        assertJson((1..9).toList(), compute(value))
    }

    @Test
    fun `computed array elements`() {
        val value = returns("array_filter", mapOf(
            "array" to (1..9).map { returns("this", mapOf("value" to it)) },
            "predicate" to true,
        ))
        assertJson((1..9).toList(), compute(value))
    }
}
