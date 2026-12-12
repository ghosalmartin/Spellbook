package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals

/** The Compute examples in README.md, kept compiling and true. */
internal class ReadmeTest {

    @Test
    fun compute() {
        val compute = Compute()

        assertEquals(true, compute.compute(mapOf("{returns}" to mapOf("yes" to mapOf("if" to listOf(true), "unless" to listOf(false))))))

        assertEquals(0, compute.compute(mapOf(
            "{returns}" to mapOf("array_subscript" to mapOf("index" to 5, "of" to listOf(1, 2, 3))),
            "default" to 0,
        )))
    }

    @Test
    fun keywords() {
        val greet = Keyword { spec -> "Hello, ${string(spec, "name")}" }
        val compute = Compute(Compute.standard + ("greet" to greet))

        assertEquals("Hello, Ada", compute.compute(mapOf("{returns}" to mapOf("greet" to mapOf("name" to "Ada")))))
    }

    @Test
    fun text() {
        fun text(spec: Map<String, Any?>) = Compute().compute(returns("text", spec + ("locale" to "en-GB")))
        val date = "2026-12-12T14:30:00Z"

        assertEquals("£100", text(mapOf("price" to mapOf("amount" to 100, "currency" to "GBP", "trim_zero_cents" to true))))
        assertEquals("£100.50", text(mapOf("price" to mapOf("amount" to 100.5, "currency" to "GBP"))))
        assertEquals("GBP\u00a01,234.50", text(mapOf("price" to mapOf("amount" to 1234.5, "currency" to "GBP", "format" to "iso"))))
        assertEquals("(£5.00)", text(mapOf("price" to mapOf("amount" to -5, "currency" to "GBP", "format" to "accounting"))))
        assertEquals("12 December 2026", text(mapOf("date" to mapOf("date" to date, "date_style" to "long", "time_zone" to "Europe/London"))))
        assertEquals("12 Dec 2026 23:30", text(mapOf("date" to mapOf("date" to date, "pattern" to "d MMM yyyy HH:mm", "time_zone" to "Asia/Tokyo"))))
        assertEquals("12\u2009–\u200914 Dec 2026", text(mapOf("interval" to mapOf("from" to "2026-12-12T10:00:00Z", "to" to "2026-12-14T10:00:00Z", "time_zone" to "Europe/London"))))
        assertEquals("1h 5m", text(mapOf("duration" to mapOf("seconds" to 3900))))
        assertEquals("1:05:00", text(mapOf("duration" to mapOf("seconds" to 3900, "style" to "positional"))))
        assertEquals("25.6%", text(mapOf("number" to mapOf("number" to 0.256, "style" to "percent", "fraction_digits" to mapOf("minimum" to 1)))))
        assertEquals("3.14", text(mapOf("number" to mapOf("number" to 3.14159, "significant_digits" to mapOf("maximum" to 3)))))
        assertEquals("23rd", text(mapOf("number" to mapOf("number" to 23, "style" to "ordinal"))))
        assertEquals("Ada, Grace and Hedy", text(mapOf("join" to mapOf("array" to listOf("Ada", "Grace", "Hedy"), "last_separator" to " and "))))
    }
}
