package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals

/** What `text` writes on the JVM where the JDK has no formatter of its own, so it differs from Apple's platforms. */
internal class TextJvmTest {

    private fun text(spec: Map<String, Any?>, locale: String) = compute(returns("text", spec + ("locale" to locale)))

    @Test
    fun `a plural price uses the currency's display name`() {
        assertEquals("1,234.50 British Pound", text(mapOf("price" to mapOf("amount" to 1234.5, "currency" to "GBP", "format" to "plural")), "en-GB"))
    }

    @Test
    fun `a date and time are joined with a comma`() {
        val spec = mapOf("date" to mapOf("date" to "2026-12-12T14:30:00Z", "time_zone" to "UTC", "date_style" to "medium", "time_style" to "short"))
        assertEquals("12 Dec 2026, 14:30", text(spec, "en-GB"))
    }

    @Test
    fun `a German interval keeps the day's full stop`() {
        val spec = mapOf("interval" to mapOf("from" to "2026-12-12T10:00:00Z", "to" to "2026-12-14T10:00:00Z", "time_zone" to "UTC", "date_style" to "long"))
        assertEquals("12.–14. Dezember 2026", text(spec, "de-DE"))
    }

    @Test
    fun `durations and spelt-out numbers and ordinals are in English whatever the locale`() {
        assertEquals("1 hour, 5 minutes", text(mapOf("duration" to mapOf("seconds" to 3900, "style" to "full")), "de-DE"))
        assertEquals("three", text(mapOf("number" to mapOf("number" to 3, "style" to "spell_out")), "fr-FR"))
        assertEquals("one hundred one", text(mapOf("number" to mapOf("number" to 101, "style" to "spell_out")), "en-GB"))
        assertEquals("two thousand twenty-six", text(mapOf("number" to mapOf("number" to 2026, "style" to "spell_out")), "en-GB"))
        assertEquals("one million", text(mapOf("number" to mapOf("number" to 1_000_000, "style" to "spell_out")), "en-GB"))
        assertEquals("111th", text(mapOf("number" to mapOf("number" to 111, "style" to "ordinal")), "en-GB"))
        assertEquals("102nd", text(mapOf("number" to mapOf("number" to 102, "style" to "ordinal")), "en-GB"))
    }

    @Test
    fun `positional durations drop leading zeros`() {
        assertEquals("5", text(mapOf("duration" to mapOf("seconds" to 5, "style" to "positional")), "en-GB"))
    }
}
