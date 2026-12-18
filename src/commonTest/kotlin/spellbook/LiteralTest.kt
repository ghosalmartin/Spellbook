package spellbook

import kotlin.test.Test

/** `literal` keeps an expression as data, to compute later, elsewhere. */
class LiteralTest {

    private val dragged = returns("item", emptyList<Any>())

    @Test
    fun `an expression inside is kept and not computed`() {
        assertJson(dragged, compute(returns("literal", dragged), 2.5))
        assertJson(mapOf("a" to listOf(1, dragged)), compute(returns("literal", mapOf("a" to listOf(1, dragged)))))
    }

    @Test
    fun `what would fail inside does not fail`() {
        val failing = returns("error", mapOf("message" to "Not yet"))
        assertJson(failing, compute(returns("literal", failing)))
    }

    @Test
    fun `part of a value is computed now and the rest later`() {
        // A seek step drawn for one player: its id is known when drawn, where to seek only when dragged.
        val step = returns("object", mapOf(
            "media" to "seek",
            "id" to returns("item", listOf("playerId")),
            "to" to returns("literal", dragged),
        ))
        val drawn = compute(step, mapOf("playerId" to "explore-1"))
        assertJson(mapOf("media" to "seek", "id" to "explore-1", "to" to dragged), drawn)
        assertJson(2.5, compute((drawn as Map<*, *>)["to"], 2.5))
    }

    @Test
    fun `a rule kept as a value is applied later`() {
        val rule = returns("math", mapOf("multiply" to listOf(returns("item", listOf("total")), 0.9)))
        val kept = compute(returns("literal", rule))
        assertJson(rule, kept)
        assertJson(90.0, compute(kept, mapOf("total" to 100)))
    }
}
