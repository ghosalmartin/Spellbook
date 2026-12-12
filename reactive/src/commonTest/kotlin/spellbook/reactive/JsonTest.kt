package spellbook.reactive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class JsonTest {

    @Test
    fun `reads and writes the trees expressions work on`() {
        val text = """{"a":[1,2.5,true,null,"x\n"],"b":{}}"""
        assertEquals(mapOf("a" to listOf(1, 2.5, true, null, "x\n"), "b" to emptyMap<String, Any?>()), Json.read(text))
        assertEquals(text, Json.write(Json.read(text)))
    }

    @Test
    fun `deep nesting fails as an ordinary exception rather than overflowing the stack`() {
        assertFailsWith<IllegalArgumentException> { Json.read("[".repeat(200_000)) }
        assertFailsWith<IllegalArgumentException> { Json.read("{\"a\":".repeat(200_000)) }
        // As deep as allowed still reads.
        val deepest = "[".repeat(Json.MAX_DEPTH) + "]".repeat(Json.MAX_DEPTH)
        assertEquals(deepest, Json.write(Json.read(deepest)))
        assertFailsWith<IllegalArgumentException> { Json.read("[$deepest]") }
    }

    @Test
    fun `writing a value nested too deep fails`() {
        var value: Any? = 1
        repeat(Json.MAX_DEPTH + 1) { value = listOf(value) }
        assertFailsWith<IllegalArgumentException> { Json.write(value) }
    }

    @Test
    fun `numbers too big for a double fail`() {
        assertFailsWith<IllegalArgumentException> { Json.read("1e999") }
        assertFailsWith<IllegalArgumentException> { Json.read("[-1e999]") }
        assertEquals(1e300, Json.read("1e300"))
    }

    @Test
    fun `text longer than the most fails`() {
        assertFailsWith<IllegalArgumentException> { Json.read(" ".repeat(Json.MAX_LENGTH) + "1") }
    }
}
