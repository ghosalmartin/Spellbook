package spellbook

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * schema.json and the keyword reference in README.md are generated from the keywords' signatures. These tests fail
 * when they drift; run with UPDATE_GENERATED=true in the environment to regenerate them.
 */
internal class GeneratedTest {

    private val update = System.getenv("UPDATE_GENERATED") == "true"

    @Test
    fun `schema json is current`() {
        val file = File("schema.json")
        val expected = Schema.json()
        if (update) file.writeText(expected)
        assertEquals(expected, file.readText(), "schema.json is out of date: run with UPDATE_GENERATED=true")
    }

    @Test
    fun `readme reference is current`() {
        val file = File("README.md")
        val readme = file.readText()
        val start = "<!-- keywords -->\n"
        val end = "<!-- /keywords -->"
        val from = readme.indexOf(start) + start.length
        val to = readme.indexOf(end)
        check(from >= start.length && to >= from) { "README.md has no $start...$end section" }
        val expected = "\n" + Reference.markdown() + "\n"
        if (update) file.writeText(readme.substring(0, from) + expected + readme.substring(to))
        assertEquals(expected, file.readText().let { it.substring(it.indexOf(start) + start.length, it.indexOf(end)) }, "README.md's keyword reference is out of date: run with UPDATE_GENERATED=true")
    }
}
