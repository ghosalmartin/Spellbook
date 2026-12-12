package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class DateTest {

    /** A date far in the future. */
    private val distantFuture = Instant.parse("4001-01-01T00:00:00Z")

    @Test
    fun `returns date since epoch`() {
        val data = returns("date", mapOf("since" to mapOf("epoch" to distantFuture.epochSeconds.toDouble())))
        assertJson(distantFuture, compute(data))
    }

    @Test
    fun `returns date from iso`() {
        // What Compute.Date.iso (ISO8601DateFormatter with fractional seconds) formats Date.distantFuture as.
        val data = returns("date", mapOf("from" to mapOf("iso" to "4001-01-01T00:00:00.000Z")))
        assertJson(distantFuture, compute(data))
    }

    private val noon = Instant.parse("2026-12-12T12:00:00Z")

    @Test
    fun `a date plus and minus a length of time`() {
        assertEquals(Instant.parse("2026-12-14T13:30:15Z"), compute(returns("date", mapOf("date" to "2026-12-12T12:00:00Z", "plus" to mapOf("days" to 2, "hours" to 1, "minutes" to 30, "seconds" to 15)))))
        assertEquals(Instant.parse("2026-12-12T11:30:00Z"), compute(returns("date", mapOf("date" to noon, "minus" to mapOf("hours" to 0.5)))))
        assertEquals(Instant.parse("2026-12-11T12:00:00Z"), compute(returns("date", mapOf("date" to noon, "plus" to mapOf("days" to -1)))))
        assertEquals(Instant.parse("2026-12-12T13:00:00Z"), compute(returns("date", mapOf("date" to noon, "plus" to mapOf("hours" to 2), "minus" to mapOf("minutes" to 60)))))
        assertEquals(noon, compute(returns("date", mapOf("date" to noon))))
    }

    @Test
    fun `any kind of date shifts`() {
        assertEquals(Instant.parse("1970-01-02T00:00:00Z"), compute(returns("date", mapOf("since" to mapOf("epoch" to 0), "plus" to mapOf("days" to 1)))))
        assertEquals(Instant.parse("2024-01-01T00:01:00Z"), compute(returns("date", mapOf("from" to mapOf("iso" to "2024-01-01T00:00:00Z"), "plus" to mapOf("minutes" to 1)))))
        // Seconds since 1970 are a date too.
        assertEquals(Instant.parse("1970-01-01T00:01:40Z"), compute(returns("date", mapOf("date" to 60, "plus" to mapOf("seconds" to 40)))))
    }

    @Test
    fun `a shifted date compares and measures`() {
        val tomorrow = returns("date", mapOf("date" to noon, "plus" to mapOf("days" to 1)))
        assertEquals(86_400.0, compute(returns("seconds", mapOf("from" to noon, "to" to tomorrow))))
    }

    @Test
    fun `wrong shifts fail`() {
        assertFailsWith<ComputeException> { compute(returns("date", mapOf("date" to noon, "plus" to mapOf("weeks" to 1)))) }
        assertFailsWith<ComputeException> { compute(returns("date", mapOf("date" to noon, "plus" to mapOf("days" to "1")))) }
        assertFailsWith<ComputeException> { compute(returns("date", mapOf("date" to "yesterday"))) }
        assertFailsWith<ComputeException> { compute(returns("date", mapOf("date" to noon, "now" to emptyMap<String, Any?>()))) }
        assertFailsWith<ComputeException> { compute(returns("date", mapOf("date" to noon, "plus" to mapOf("days" to 1e300)))) }
        assertEquals("never", compute(returns("date", mapOf("date" to null), default = "never")))
    }

    @Test
    fun `now is the time when it is computed`() {
        val before = Clock.System.now()
        val now = compute(returns("date", mapOf("now" to emptyMap<String, Any?>())))
        val after = Clock.System.now()
        assertIs<Instant>(now)
        assertTrue(now in before..after)
        val inAnHour = compute(returns("date", mapOf("now" to emptyMap<String, Any?>(), "plus" to mapOf("hours" to 1)))) as Instant
        assertTrue(inAnHour - Clock.System.now() <= 3600.seconds && inAnHour - before >= 3600.seconds)
        assertFailsWith<ComputeException> { compute(returns("date", mapOf("now" to mapOf("zone" to "UTC")))) }
    }
}
