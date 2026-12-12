package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** On the JVM an overflowing stack is an error that can be caught, and a keyword's boundary turns it into a failure. */
internal class StackOverflowTest {

    @Test
    fun `a keyword that overflows the stack fails so its default applies`() {
        fun deeper(n: Int): Int = deeper(n + 1) + 1
        val engine = Compute(Compute.standard + ("deep" to Keyword { deeper(0) }))
        assertEquals("–", engine.compute(returns("deep", emptyMap<String, Any?>(), default = "–")))
        val e = runCatching { engine.compute(returns("deep", emptyMap<String, Any?>())) }.exceptionOrNull()
        assertTrue(e is ComputeException && "Ran out of stack" in e.reason, "$e")
        // The engine carries on.
        assertEquals(true, engine.compute(returns("yes", mapOf("if" to listOf(true)))))
    }
}
