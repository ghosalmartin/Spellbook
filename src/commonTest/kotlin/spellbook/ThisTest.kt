package spellbook

import kotlin.test.Test
import kotlin.test.assertFailsWith

// Not covered yet: string value with interpolated and decimal formatted number (needs number formatting)
// Not covered yet: string value with interpolated and percent formatted number (needs number formatting)
// Not covered yet: interpolated computed number with percent format (needs number formatting)
// Not covered yet: string value with decimal formatted number (needs text)
// Not covered yet: string value with computed percent formatted number (needs text)
// Not covered yet: this string with default async compute statement (needs from)

/**
 * A placeholder with no value fails whatever computes it. [unresolved] stands in for one, as an `error`
 * expression.
 */
class ThisTest {

    private fun unresolved(placeholder: String) =
        mapOf("{returns}" to mapOf("error" to mapOf("message" to "No value for $placeholder")))

    @Test
    fun `default`() {
        // {app.user.is.activated} is not in the store, so it is unresolved.
        val dst = returns(
            "this",
            mapOf(
                "value" to "The Tin Man",
                "condition" to returns("yes", mapOf("if" to listOf(unresolved("app.user.is.activated")))),
            ),
            default = "Dorothy",
        )
        assertJson("Dorothy", compute(dst))
    }

    @Test
    fun `yes with interpolation`() {
        // {tag.src} replaced by the value set there, true.
        val dst = returns(
            "this",
            mapOf(
                "value" to "The Tin Man",
                "condition" to returns("yes", mapOf("if" to listOf(true))),
            ),
        )
        assertJson("The Tin Man", compute(dst))
    }

    @Test
    fun `computed value`() {
        val dst = returns("this", mapOf("value" to returns("count", mapOf("of" to "12345"))))
        assertJson(5, compute(dst))
    }

    @Test
    fun `computed condition`() {
        fun dst(condition: Any?) = returns("this", mapOf("value" to 5, "condition" to condition))

        // {tag.src} is not set yet, so it is unresolved and this fails.
        assertFailsWith<ComputeException> { compute(dst(unresolved("tag.src"))) }

        // {tag.src} replaced by the expression then set there.
        assertJson(5, compute(dst(returns("yes", emptyMap<String, Any?>()))))
    }

    @Test
    fun `string value with interpolated number`() {
        // {app.db.type.number} replaced by the value set there, 0.5.
        val dst = returns("this", mapOf("value" to "0.5 is less than 1.0"))
        assertJson("0.5 is less than 1.0", compute(dst))
    }

    @Test
    fun `this string with default sync compute statement`() {
        val data = mapOf(
            "{returns}" to emptyMap<String, Any?>(),
            "default" to returns("this", mapOf("value" to "Dorothy")),
        )
        assertJson("Dorothy", compute(data))
    }
}
