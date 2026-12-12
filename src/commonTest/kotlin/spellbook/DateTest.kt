package spellbook

import kotlinx.datetime.Instant
import kotlin.test.Test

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
}
