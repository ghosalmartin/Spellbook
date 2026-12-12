package spellbook

import kotlinx.datetime.Clock
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class SecondsTest {

    @Test
    fun `returns seconds`() {
        val date1 = Clock.System.now()
        val date2 = date1 + 3140.milliseconds

        // {tag.date1} and {tag.date2} replaced by the dates set there.
        val dst = returns("seconds", mapOf("from" to date1, "to" to date2))

        val interval = compute(dst) as Double
        assertTrue(abs(interval - 3.14) <= 0.01, "Expected 3.14 ± 0.01 but was $interval")
    }
}
