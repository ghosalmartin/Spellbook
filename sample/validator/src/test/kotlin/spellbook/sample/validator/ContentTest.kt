package spellbook.sample.validator

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The sample's content and pushes, checked against its lexicon and Spellbook's schema. */
class ContentTest {
    private val sample = File(System.getProperty("user.dir")).parentFile
    private val validator = Validator(Lexicon.parse(File(sample, "lexicon/sample.taskpaper").readText()))
    private fun files(dir: String) = File(sample, dir).listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }

    private val json = ObjectMapper()
    private val content = files("content").associate { it.nameWithoutExtension to it.readText() }

    @Test
    fun `content follows the lexicon`() {
        assertEquals(emptyList(), validator.check(content).map { it.toString() })
    }

    @Test
    fun `each push follows the lexicon over the content`() {
        for (push in files("pushes")) {
            // A push is routes and their values: each is checked as the file for its route would be.
            val changes = json.readValue(push, Map::class.java)
            val files = changes.entries.associate { (route, value) -> route.toString() to json.writeValueAsString(value) }
            assertEquals(emptyList(), validator.check(files, alongside = content).map { "${push.name}: $it" })
        }
    }

    @Test
    fun `mistakes are caught with where they are`() {
        val bad = mapOf(
            "ux.common.broken" to """
                {"{returns}": {"object": {
                  "type": "box", "corners": "round", "colour": "#FFFFFF", "fill": "sideways",
                  "children": [
                    {"type": "nothing"},
                    {"type": "text", "text": {"{returns}": {"from": ["user", "nickname"]}}},
                    {"type": "text", "text": {"{returns}": {"form": ["user", "name"]}}},
                    {"type": "list", "each": "missing", "onItemTap": {"do": [{"set": "session.nowhere", "to": 1}]}}
                  ]
                }}}
            """.trimIndent(),
            "screens.old" to "{}",
        )
        val problems = validator.check(bad, alongside = content).map { it.toString() }
        val expected = listOf(
            "screens.old.json $: No route screens.old",
            "ux.common.broken.json $.{returns}.object.corners: Not a number",
            "ux.common.broken.json $.{returns}.object.colour: \"box\" takes no \"colour\"",
            "ux.common.broken.json $.{returns}.object.fill: Not a fill",
            "ux.common.broken.json $.{returns}.object.children[0].type: No component \"nothing\"",
            "ux.common.broken.json $.{returns}.object.children[1].text.{returns}.from: No route user.nickname",
            "ux.common.broken.json $.{returns}.object.children[3].each: No component \"missing\"",
            "ux.common.broken.json $.{returns}.object.children[3].onItemTap.do[0].set: No route session.nowhere",
        )
        for (e in expected) assertTrue(problems.any { it.startsWith(e) }, "Expected \"$e\" among:\n${problems.joinToString("\n")}")
        // The misspelt keyword, from Spellbook's schema.
        assertTrue(problems.any { it.startsWith("ux.common.broken.json") && "form" in it }, problems.joinToString("\n"))
    }

    @Test
    fun `the lexicon reads as Lexicon writes it`() {
        val lexicon = Lexicon.parse("a:\n\tb:\n\t+ a.t\n\tc:\n\t= a.b\n\tt:\n\t\tx:\n")
        val b = lexicon.find("a.b")!!
        assertEquals(setOf("x"), lexicon.children(b).keys)
        assertEquals(b, lexicon.resolve(lexicon.find("a.c")!!))
        assertEquals(setOf("x"), lexicon.children(lexicon.find("a.c")!!).keys)
    }
}
