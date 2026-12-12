package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Values that haven't arrived yet, and how keywords fail and recover. */
class LoadingTest {

    private val wait = Keyword { spec -> loading("Waiting for ${string(spec, "for")}") }
    private val recover = Keyword { spec -> orElse({ value(spec, "try") }, { value(spec, "otherwise") }) }
    // Hands its expression, uncomputed, to the engine.
    private val nested = Keyword { spec -> engine.compute((spec as Map<*, *>)["expression"]) }
    private val engine = Compute(Compute.standard + mapOf("wait" to wait, "recover" to recover, "nested" to nested))

    private val waiting = returns("wait", mapOf("for" to "user"))

    private fun loading(value: Any?): ComputeException = assertFailsWith<ComputeException> { engine.compute(value) }.also {
        assertTrue(it.loading, it.message)
    }

    @Test
    fun `loading reaches the caller as loading`() {
        val e = loading(returns("yes", mapOf("if" to listOf(waiting))))
        assertEquals(listOf("yes", "if", 0, "wait"), e.path)
        assertEquals("Waiting for user", e.reason)
    }

    @Test
    fun `a default applies while loading`() {
        assertJson("placeholder", engine.compute(returns("wait", mapOf("for" to "user"), default = "placeholder")))
    }

    @Test
    fun `exists and count don't decide on a value that is loading`() {
        loading(returns("exists", mapOf("value" to waiting)))
        loading(returns("count", mapOf("of" to waiting)))
    }

    @Test
    fun `either waits for a branch that is loading rather than skipping it`() {
        val e = loading(returns("either", listOf(mapOf("condition" to waiting, "value" to 1), mapOf("value" to 2))))
        assertEquals(listOf("either", 0, "condition", "wait"), e.path)
    }

    @Test
    fun `a failure is not loading`() {
        assertFalse(assertFailsWith<ComputeException> { engine.compute(returns("error", mapOf("message" to "no"))) }.loading)
    }

    @Test
    fun `a keyword recovers from a failure with orElse`() {
        assertJson(2, engine.compute(returns("recover", mapOf("try" to returns("error", mapOf("message" to "no")), "otherwise" to 2))))
        assertJson(1, engine.compute(returns("recover", mapOf("try" to 1, "otherwise" to 2))))
        loading(returns("recover", mapOf("try" to waiting, "otherwise" to 2)))
    }

    @Test
    fun `a failure inside a nested engine keeps its path`() {
        val e = assertFailsWith<ComputeException> {
            engine.compute(returns("nested", mapOf("expression" to returns("this", mapOf("value" to returns("array_subscript", mapOf("index" to 9, "of" to listOf(1))))))))
        }
        assertEquals(listOf("nested", "this", "value", "array_subscript"), e.path)
    }

    @Test
    fun `a recovered failure leaves nothing behind in the next failure's path`() {
        val e = assertFailsWith<ComputeException> {
            engine.compute(returns("comparison", mapOf("less" to mapOf(
                "first_operand" to returns("array_subscript", mapOf("index" to 9, "of" to listOf(1)), default = 1),
                "second_operand" to "x",
            ))))
        }
        assertEquals(listOf("comparison", "less"), e.path)
    }

    @Test
    fun `failing is cheap enough to do thousands of times`() {
        val items = (0 until 10_000).map { mapOf("id" to it) }
        val filtered = engine.compute(returns("array_filter", mapOf("array" to items, "predicate" to returns("exists", mapOf("value" to returns("item", listOf("missing")))))))
        assertJson(emptyList<Any?>(), filtered)
    }
}
