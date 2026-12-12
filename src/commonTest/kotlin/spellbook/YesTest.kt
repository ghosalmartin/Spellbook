package spellbook

import kotlin.test.Test

/**
 * A placeholder with no value fails whatever computes it. [unresolved] stands in for one, as an `error`
 * expression.
 */
class YesTest {

    private fun unresolved(placeholder: String) =
        mapOf("{returns}" to mapOf("error" to mapOf("message" to "No value for $placeholder")))

    @Test
    fun `returns yes`() {
        val dst = returns("yes", mapOf("if" to listOf(true, true), "unless" to listOf(false, false)))
        assertJson(true, compute(dst))
    }

    @Test
    fun `returns yes 2`() {
        val dst = returns(
            "yes",
            mapOf(
                "if" to listOf(true, true),
                "unless" to returns("this", mapOf("value" to listOf(false, false))),
            ),
        )
        assertJson(true, compute(dst))
    }

    @Test
    fun `returns yes 3`() {
        val dst = returns(
            "yes",
            mapOf(
                "if" to listOf(true, true),
                "unless" to listOf(returns("yes", mapOf("unless" to listOf(true))), false),
            ),
        )
        assertJson(true, compute(dst))
    }

    @Test
    fun `returns yes 4`() {
        val dst = returns(
            "yes",
            mapOf(
                "if" to listOf(true, true),
                "unless" to returns(
                    "this",
                    mapOf("value" to listOf(returns("yes", mapOf("unless" to listOf(true))), false)),
                ),
            ),
        )
        assertJson(true, compute(dst))
    }

    @Test
    fun `returns yes if only`() {
        assertJson(true, compute(returns("yes", mapOf("if" to listOf(true, true)))))
    }

    @Test
    fun `returns yes unless only`() {
        assertJson(true, compute(returns("yes", mapOf("unless" to listOf(false, false)))))
    }

    @Test
    fun `returns yes with interpolations`() {
        // {app.user.has.devices}, {app.user.is.activated} and {app.user.is.authorized} replaced by their mocked values.
        val yes = returns("yes", mapOf("unless" to listOf(false), "if" to listOf(true, true)), default = false)
        assertJson(true, compute(yes))
    }

    @Test
    fun `returns yes with not comparisons`() {
        fun yes(deviceIds: List<String>) = returns(
            "yes",
            mapOf(
                "if" to listOf(
                    // {app.user.profile.name.first} replaced by its mocked value.
                    returns("comparison", mapOf("equal" to mapOf("first_operand" to "Dorothy", "not" to true, "second_operand" to "Witch"))),
                    // {app.user.profile.name.last} replaced by its mocked value.
                    returns("comparison", mapOf("matching" to mapOf("first_operand" to "Gale", "not" to false, "second_operand" to "^G"))),
                    // The `each` over app.user.devices replaced by the ids it would produce.
                    returns("comparison", mapOf("less" to mapOf("first_operand" to returns("count", mapOf("of" to deviceIds)), "not" to true, "second_operand" to 1))),
                    returns("comparison", mapOf("greater" to mapOf("first_operand" to returns("count", mapOf("of" to deviceIds)), "second_operand" to 5, "not" to true))),
                ),
            ),
        )

        assertJson(true, compute(yes(listOf("Pack 1", "Pack 2", "Pack 3", "Pack 4"))))

        // After the store changes to six packs.
        assertJson(false, compute(yes(listOf("Pack 1", "Pack 2", "Pack 3", "Pack 4", "Pack 5", "Pack 6"))))
    }

    @Test
    fun `returns yes default`() {
        // None of the interpolated tags is mocked, so each placeholder is unresolved.
        val yes = returns(
            "yes",
            mapOf(
                "unless" to listOf(unresolved("app.user.has.devices")),
                "if" to listOf(unresolved("app.user.is.activated"), unresolved("app.user.is.authorized")),
            ),
            default = true,
        )
        assertJson(true, compute(yes))
    }
}
