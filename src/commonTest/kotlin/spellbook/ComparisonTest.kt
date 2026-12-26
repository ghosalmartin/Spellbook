package spellbook

import kotlin.test.Test
import kotlin.test.assertTrue

class ComparisonTest {

    @Test
    fun `equal`() {
        // {app.user.profile.name.first} replaced by its mocked value.
        val comparison = returns("comparison", mapOf("equal" to mapOf("second_operand" to "Dorothy", "first_operand" to "Dorothy")))
        assertJson(true, compute(comparison))
    }

    @Test
    fun `matching a regular expression or string past the most fails so the default applies`() {
        fun matching(first: String, second: String) =
            compute(returns("comparison", mapOf("matching" to mapOf("first_operand" to first, "second_operand" to second)), default = "–"))
        assertJson(true, matching("a".repeat(MAX_REGEX_INPUT), "a$"))
        assertJson("–", matching("a".repeat(MAX_REGEX_INPUT + 1), "a$"))
        assertJson("–", matching("a", "a".repeat(MAX_REGEX_LENGTH + 1)))
    }

    @Test
    fun `a regular expression that recurses for every character of the longest string gives an answer or its default`() {
        // Native platforms can't catch an overflowing stack, so this checks that the limit is low enough there.
        val answer = compute(returns("comparison", mapOf("matching" to mapOf("first_operand" to "ab".repeat(MAX_REGEX_INPUT / 2), "second_operand" to "^(a|b)*$")), default = "–"))
        assertTrue(answer == true || answer == "–", "$answer")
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

    @Test
    fun `a regular expression is compiled once for every evaluation that uses it`() {
        val compiled = ArrayList<Regex>()
        val counting = Compute(Compute.standard + ("pattern" to Keyword { spec -> regex(string(spec)).also { compiled += it }.pattern }))
        repeat(3) { counting.compute(returns("pattern", "^a+b$")) }
        kotlin.test.assertSame(compiled[0], compiled[1])
        kotlin.test.assertSame(compiled[0], compiled[2])
        // A pattern that doesn't compile fails each time, and is never kept.
        repeat(2) { kotlin.test.assertFailsWith<ComputeException> { counting.compute(returns("pattern", "(")) } }
    }

    @Test
    fun `one regular expression too many replaces the oldest and keeps the rest`() {
        val compiled = HashMap<String, Regex>()
        var kept = true
        val counting = Compute(Compute.standard + ("pattern" to Keyword { spec ->
            val pattern = string(spec)
            regex(pattern).also { kept = compiled.put(pattern, it) === it }.pattern
        }))
        repeat(MAX_REGEXES + 1) { counting.compute(returns("pattern", "^a{$it}$")) }
        // All but the first are as they were compiled; the first, the oldest, was dropped and is compiled again.
        for (n in MAX_REGEXES downTo 2) {
            counting.compute(returns("pattern", "^a{$n}$"))
            assertTrue(kept, "Pattern $n was compiled again")
        }
        counting.compute(returns("pattern", "^a{0}$"))
        assertTrue(!kept)
    }
}
