package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals

/** What `text` writes with Foundation's formatters where the JVM, without them, writes something else. */
internal class TextNativeTest {

    private fun text(spec: Map<String, Any?>, locale: String) = compute(returns("text", spec + ("locale" to locale)))

    @Test
    fun `a plural price uses the currency's plural name`() {
        assertEquals("1,234.50 British pounds", text(mapOf("price" to mapOf("amount" to 1234.5, "currency" to "GBP", "format" to "plural")), "en-GB"))
    }

    @Test
    fun `a date and time are joined as the locale joins them`() {
        val spec = mapOf("date" to mapOf("date" to "2026-12-12T14:30:00Z", "time_zone" to "UTC", "date_style" to "medium", "time_style" to "short"))
        assertEquals("12 Dec 2026 at 14:30", text(spec, "en-GB"))
    }

    @Test
    fun `a German interval keeps the day's full stop`() {
        val spec = mapOf("interval" to mapOf("from" to "2026-12-12T10:00:00Z", "to" to "2026-12-14T10:00:00Z", "time_zone" to "UTC", "date_style" to "long"))
        assertEquals("12.–14. Dezember 2026", text(spec, "de-DE"))
    }

    @Test
    fun `durations and spelt-out numbers are in the locale's language`() {
        assertEquals("1 Stunde und 5 Minuten", text(mapOf("duration" to mapOf("seconds" to 3900, "style" to "full")), "de-DE"))
        assertEquals("trois", text(mapOf("number" to mapOf("number" to 3, "style" to "spell_out")), "fr-FR"))
    }

    @Test
    fun `positional durations drop leading zeros`() {
        assertEquals("5", text(mapOf("duration" to mapOf("seconds" to 5, "style" to "positional")), "en-GB"))
    }
}
