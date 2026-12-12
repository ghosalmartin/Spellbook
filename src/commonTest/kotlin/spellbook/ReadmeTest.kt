package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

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

    @Test
    fun maths() {
        fun math(spec: Map<String, Any?>) = Compute().compute(returns("math", spec))

        assertEquals(5.75, Compute().compute(mapOf(
            "{returns}" to mapOf("math" to mapOf("sum" to mapOf("array" to listOf(mapOf("price" to 3.5), mapOf("price" to 2.25)), "key_path" to listOf("price")))),
            "default" to 0,
        )))
        assertEquals(6, math(mapOf("add" to listOf(1, 2, 3))))
        assertEquals(7, math(mapOf("subtract" to listOf(10, 3))))
        assertEquals(24, math(mapOf("multiply" to listOf(2, 3, 4))))
        assertEquals(2, math(mapOf("divide" to listOf(6, 3))))
        assertEquals(3.5, math(mapOf("divide" to listOf(7, 2))))
        assertEquals(2, math(mapOf("modulo" to listOf(-1, 3))))
        assertEquals(1024, math(mapOf("power" to listOf(2, 10))))
        assertEquals(-5, math(mapOf("negate" to 5)))
        assertEquals(3.14, math(mapOf("round" to mapOf("value" to 3.14159, "places" to 2))))
        assertEquals(2, math(mapOf("round" to mapOf("value" to 2.5, "rounding" to "half_even"))))
        assertEquals(1200, math(mapOf("round" to mapOf("value" to 1234, "places" to -2))))
        assertEquals(10, math(mapOf("clamp" to mapOf("value" to 15, "min" to 0, "max" to 10))))
        assertEquals(2.5, math(mapOf("interpolate" to mapOf("from" to 0, "to" to 10, "amount" to 0.25))))
        assertEquals(5.75, math(mapOf("sum" to mapOf("array" to listOf(mapOf("price" to 3.5), mapOf("price" to 2.25)), "key_path" to listOf("price")))))
        assertEquals(2.5, math(mapOf("average" to listOf(1, 2, 3, 4))))
        assertEquals(3.5, math(mapOf("max" to listOf(3, 3.5, 2))))
        assertTrue(math(mapOf("random" to mapOf("min" to 1, "max" to 6))) as Int in 1..6)
        assertEquals(1.01, math(mapOf("round" to mapOf("value" to 1.005, "places" to 2))))
    }

    @Test
    fun strings() {
        fun string(spec: Map<String, Any?>) = Compute().compute(returns("string", spec))

        assertEquals("Hello Ada, you have 3 items", string(mapOf("template" to "Hello {name}, you have {count} items", "values" to mapOf("name" to "Ada", "count" to 3))))
        assertEquals("Total: 12.5 for 3 items", string(mapOf("concat" to listOf("Total: ", 12.5, " for ", 3, " items"))))
        assertEquals("Hello Ada", string(mapOf("template" to "Hello {user.name}", "values" to mapOf("user" to mapOf("name" to "Ada")))))
        assertEquals("HELLO", string(mapOf("uppercase" to "hello")))
        assertEquals("hello", string(mapOf("lowercase" to "HELLO")))
        assertEquals("Hello world", string(mapOf("capitalise" to "hello world")))
        assertEquals("Hello World", string(mapOf("titlecase" to "hello world")))
        assertEquals("hello", string(mapOf("trim" to "  hello  ")))
        assertEquals("ell", string(mapOf("slice" to mapOf("of" to "hello", "from" to 1, "to" to 4))))
        assertEquals(listOf("a", "b", "c"), string(mapOf("split" to mapOf("of" to "a,b,c", "separator" to ","))))
        assertEquals("a-b-c", string(mapOf("replace" to mapOf("of" to "a.b.c", "pattern" to ".", "with" to "-"))))
        assertEquals("2026/12/12", string(mapOf("replace" to mapOf("of" to "12-12-2026", "pattern" to "(\\d+)-(\\d+)-(\\d+)", "with" to "$3/$2/$1", "regex" to true))))
        assertEquals("007", string(mapOf("pad_start" to mapOf("of" to "7", "length" to 3, "with" to "0"))))
        assertEquals("ab..", string(mapOf("pad_end" to mapOf("of" to "ab", "length" to 4, "with" to "."))))
        assertEquals("caf%C3%A9%20%26%20cake", string(mapOf("url_encode" to "café & cake")))
        assertEquals("café", string(mapOf("url_decode" to "caf%C3%A9")))
        assertEquals(42, string(mapOf("to_number" to "42")))
        assertEquals("3.10", string(mapOf("from_number" to mapOf("number" to 3.1, "places" to 2))))
        assertEquals(36, (string(mapOf("uuid" to emptyMap<String, Any?>())) as String).length)
    }

    @Test
    fun dates() {
        val compute = Compute()
        val inAWeek = compute.compute(returns("date", mapOf("now" to emptyMap<String, Any?>(), "plus" to mapOf("days" to 7)))) as Instant
        assertTrue(inAWeek > Clock.System.now())
        assertEquals(Instant.parse("2026-12-12T13:00:00Z"), compute.compute(returns("date", mapOf("date" to "2026-12-12T14:30:00Z", "minus" to mapOf("hours" to 1, "minutes" to 30)))))
    }
}
