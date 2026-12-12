package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Keywords for what content couldn't say before. */
class GapTest {

    private val wait = Keyword { spec -> loading("Waiting for $spec") }
    private val engine = Compute(Compute.standard + ("wait" to wait))
    private fun run(value: Any?, element: Any? = null) = if (element == null) engine.compute(value) else engine.compute(value, element)
    private fun failure(value: Any?) = assertFailsWith<ComputeException> { engine.compute(value) }
    private val boom = returns("error", mapOf("message" to "boom"))

    @Test
    fun `any is true when one condition is and stops there`() {
        assertJson(true, run(returns("any", listOf(false, true, boom))))
        assertJson(false, run(returns("any", listOf(false, false))))
        assertJson(false, run(returns("any", emptyList<Any?>())))
        assertEquals(listOf("any", 1, "error"), failure(returns("any", listOf(false, boom))).path)
    }

    @Test
    fun `any is true despite a condition that is loading when a later one is true`() {
        assertJson(true, run(returns("any", listOf(returns("wait", "a"), true))))
        assertTrue(failure(returns("any", listOf(returns("wait", "a"), false))).loading)
    }

    @Test
    fun `object computes each value one level deep`() {
        val made = run(returns("object", mapOf(
            "title" to "Trending",
            "count" to returns("count", mapOf("of" to listOf(1, 2))),
            "nested" to mapOf("left" to returns("count", mapOf("of" to listOf(1)))),
        )))
        assertJson(mapOf("title" to "Trending", "count" to 2, "nested" to mapOf("left" to returns("count", mapOf("of" to listOf(1))))), made)
        assertEquals(listOf("object", "count", "error"), failure(returns("object", mapOf("count" to boom))).path)
    }

    @Test
    fun `list computes each element`() {
        assertJson(listOf(1, 2), run(returns("list", listOf(1, returns("count", mapOf("of" to listOf(1, 2)))))))
    }

    @Test
    fun `item keys may be expressions`() {
        val element = mapOf("regions" to mapOf("GB" to true), "key" to "GB")
        assertJson(true, run(returns("item", listOf("regions", returns("item", listOf("key")))), element))
        assertTrue(failure(returns("array_filter", mapOf("array" to listOf(element), "predicate" to returns("item", listOf("regions", returns("wait", "region")))))).loading)
    }

    @Test
    fun `sort keys may be computed for each element`() {
        val ranks = mapOf("a" to 3, "b" to 1, "c" to 2)
        val sorted = run(returns("array_sort", mapOf(
            "array" to listOf("a", "b", "c", "d"),
            "predicates" to listOf(mapOf(
                "value" to returns("map", mapOf("src" to ranks, "copy" to listOf(mapOf("value" to returns("item", listOf(returns("this", mapOf("value" to "placeholder")))), "to" to emptyList<Any?>())))),
                "order" to "ascending",
            )),
        )))
        // "placeholder" isn't a key of ranks, so every key fails and sorts last: the order is kept.
        assertJson(listOf("a", "b", "c", "d"), sorted)
        val byLength = run(returns("array_sort", mapOf(
            "array" to listOf("ccc", "a", "bb"),
            "predicates" to listOf(mapOf("value" to returns("count", mapOf("of" to returns("item", emptyList<Any?>()))), "order" to "descending")),
        )))
        assertJson(listOf("ccc", "bb", "a"), byLength)
    }

    @Test
    fun `a sort predicate has a key path or a value but not both`() {
        failure(returns("array_sort", mapOf("array" to listOf(1), "predicates" to listOf(mapOf("key_path" to emptyList<Any?>(), "value" to 1, "order" to "ascending")))))
    }

    @Test
    fun `a sort key that is loading makes the sort loading`() {
        assertTrue(failure(returns("array_sort", mapOf("array" to listOf(1, 2), "predicates" to listOf(mapOf("value" to returns("wait", "k"), "order" to "ascending"))))).loading)
    }

    @Test
    fun `containing finds text ignoring case`() {
        fun containing(a: Any?, b: Any?) = run(returns("comparison", mapOf("containing" to mapOf("first_operand" to a, "second_operand" to b))))
        assertJson(true, containing("Return to Harbour", "harb"))
        assertJson(true, containing("Return to Harbour", ""))
        assertJson(false, containing("Return to Harbour", "lighthouse"))
        failure(returns("comparison", mapOf("containing" to mapOf("first_operand" to 1, "second_operand" to "a"))))
    }
}
