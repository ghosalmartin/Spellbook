package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * A placeholder with no value fails whatever computes it. [unresolved] stands in for one, as an `error`
 * expression.
 */
class ErrorTest {

    private fun unresolved(placeholder: String) =
        mapOf("{returns}" to mapOf("error" to mapOf("message" to "No value for $placeholder")))

    @Test
    fun `0`() {
        fun dst(message: Any?) = returns("error", mapOf("message" to message))

        // {tag.src} is not set yet, so it is unresolved.
        assertFailsWith<ComputeException> { compute(dst(unresolved("tag.src"))) }

        // {tag.src} replaced by the value then set there.
        val error = assertFailsWith<ComputeException> { compute(dst("What's that?")) }
        assertEquals("What's that?", error.reason)
    }

    @Test
    fun `1`() {
        // There is no title for Dorothy, so {app.user.profile.name.title} is unresolved.
        val dst = returns(
            "this",
            mapOf(
                "value" to "doesn't have mr",
                "condition" to returns(
                    "yes",
                    mapOf(
                        "if" to listOf(
                            returns(
                                "yes",
                                mapOf(
                                    "if" to listOf(
                                        returns(
                                            "comparison",
                                            mapOf("equal" to mapOf("second_operand" to "", "not" to false, "first_operand" to unresolved("app.user.profile.name.title"))),
                                        ),
                                    ),
                                ),
                                default = true,
                            ),
                        ),
                    ),
                ),
            ),
            default = "has mr",
        )
        assertJson("doesn't have mr", compute(dst))
    }

    @Test
    fun `2`() {
        // {tag.src} is never set, so it is unresolved.
        val dst = returns(
            "yes",
            mapOf(
                "if" to listOf(
                    returns("comparison", mapOf("equal" to mapOf("first_operand" to unresolved("tag.src"), "second_operand" to "x")), default = true),
                ),
            ),
        )
        assertJson(true, compute(dst))
    }

    @Test
    fun `3`() {
        // {app.found.nothing.here} is not in the store, so it is unresolved.
        val dst = returns(
            "yes",
            mapOf(
                "if" to listOf(
                    returns("comparison", mapOf("equal" to mapOf("first_operand" to unresolved("app.found.nothing.here"), "second_operand" to "x")), default = true),
                ),
            ),
        )
        assertJson(true, compute(dst))
    }

    @Test
    fun `4`() {
        // {app.found.nothing.here} is not in the store, so it is unresolved.
        val dst = returns(
            "comparison",
            mapOf("equal" to mapOf("second_operand" to "", "first_operand" to unresolved("app.found.nothing.here"))),
            default = true,
        )
        assertJson(true, compute(dst))
    }

    @Test
    fun `5`() {
        // {app.found.nothing.there} is not in the store, so it is unresolved.
        val dst = returns("this", mapOf("value" to unresolved("app.found.nothing.there")), default = 5)
        assertJson(5, compute(dst))
    }
}
