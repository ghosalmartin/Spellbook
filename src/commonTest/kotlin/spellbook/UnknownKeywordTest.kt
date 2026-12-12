package spellbook

import kotlin.test.Test
import kotlin.test.assertFailsWith

/** An unknown keyword fails, so its `default` applies. */
class UnknownKeywordTest {

    @Test
    fun `unknown keyword fails`() {
        assertFailsWith<ComputeException> { compute(returns("nope", emptyMap<String, Any?>())) }
    }

    @Test
    fun `unknown keyword falls back to its default`() {
        assertJson(1, compute(returns("nope", emptyMap<String, Any?>(), default = 1)))
    }
}
