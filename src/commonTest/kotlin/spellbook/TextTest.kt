package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * `text` in a pinned locale and time zone, where the JVM and Apple's platforms write the same thing. What they write
 * differently is in the platforms' own tests.
 */
class TextTest {

    private fun text(spec: Map<String, Any?>, locale: String? = "en-GB"): Any? =
        compute(returns("text", if (locale == null) spec else spec + ("locale" to locale)))

    private fun price(locale: String = "en-GB", vararg fields: Pair<String, Any?>) = text(mapOf("price" to mapOf(*fields)), locale)
    private fun date(vararg fields: Pair<String, Any?>) = text(mapOf("date" to mapOf("date" to "2026-12-12T14:30:00Z", "time_zone" to "Europe/London", *fields)))
    private fun interval(from: String, to: String, locale: String = "en-GB", vararg fields: Pair<String, Any?>) =
        text(mapOf("interval" to mapOf("from" to from, "to" to to, "time_zone" to "UTC", *fields)), locale)
    private fun duration(seconds: Any?, vararg fields: Pair<String, Any?>) = text(mapOf("duration" to mapOf("seconds" to seconds, *fields)))
    private fun number(number: Any?, locale: String = "en-GB", vararg fields: Pair<String, Any?>) = text(mapOf("number" to mapOf("number" to number, *fields)), locale)

    /** An en dash between thin spaces, which joins the ends of an interval in English. */
    private val dash = " – "

    @Test
    fun `price with its currency's symbol`() {
        assertEquals("£100.50", price("en-GB", "amount" to 100.5, "currency" to "GBP"))
        assertEquals("$1,234.50", price("en-US", "amount" to 1234.5, "currency" to "USD"))
        assertEquals("1.234,50 €", price("de-DE", "amount" to 1234.5, "currency" to "EUR"))
        assertEquals("£100.00", price("en-GB", "amount" to 100, "currency" to "GBP"))
    }

    @Test
    fun `price without the cents of a whole amount`() {
        assertEquals("£100", price("en-GB", "amount" to 100, "currency" to "GBP", "trim_zero_cents" to true))
        assertEquals("£100.50", price("en-GB", "amount" to 100.5, "currency" to "GBP", "trim_zero_cents" to true))
    }

    @Test
    fun `price with its currency's code or name or in brackets`() {
        assertEquals("GBP 1,234.50", price("en-GB", "amount" to 1234.5, "currency" to "gbp", "format" to "iso"))
        assertEquals("(£1,234.50)", price("en-GB", "amount" to -1234.5, "currency" to "GBP", "format" to "accounting"))
        val plural = price("en-GB", "amount" to 1234.5, "currency" to "GBP", "format" to "plural") as String
        assertTrue(plural.startsWith("1,234.50 British "), plural)
    }

    @Test
    fun `price in an unknown currency fails`() {
        assertEquals("–", compute(returns("text", mapOf("price" to mapOf("amount" to 1, "currency" to "XYZ")), default = "–")))
        assertFailsWith<ComputeException> { price("en-GB", "amount" to 1, "currency" to "pounds") }
        assertFailsWith<ComputeException> { price("en-GB", "amount" to "1", "currency" to "GBP") }
        assertFailsWith<ComputeException> { price("en-GB", "amount" to 1, "currency" to "GBP", "format" to "fancy") }
    }

    @Test
    fun `date in a style`() {
        assertEquals("12 Dec 2026", date())
        assertEquals("12/12/2026", date("date_style" to "short"))
        assertEquals("12 December 2026", date("date_style" to "long"))
        assertEquals("Saturday, 12 December 2026", date("date_style" to "full"))
        assertEquals("Dec 12, 2026", text(mapOf("date" to mapOf("date" to "2026-12-12T14:30:00Z", "time_zone" to "UTC")), "en-US"))
    }

    @Test
    fun `time alone when only its style is given`() {
        assertEquals("14:30", date("time_style" to "short"))
    }

    @Test
    fun `date from a pattern in a time zone`() {
        assertEquals("12 Dec 2026 23:30", date("pattern" to "d MMM yyyy HH:mm", "time_zone" to "Asia/Tokyo"))
        // Seconds since 1970 are a date too.
        assertEquals("1 Jan 1970", text(mapOf("date" to mapOf("date" to 0, "pattern" to "d MMM yyyy", "time_zone" to "UTC"))))
    }

    @Test
    fun `date in the device's locale and time zone`() {
        val written = text(mapOf("date" to mapOf("date" to "2026-12-12T14:30:00Z")), locale = null) as String
        assertTrue(written.contains("2026") || written.contains("26"), written)
    }

    @Test
    fun `date that can't be written fails`() {
        assertFailsWith<ComputeException> { date("time_zone" to "Nowhere/Land") }
        assertFailsWith<ComputeException> { date("pattern" to "d MMM", "date_style" to "short") }
        assertFailsWith<ComputeException> { date("date_style" to "none") }
        assertFailsWith<ComputeException> { date("date_style" to "tiny") }
        assertFailsWith<ComputeException> { text(mapOf("date" to mapOf("date" to "yesterday"))) }
    }

    @Test
    fun `date too far from 1970 to write fails on every platform`() {
        assertEquals("–", compute(returns("text", mapOf("date" to mapOf("date" to 1e18, "time_zone" to "UTC")), default = "–")))
        assertEquals("–", compute(returns("text", mapOf("date" to mapOf("date" to -1e15, "time_zone" to "UTC", "pattern" to "yyyy")), default = "–")))
        assertEquals("–", compute(returns("text", mapOf("interval" to mapOf("from" to 0, "to" to 1e18, "time_zone" to "UTC")), default = "–")))
        // The platforms' calendars disagree on years so far away, and on how to write them, but both write them.
        assertTrue((text(mapOf("date" to mapOf("date" to MAX_DATE_SECONDS, "time_zone" to "UTC", "pattern" to "yyyy"))) as String).isNotEmpty())
        assertTrue((text(mapOf("date" to mapOf("date" to -MAX_DATE_SECONDS, "time_zone" to "UTC", "pattern" to "yyyy"))) as String).isNotEmpty())
    }

    @Test
    fun `interval writes what its dates share once`() {
        assertEquals("12${dash}14 Dec 2026", interval("2026-12-12T10:00:00Z", "2026-12-14T10:00:00Z"))
        assertEquals("Dec 12${dash}14, 2026", interval("2026-12-12T10:00:00Z", "2026-12-14T10:00:00Z", "en-US"))
        assertEquals("12 Nov${dash}3 Dec 2026", interval("2026-11-12T10:00:00Z", "2026-12-03T10:00:00Z"))
        assertEquals("Nov 12${dash}Dec 3, 2026", interval("2026-11-12T10:00:00Z", "2026-12-03T10:00:00Z", "en-US"))
        assertEquals("12 Dec 2026${dash}3 Jan 2027", interval("2026-12-12T10:00:00Z", "2027-01-03T10:00:00Z"))
        assertEquals("12/12/2026${dash}14/12/2026", interval("2026-12-12T10:00:00Z", "2026-12-14T10:00:00Z", "en-GB", "date_style" to "short"))
    }

    @Test
    fun `interval within a day`() {
        assertEquals("12 Dec 2026", interval("2026-12-12T10:00:00Z", "2026-12-12T18:00:00Z"))
        assertEquals(
            "12 Dec 2026, 10:00${dash}11:00",
            interval("2026-12-12T10:00:00Z", "2026-12-12T11:00:00Z", "en-GB", "date_style" to "medium", "time_style" to "short"),
        )
    }

    @Test
    fun `duration in each style`() {
        assertEquals("1h 5m", duration(3900))
        assertEquals("1:05:00", duration(3900, "style" to "positional"))
        assertEquals("1 hr, 5 min", duration(3900, "style" to "short"))
        assertEquals("1 hour, 5 minutes", duration(3900, "style" to "full"))
        assertEquals("1 day, 1 hour, 1 minute, 1 second", duration(90_061, "style" to "full"))
        assertEquals("0s", duration(0))
    }

    @Test
    fun `duration in chosen units`() {
        assertEquals("1:05", duration(65, "style" to "positional", "units" to listOf("hours", "minutes", "seconds")))
        assertEquals("25h", duration(90_000, "units" to listOf("hours", "minutes")))
        assertEquals("1h", duration(3659.9, "units" to listOf("minutes", "hours")))
    }

    @Test
    fun `duration that can't be written fails`() {
        assertFailsWith<ComputeException> { duration(-1) }
        assertFailsWith<ComputeException> { duration(60, "units" to listOf("fortnights")) }
        assertFailsWith<ComputeException> { duration(60, "units" to emptyList<Any?>()) }
    }

    @Test
    fun `duration too long to write fails rather than overflowing`() {
        // The platforms differ on the hours of so many days, but both write it.
        assertTrue((duration(MAX_DURATION_SECONDS) as String).startsWith("115"))
        assertFailsWith<ComputeException> { duration(1e15) }
        assertFailsWith<ComputeException> { duration(1e300) }
    }

    @Test
    fun `number in the locale's way`() {
        assertEquals("1,234,567.891", number(1_234_567.891))
        assertEquals("1.234.567,891", number(1_234_567.891, "de-DE"))
        assertEquals("12345", number(12_345, "en-GB", "grouping" to false))
    }

    @Test
    fun `number as a percentage or in scientific notation`() {
        assertEquals("26%", number(0.256, "en-GB", "style" to "percent"))
        assertEquals("25.6%", number(0.256, "en-GB", "style" to "percent", "fraction_digits" to mapOf("minimum" to 1)))
        assertEquals("25.7%", number(0.256789, "en-GB", "style" to "percent", "significant_digits" to mapOf("maximum" to 3)))
        assertEquals("1.2345E4", number(12_345, "en-GB", "style" to "scientific"))
        assertEquals("1.2E5", number(123_456, "en-GB", "style" to "scientific", "significant_digits" to mapOf("maximum" to 2)))
    }

    @Test
    fun `number spelt out or as an ordinal in English`() {
        assertEquals("one thousand two hundred thirty-four", number(1234, "en-GB", "style" to "spell_out"))
        assertEquals("minus one point five", number(-1.5, "en-GB", "style" to "spell_out"))
        assertEquals("1st", number(1, "en-GB", "style" to "ordinal"))
        assertEquals("12th", number(12, "en-GB", "style" to "ordinal"))
        assertEquals("23rd", number(23.0, "en-GB", "style" to "ordinal"))
        assertEquals("1,001st", number(1001, "en-GB", "style" to "ordinal"))
        assertFailsWith<ComputeException> { number(1.5, "en-GB", "style" to "ordinal") }
    }

    @Test
    fun `number to significant or fraction digits`() {
        assertEquals("3.14", number(3.14159, "en-GB", "significant_digits" to mapOf("maximum" to 3)))
        assertEquals("1,200", number(1234.5, "en-GB", "significant_digits" to mapOf("maximum" to 2)))
        assertEquals("1.50", number(1.5, "en-GB", "significant_digits" to mapOf("minimum" to 3)))
        assertEquals("0.00012", number(0.000123456, "en-GB", "significant_digits" to mapOf("maximum" to 2)))
        assertEquals("1.50", number(1.5, "en-GB", "fraction_digits" to mapOf("minimum" to 2)))
        assertFailsWith<ComputeException> { number(1, "en-GB", "significant_digits" to mapOf("maximum" to 2), "fraction_digits" to mapOf("maximum" to 2)) }
        assertFailsWith<ComputeException> { number(1, "en-GB", "fraction_digits" to mapOf("minimum" to 3, "maximum" to 2)) }
        assertFailsWith<ComputeException> { number(1, "en-GB", "significant_digits" to mapOf("maximum" to 0)) }
    }

    @Test
    fun `number rounded`() {
        assertEquals("2", number(2.5, "en-GB", "fraction_digits" to mapOf("maximum" to 0)))
        assertEquals("3", number(2.5, "en-GB", "fraction_digits" to mapOf("maximum" to 0), "rounding" to "half_up"))
        assertEquals("3", number(2.1, "en-GB", "fraction_digits" to mapOf("maximum" to 0), "rounding" to "ceiling"))
        assertEquals("1.25", number(1.23, "en-GB", "increment" to 0.05, "fraction_digits" to mapOf("minimum" to 2, "maximum" to 2)))
        assertEquals("1.25", number(1.27, "en-GB", "increment" to 0.25, "fraction_digits" to mapOf("minimum" to 2)))
        assertFailsWith<ComputeException> { number(1, "en-GB", "increment" to 0) }
    }

    @Test
    fun `increment rounds a percentage as it is shown`() {
        assertEquals("26%", number(0.256, "en-GB", "style" to "percent", "increment" to 0.05))
        assertEquals("25.5%", number(0.2567, "en-GB", "style" to "percent", "increment" to 0.5, "fraction_digits" to mapOf("maximum" to 2)))
        assertEquals("25%", number(0.256, "en-GB", "style" to "percent", "increment" to 5, "fraction_digits" to mapOf("maximum" to 2)))
    }

    @Test
    fun `price rounds the decimal written rather than the double's binary value`() {
        assertEquals("£1.02", price("en-GB", "amount" to 1.015, "currency" to "GBP"))
        assertEquals("£1.02", price("en-GB", "amount" to 1.025, "currency" to "GBP"))
    }

    @Test
    fun `join with a last separator`() {
        assertEquals("a, b and c", text(mapOf("join" to mapOf("array" to listOf("a", "b", "c"), "last_separator" to " and ")), locale = null))
        assertEquals("a and b", text(mapOf("join" to mapOf("array" to listOf("a", "b"), "last_separator" to " and ")), locale = null))
        assertEquals("a/b/c", text(mapOf("join" to mapOf("array" to listOf("a", "b", "c"), "separator" to "/")), locale = null))
        assertEquals("a", text(mapOf("join" to mapOf("array" to listOf("a"), "last_separator" to " and ")), locale = null))
        assertEquals("", text(mapOf("join" to mapOf("array" to emptyList<Any?>())), locale = null))
        assertFailsWith<ComputeException> { text(mapOf("join" to mapOf("array" to listOf("a", 1)))) }
    }

    @Test
    fun `fields may be expressions`() {
        val amount = returns("array_subscript", mapOf("index" to 1, "of" to listOf(5, 100)))
        assertEquals("£100", price("en-GB", "amount" to amount, "currency" to "GBP", "trim_zero_cents" to true))
        val names = returns("list", listOf("Ada", returns("this", mapOf("value" to "Grace"))))
        assertEquals("Ada & Grace", text(mapOf("join" to mapOf("array" to names, "last_separator" to " & "))))
        assertEquals("£1.00", compute(returns("text", mapOf("price" to mapOf("amount" to 1, "currency" to "GBP"), "locale" to returns("this", mapOf("value" to "en-GB"))))))
    }

    @Test
    fun `spec that isn't one kind of text fails`() {
        assertFailsWith<ComputeException> { text(emptyMap()) }
        assertFailsWith<ComputeException> { text(mapOf("number" to mapOf("number" to 1), "join" to mapOf("array" to listOf("a")))) }
        val error = assertFailsWith<ComputeException> { number(1, "not a locale") }
        assertEquals(listOf("text", "locale"), error.path)
    }

    @Test
    fun `failure says which field it came from`() {
        val error = assertFailsWith<ComputeException> { price("en-GB", "amount" to 1, "currency" to "pounds") }
        assertEquals(listOf("text", "price", "currency"), error.path)
    }
}
