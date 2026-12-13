package spellbook

import kotlin.test.Test
import kotlin.time.TimeSource

class RowBenchmark {
    private fun r(k: String, spec: Any?) = mapOf(Compute.RETURNS to mapOf(k to spec))
    private val items = (0 until 1000).map { i -> mapOf("id" to "id$i", "title" to "Title $i", "price" to i * 1.5) }
    private fun time(name: String, work: () -> Unit) {
        repeat(5000) { work() }
        val s = (0 until 5).map { var n = 0; val start = TimeSource.Monotonic.markNow(); while (start.elapsedNow().inWholeMilliseconds < 400) { work(); n++ }; start.elapsedNow().inWholeNanoseconds / n / 1000.0 }.sorted()
        println("ROW $name: ${s[2]} µs")
    }
    private fun copies(n: Int, constant: Boolean) = r("array_map", mapOf("over" to items, "copy" to (0 until n).map { mapOf("value" to (if (constant) "x" else r("item", listOf("title"))), "to" to listOf("k$it")) }))
    @Test
    fun rows() {
        val engine = Compute()
        time("plain Kotlin, 3 top-level keys") { items.map { val m = LinkedHashMap<String, Any?>(8); m["k0"] = it["title"]; m["k1"] = it["title"]; m["k2"] = it["title"]; m } }
        for (n in listOf(0, 1, 3, 6)) time("$n constant copies") { engine.compute(copies(n, true)) }
        for (n in listOf(1, 3, 6)) time("$n item copies") { engine.compute(copies(n, false)) }
    }
}
