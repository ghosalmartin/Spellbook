package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals

/** The Compute examples in README.md, kept compiling and true. */
internal class ReadmeTest {

    @Test
    fun compute() {
        val compute = Compute()

        assertEquals(true, compute.compute(mapOf("{returns}" to mapOf("yes" to mapOf("if" to listOf(true), "unless" to listOf(false))))))

        assertEquals(0, compute.compute(mapOf(
            "{returns}" to mapOf("array_subscript" to mapOf("index" to 5, "of" to listOf(1, 2, 3))),
            "default" to 0,
        )))
    }

    @Test
    fun keywords() {
        val greet = Keyword { spec -> "Hello, ${string(spec.field("name"))}" }
        val compute = Compute(Compute.standard + ("greet" to greet))

        assertEquals("Hello, Ada", compute.compute(mapOf("{returns}" to mapOf("greet" to mapOf("name" to "Ada")))))
    }
}
