package spellbook

import kotlin.test.Test

/**
 * A placeholder with no value fails whatever computes it. [unresolved] stands in for one, as an `error`
 * expression.
 */
class ExistsTest {

    private fun unresolved(placeholder: String) =
        mapOf("{returns}" to mapOf("error" to mapOf("message" to "No value for $placeholder")))

    @Test
    fun `interpolated value`() {
        fun dst(value: Any?) = returns("exists", mapOf("value" to value))

        // {tag.src} is not set yet, so it is unresolved.
        assertJson(false, compute(dst(unresolved("tag.src"))))

        // {tag.src} replaced by the value then set there.
        assertJson(true, compute(dst("let it be")))
    }

    @Test
    fun `computed value`() {
        fun dst(condition: Any?) = returns(
            "exists",
            mapOf("value" to returns("this", mapOf("condition" to condition, "value" to "let it be"))),
        )

        // {tag.src} is not set yet, so it is unresolved.
        assertJson(false, compute(dst(unresolved("tag.src"))))

        // {tag.src} replaced by the value then set there, true.
        assertJson(true, compute(dst(true)))
    }
}
