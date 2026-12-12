package spellbook

import kotlin.test.Test

class NumberTest {

    @Test
    fun `abs`() {
        assertJson(50, compute(returns("number", mapOf("from" to mapOf("abs" to -50)))))
    }

    @Test
    fun `ceil`() {
        assertJson(51, compute(returns("number", mapOf("from" to mapOf("ceil" to 50.6)))))
    }

    @Test
    fun `floor`() {
        assertJson(50, compute(returns("number", mapOf("from" to mapOf("floor" to 50.6)))))
    }
}
