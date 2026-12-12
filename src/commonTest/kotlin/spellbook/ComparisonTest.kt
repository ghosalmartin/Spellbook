package spellbook

import kotlin.test.Test

class ComparisonTest {

    @Test
    fun `equal`() {
        // {app.user.profile.name.first} replaced by its mocked value.
        val comparison = returns("comparison", mapOf("equal" to mapOf("second_operand" to "Dorothy", "first_operand" to "Dorothy")))
        assertJson(true, compute(comparison))
    }

    @Test
    fun `equal and matching`() {
        // {app.user.profile.name.first} and {app.user.profile.name.title} replaced by their mocked values.
        val comparison = returns(
            "yes",
            mapOf(
                "if" to listOf(
                    returns("comparison", mapOf("equal" to mapOf("second_operand" to "Dorothy", "first_operand" to "Dorothy"))),
                    returns("comparison", mapOf("matching" to mapOf("first_operand" to "Ms", "second_operand" to "^M"))),
                ),
            ),
        )
        assertJson(true, compute(comparison))
    }

    @Test
    fun `all including comparing counts`() {
        // {app.user.profile.name.first} and {app.user.profile.name.title} replaced by their mocked values, and the
        // `each` over app.user.devices by the ids it would produce.
        fun comparison(deviceIds: List<String>) = returns(
            "yes",
            mapOf(
                "if" to listOf(
                    returns("comparison", mapOf("equal" to mapOf("first_operand" to "Dorothy", "second_operand" to "Dorothy"))),
                    returns("comparison", mapOf("matching" to mapOf("second_operand" to "^M", "first_operand" to "Ms"))),
                ),
                "unless" to listOf(
                    returns("comparison", mapOf("less" to mapOf("second_operand" to 1, "first_operand" to returns("count", mapOf("of" to deviceIds))))),
                    returns("comparison", mapOf("greater" to mapOf("second_operand" to 5, "first_operand" to returns("count", mapOf("of" to deviceIds))))),
                ),
            ),
        )

        assertJson(true, compute(comparison(listOf("Pack 1", "Pack 2"))))

        // After the store changes to six packs.
        assertJson(false, compute(comparison(listOf("Pack 1", "Pack 2", "Pack 3", "Pack 4", "Pack 5", "Pack 6"))))
    }

    @Test
    fun `binding to value in indices`() {
        // {app.user.device.id} replaced by its value in the indices.
        val comparison = returns(
            "comparison",
            mapOf("equal" to mapOf("first_operand" to "add_sim", "not" to false, "second_operand" to "add_sim")),
        )
        assertJson(true, compute(comparison))
    }

    @Test
    fun `starting and ending ignoring case`() {
        fun compare(operation: String, first: Any?, second: Any?, not: Boolean = false) =
            compute(returns("comparison", mapOf(operation to mapOf("first_operand" to first, "second_operand" to second, "not" to not))))
        assertJson(true, compare("starting", "Hello world", "hello"))
        assertJson(false, compare("starting", "Hello world", "world"))
        assertJson(true, compare("ending", "Hello world", "WORLD"))
        assertJson(true, compare("ending", "Hello world", "Hello", not = true))
        kotlin.test.assertFailsWith<ComputeException> { compare("starting", 12, "1") }
    }
}
