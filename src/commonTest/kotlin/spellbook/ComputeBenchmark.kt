package spellbook

import kotlin.test.Test
import kotlin.time.TimeSource

/** Rough timings of typical workloads. Run with BENCHMARK=true in the environment; skipped otherwise. */
internal class ComputeBenchmark {

    private fun r(k: String, spec: Any?) = mapOf(Compute.RETURNS to mapOf(k to spec))
    private fun r(k: String, spec: Any?, d: Any?) = mapOf(Compute.RETURNS to mapOf(k to spec), Compute.DEFAULT to d)

    private val items = (0 until 1000).map { i ->
        mapOf("id" to "id$i", "title" to "Title ${(i * 7919) % 1000}", "rank" to (i * 31) % 997, "category" to "c${i % 10}", "price" to i * 1.5)
    }

    private val cases: List<Pair<String, Any?>> = listOf(
        // A visibility rule: yes(if: [comparison, exists], unless: [comparison count])
        "visibility rule" to r("yes", mapOf(
            "if" to listOf(
                r("comparison", mapOf("equal" to mapOf("first_operand" to "gold", "second_operand" to "gold"))),
                r("exists", mapOf("value" to "x")),
            ),
            "unless" to listOf(r("comparison", mapOf("less" to mapOf("first_operand" to r("count", mapOf("of" to listOf(1, 2, 3))), "second_operand" to 1)))),
        )),
        // An either chain whose first 4 branches fail (normal control flow)
        "either, 5 branches" to r("either", (0 until 5).map { i -> mapOf("condition" to (i == 4), "value" to i) }),
        // A default taken because the expression fails
        "default fallback" to r("array_subscript", mapOf("index" to 10, "of" to listOf(1, 2, 3)), "none"),
        // regex match
        "matching" to r("comparison", mapOf("matching" to mapOf("first_operand" to "Mr Smith", "second_operand" to "^M"))),
        // A rail: filter, sort, slice top 10, group into rows of 3, over 1000 items
        "rail of 1000" to r("array_group", mapOf(
            "array" to r("array_slice", mapOf("to" to 12, "of" to r("array_sort", mapOf(
                "array" to r("array_filter", mapOf("array" to items, "predicate" to r("comparison", mapOf("greater" to mapOf("first_operand" to r("item", listOf("rank")), "second_operand" to 100))))),
                "predicates" to listOf(mapOf("key_path" to listOf("rank"), "order" to "descending")),
            )))),
            "into" to mapOf("counts" to listOf(3), "overflow" to "patterned"),
        )),
        // Reshape 1000 items with 3 copies each
        "array_map 1000 x 3 copies" to r("array_map", mapOf("over" to items, "copy" to listOf(
            mapOf("value" to r("item", listOf("title")), "to" to listOf("label")),
            mapOf("value" to r("item", listOf("price")), "to" to listOf("cost", "amount")),
            mapOf("value" to r("item", listOf("id")), "to" to listOf("ids", 0)),
        ))),
        // Filter 1000 items on a key most of them lack: a failure per element
        "exists, 1000 missing" to r("array_filter", mapOf("array" to items, "predicate" to r("exists", mapOf("value" to r("item", listOf("missing")))))),
        // Filter 1000 items with a regular expression
        "matching, 1000" to r("array_filter", mapOf("array" to items, "predicate" to r("comparison", mapOf("matching" to mapOf("first_operand" to r("item", listOf("title")), "second_operand" to "^Title [0-9]*7$"))))),
        // Group 1000 items into 1000 groups
        "group by, 1000 groups" to r("array_group", mapOf("array" to items, "by" to mapOf("value" to r("item", listOf("id"))))),
        // Group 1000 items by category
        "group by, 1000" to r("array_group", mapOf("array" to items, "by" to mapOf("value" to r("item", listOf("category"))))),
    )

    @Test
    fun benchmark() {
        if (!benchmarking()) return
        val engine = Compute()
        for ((name, case) in cases) {
            repeat(2_000) { engine.compute(case) } // warm up
            var n = 0
            val start = TimeSource.Monotonic.markNow()
            while (start.elapsedNow().inWholeMilliseconds < 1_000) { engine.compute(case); n++ }
            val us = start.elapsedNow().inWholeNanoseconds / n / 1000.0
            val rounded = (kotlin.math.round(us * 100) / 100).toString()
            println("BENCH ${name.padEnd(28)} ${rounded.padStart(10)} µs/op")
        }
    }
}

/** Whether BENCHMARK=true is set in the environment. */
internal expect fun benchmarking(): Boolean
