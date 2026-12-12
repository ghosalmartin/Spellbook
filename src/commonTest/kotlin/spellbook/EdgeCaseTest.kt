package spellbook

import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Edge cases found in review, each kept by a test. */
class EdgeCaseTest {

    @Test
    fun `sorting with missing keys is consistent and puts them last`() {
        val array = (0 until 200).map { i -> if (i % 3 == 0) mapOf("name" to "n$i") else mapOf("rank" to (i * 7919) % 101) }
        for (order in listOf("ascending", "descending")) {
            @Suppress("UNCHECKED_CAST")
            val sorted = compute(returns("array_sort", mapOf("array" to array, "predicates" to listOf(mapOf("key_path" to listOf("rank"), "order" to order))))) as List<Map<String, Any?>>
            val ranks = sorted.takeWhile { "rank" in it }.map { it["rank"] as Int }
            assertEquals(if (order == "ascending") ranks.sorted() else ranks.sortedDescending(), ranks)
            assertTrue(sorted.drop(ranks.size).none { "rank" in it })
        }
    }

    @Test
    fun `sorting mixed kinds is consistent`() {
        val sorted = compute(returns("array_sort", mapOf("array" to listOf("b", 2, true, "a", 1, null), "predicates" to listOf(mapOf("order" to "ascending")))))
        assertJson(listOf(1, 2, "a", "b", true, null), sorted)
    }

    @Test
    fun `either computes a candidate only when it reaches it`() {
        assertJson(1, compute(returns("either", listOf(mapOf("value" to 1), returns("error", mapOf("message" to "boom"))))))
    }

    @Test
    fun `yes stops at the first deciding condition`() {
        assertJson(false, compute(returns("yes", mapOf("if" to listOf(false, returns("error", mapOf("message" to "boom")))))))
        assertJson(false, compute(returns("yes", mapOf("unless" to listOf(true, returns("error", mapOf("message" to "boom")))))))
    }

    @Test
    fun `a huge index in a key path fails instead of exhausting memory`() {
        assertFailsWith<ComputeException> {
            compute(returns("map", mapOf("src" to emptyMap<String, Any?>(), "copy" to listOf(mapOf("value" to 1, "to" to listOf("a", 300_000_000))))))
        }
    }

    @Test
    fun `a string key into a list with more path fails`() {
        assertFailsWith<ComputeException> {
            compute(returns("map", mapOf("src" to mapOf("l" to listOf(1, 2)), "copy" to listOf(mapOf("value" to listOf(9), "to" to listOf("l", "a", "b"))))))
        }
    }

    @Test
    fun `an empty root is created like any empty value`() {
        assertJson(mapOf("a" to 1), compute(returns("map", mapOf("src" to null, "copy" to listOf(mapOf("value" to 1, "to" to listOf("a")))))))
    }

    @Test
    fun `date fields may be expressions`() {
        assertJson(Instant.fromEpochSeconds(5), compute(returns("date", mapOf("since" to returns("this", mapOf("value" to mapOf("epoch" to 5)))))))
        assertJson(Instant.fromEpochSeconds(0), compute(returns("date", mapOf("from" to returns("this", mapOf("value" to mapOf("iso" to "1970-01-01T00:00:00Z")))))))
    }

    @Test
    fun `a non-finite epoch fails`() {
        assertFailsWith<ComputeException> { compute(returns("date", mapOf("since" to mapOf("epoch" to Double.NaN)))) }
    }

    @Test
    fun `a null element is still an element`() {
        val filtered = compute(returns("array_filter", mapOf(
            "array" to listOf(1, null, 2),
            "predicate" to returns("comparison", mapOf("equal" to mapOf("first_operand" to returns("item", emptyList<Any?>()), "second_operand" to null))),
        )))
        assertJson(listOf(null), filtered)
    }

    @Test
    fun `numbers read as dates count from the Unix epoch`() {
        assertJson(0.0, compute(returns("seconds", mapOf("from" to 0, "to" to returns("date", mapOf("since" to mapOf("epoch" to 0)))))))
    }

    @Test
    fun `dates compare with numbers and ISO strings`() {
        val date = Instant.fromEpochSeconds(100)
        assertJson(true, compute(returns("comparison", mapOf("equal" to mapOf("first_operand" to date, "second_operand" to 100)))))
        assertJson(true, compute(returns("comparison", mapOf("less" to mapOf("first_operand" to date, "second_operand" to "2024-01-01T00:00:00Z")))))
    }

    @Test
    fun `NaN has no order`() {
        assertFailsWith<ComputeException> { compute(returns("comparison", mapOf("greater" to mapOf("first_operand" to Double.NaN, "second_operand" to 1)))) }
    }

    @Test
    fun `negative zero equals zero in every comparison`() {
        assertJson(false, compute(returns("comparison", mapOf("less" to mapOf("first_operand" to -0.0, "second_operand" to 0.0)))))
        assertJson(true, compute(returns("comparison", mapOf("equal" to mapOf("first_operand" to -0.0, "second_operand" to 0.0)))))
    }

    @Test
    fun `longs and doubles compare exactly`() {
        assertJson(true, compute(returns("comparison", mapOf("greater" to mapOf("first_operand" to (1L shl 53) + 1, "second_operand" to (1L shl 53).toDouble())))))
    }

    @Test
    fun `abs of the smallest integer is positive`() {
        assertJson(2147483648L, compute(returns("number", mapOf("from" to mapOf("abs" to Int.MIN_VALUE)))))
    }

    @Test
    fun `grouping many values stays correct`() {
        val array = (0 until 1000).map { mapOf("id" to it % 500) }
        @Suppress("UNCHECKED_CAST")
        val groups = compute(returns("array_group", mapOf("array" to array, "by" to mapOf("value" to returns("item", listOf("id")))))) as List<List<Any?>>
        assertEquals(500, groups.size)
        assertTrue(groups.all { it.size == 2 })
    }

    @Test
    fun `grouping treats equal numbers as one group`() {
        val groups = compute(returns("array_group", mapOf("array" to listOf(1, 1.0, 2), "by" to mapOf("value" to returns("item", emptyList<Any?>())))))
        assertJson(listOf(listOf(1, 1.0), listOf(2)), groups)
    }

    @Test
    fun `deep nesting fails instead of overflowing`() {
        var value: Any? = true
        repeat(MAX_DEPTH + 10) { value = returns("this", mapOf("value" to value)) }
        val e = assertFailsWith<ComputeException> { compute(value) }
        assertTrue("nest" in e.reason)
    }

    @Test
    fun `array_map key paths may depend on the element`() {
        val mapped = compute(returns("array_map", mapOf(
            "over" to listOf(mapOf("k" to "a", "v" to 1), mapOf("k" to "b", "v" to 2)),
            "copy" to listOf(mapOf("value" to returns("item", listOf("v")), "to" to listOf(returns("item", listOf("k"))))),
        )))
        assertJson(listOf(mapOf("a" to 1), mapOf("b" to 2)), mapped)
    }

    @Test
    fun `array_map copies may be an expression`() {
        val mapped = compute(returns("array_map", mapOf(
            "over" to listOf(mapOf("v" to 1)),
            "copy" to returns("this", mapOf("value" to listOf(mapOf("value" to returns("item", listOf("v")), "to" to listOf("x"))))),
        )))
        assertJson(listOf(mapOf("x" to 1)), mapped)
    }

    @Test
    fun `array_map failures say which element and copy`() {
        val e = assertFailsWith<ComputeException> {
            compute(returns("array_map", mapOf(
                "over" to listOf(mapOf("v" to 1), mapOf("w" to 2)),
                "copy" to listOf(mapOf("value" to returns("item", listOf("v")), "to" to listOf("x"))),
            )))
        }
        assertEquals(listOf("array_map", 1, "copy", 0, "value", "item"), e.path)
    }
}
