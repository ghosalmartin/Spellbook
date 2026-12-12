package spellbook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class StringTest {

    private fun string(operation: String, spec: Any?): Any? = compute(returns("string", mapOf(operation to spec)))

    private fun fails(operation: String, spec: Any?): ComputeException = assertFailsWith<ComputeException> { string(operation, spec) }

    @Test
    fun `concat writes values as plain text`() {
        assertEquals("a1b2.5truec", string("concat", listOf("a", 1, "b", 2.5, true, null, "c")))
        assertEquals("3", string("concat", listOf(3.0)))
        assertEquals("1000000000000000000000", string("concat", listOf(1e21)))
        assertEquals("0.00001", string("concat", listOf(1e-5)))
        assertEquals("-0.5", string("concat", listOf(-0.5)))
        assertEquals("9223372036854775807", string("concat", listOf(Long.MAX_VALUE)))
        assertEquals("2026-12-12T00:00:00Z", string("concat", listOf(Instant.parse("2026-12-12T00:00:00Z"))))
        assertEquals("", string("concat", emptyList<Any?>()))
    }

    @Test
    fun `concat of a list or map fails`() {
        val e = fails("concat", listOf("a", listOf(1)))
        assertEquals(listOf("string", "concat", 1), e.path)
        fails("concat", listOf(mapOf("a" to 1)))
    }

    @Test
    fun `concat with expressions`() {
        val count = returns("count", mapOf("of" to listOf(1, 2, 3)))
        assertEquals("3 items", string("concat", listOf(count, " items")))
    }

    @Test
    fun `template fills placeholders`() {
        val spec = mapOf(
            "template" to "Hello {name}, you have {count} items",
            "values" to mapOf("name" to "Ada", "count" to returns("count", mapOf("of" to listOf(1, 2)))),
        )
        assertEquals("Hello Ada, you have 2 items", compute(returns("string", spec)))
    }

    @Test
    fun `template reads key paths and escapes braces`() {
        val spec = mapOf(
            "template" to "{{{user.name.first}}} has {user.scores.1} points and {total}",
            "values" to mapOf("user" to mapOf("name" to mapOf("first" to "Ada"), "scores" to listOf(1, 20)), "total" to 1.5),
        )
        assertEquals("{Ada} has 20 points and 1.5", compute(returns("string", spec)))
        assertEquals("No placeholders", compute(returns("string", mapOf("template" to "No placeholders"))))
        assertEquals("dotted", compute(returns("string", mapOf("template" to "{a.b}", "values" to mapOf("a.b" to "dotted")))))
    }

    @Test
    fun `template with a missing value fails so the default applies`() {
        val e = assertFailsWith<ComputeException> { compute(returns("string", mapOf("template" to "Hi {name}", "values" to mapOf("nom" to "Ada")))) }
        assertTrue(e.reason.contains("{name}"), e.reason)
        assertEquals("Hi", compute(returns("string", mapOf("template" to "Hi {name}"), default = "Hi")))
        assertFailsWith<ComputeException> { compute(returns("string", mapOf("template" to "{user.age}", "values" to mapOf("user" to mapOf("name" to "Ada"))))) }
        assertFailsWith<ComputeException> { compute(returns("string", mapOf("template" to "Hi {name", "values" to mapOf("name" to "Ada")))) }
        assertFailsWith<ComputeException> { compute(returns("string", mapOf("template" to "Hi name}", "values" to mapOf("name" to "Ada")))) }
        assertFailsWith<ComputeException> { compute(returns("string", mapOf("template" to "{list}", "values" to mapOf("list" to listOf(1))))) }
    }

    @Test
    fun `changing case`() {
        assertEquals("HELLO", string("uppercase", "hello"))
        assertEquals("hello", string("lowercase", "HeLLo"))
        assertEquals("Hello world", string("capitalise", "hello world"))
        assertEquals("Hello World, BBC-news", string("titlecase", "hello world, BBC-news"))
        assertEquals("", string("capitalise", ""))
        fails("uppercase", 1)
    }

    @Test
    fun `trim`() {
        assertEquals("a b", string("trim", "  a b\n\t"))
    }

    @Test
    fun `slice`() {
        assertEquals("ell", string("slice", mapOf("of" to "hello", "from" to 1, "to" to 4)))
        assertEquals("llo", string("slice", mapOf("of" to "hello", "from" to 2)))
        assertEquals("he", string("slice", mapOf("of" to "hello", "to" to 2)))
        assertEquals("hello", string("slice", mapOf("of" to "hello", "from" to -5, "to" to 50)))
        assertEquals("", string("slice", mapOf("of" to "")))
        fails("slice", mapOf("of" to "hello", "from" to 3, "to" to 1))
    }

    @Test
    fun `split`() {
        assertEquals(listOf("a", "b", "", "c"), string("split", mapOf("of" to "a,b,,c", "separator" to ",")))
        assertEquals(listOf("a", "😀", "b"), string("split", mapOf("of" to "a😀b", "separator" to "")))
        assertEquals(listOf("abc"), string("split", mapOf("of" to "abc", "separator" to ";")))
        fails("split", mapOf("of" to "abc"))
    }

    @Test
    fun `split then count`() {
        val words = returns("string", mapOf("split" to mapOf("of" to "one two three", "separator" to " ")))
        assertEquals(3, compute(returns("count", mapOf("of" to words))))
    }

    @Test
    fun `replace text or a regular expression`() {
        assertEquals("a-b-c", string("replace", mapOf("of" to "a.b.c", "pattern" to ".", "with" to "-")))
        assertEquals("abc", string("replace", mapOf("of" to "a.b.c", "pattern" to ".")))
        assertEquals("$1", string("replace", mapOf("of" to "x", "pattern" to "x", "with" to "$1")))
        assertEquals("2026/12/12", string("replace", mapOf("of" to "12-12-2026", "pattern" to "(\\d+)-(\\d+)-(\\d+)", "with" to "$3/$2/$1", "regex" to true)))
        assertEquals("-----", string("replace", mapOf("of" to "a.b.c", "pattern" to ".", "with" to "-", "regex" to true)))
        fails("replace", mapOf("of" to "abc", "pattern" to "(", "regex" to true))
        fails("replace", mapOf("of" to "abc", "pattern" to ""))
    }

    @Test
    fun `pad`() {
        assertEquals("007", string("pad_start", mapOf("of" to "7", "length" to 3, "with" to "0")))
        assertEquals("ab   ", string("pad_end", mapOf("of" to "ab", "length" to 5)))
        assertEquals("xyxab", string("pad_start", mapOf("of" to "ab", "length" to 5, "with" to "xy")))
        assertEquals("hello", string("pad_start", mapOf("of" to "hello", "length" to 3)))
        fails("pad_end", mapOf("of" to "a", "length" to 3, "with" to ""))
        fails("pad_end", mapOf("of" to "a", "length" to -1))
    }

    @Test
    fun `pad to a length past the most fails rather than run out of memory`() {
        assertEquals(Strings.MAX_PAD, (string("pad_start", mapOf("of" to "", "length" to Strings.MAX_PAD)) as String).length)
        val e = fails("pad_end", mapOf("of" to "a", "length" to Int.MAX_VALUE))
        assertEquals(listOf("string", "pad_end", "length"), e.path)
        assertEquals("–", compute(returns("string", mapOf("pad_start" to mapOf("of" to "a", "length" to Strings.MAX_PAD + 1)), default = "–")))
    }

    @Test
    fun `a regular expression or string to replace in past the most fails`() {
        val long = "a".repeat(MAX_REGEX_INPUT + 1)
        fails("replace", mapOf("of" to long, "pattern" to "a", "regex" to true))
        fails("replace", mapOf("of" to "a", "pattern" to "a".repeat(MAX_REGEX_LENGTH + 1), "regex" to true))
        assertEquals("b".repeat(MAX_REGEX_INPUT), string("replace", mapOf("of" to "a".repeat(MAX_REGEX_INPUT), "pattern" to "a", "with" to "b", "regex" to true)))
        // Plain text has no such limit.
        assertEquals("b".repeat(MAX_REGEX_INPUT + 1), string("replace", mapOf("of" to long, "pattern" to "a", "with" to "b")))
    }

    @Test
    fun `url encode and decode`() {
        assertEquals("a%20b%26c%3Dd%2Fe~_.-", string("url_encode", "a b&c=d/e~_.-"))
        assertEquals("caf%C3%A9%20%F0%9F%98%80", string("url_encode", "café 😀"))
        assertEquals("café 😀", string("url_decode", "caf%C3%A9%20%F0%9F%98%80"))
        assertEquals("a+b é", string("url_decode", "a+b%20é"))
        assertEquals("plain", string("url_decode", "plain"))
        fails("url_decode", "%")
        fails("url_decode", "%zz")
        fails("url_decode", "%C3")
    }

    @Test
    fun `to_number`() {
        assertEquals(42, string("to_number", "42"))
        assertIs<Int>(string("to_number", " 42 "))
        assertEquals(-1.5, string("to_number", "-1.5"))
        assertEquals(2000.0, string("to_number", "2e3"))
        assertIs<Long>(string("to_number", "9999999999"))
        assertEquals(7, string("to_number", 7))
        fails("to_number", "abc")
        fails("to_number", "1,000")
        fails("to_number", "NaN")
        fails("to_number", "")
        fails("to_number", true)
        assertEquals(0, compute(returns("string", mapOf("to_number" to "n/a"), default = 0)))
    }

    @Test
    fun `from_number with fixed places`() {
        fun fromNumber(vararg fields: Pair<String, Any?>) = string("from_number", mapOf(*fields))
        assertEquals("3.10", fromNumber("number" to 3.1, "places" to 2))
        assertEquals("3", fromNumber("number" to 3.0))
        assertEquals("2.5", fromNumber("number" to 2.5))
        assertEquals("3", fromNumber("number" to 2.5, "places" to 0))
        assertEquals("2", fromNumber("number" to 2.5, "places" to 0, "rounding" to "half_even"))
        assertEquals("1.01", fromNumber("number" to 1.005, "places" to 2))
        assertEquals("7.000", fromNumber("number" to 7, "places" to 3))
        assertEquals("0.00", fromNumber("number" to -0.001, "places" to 2))
        assertEquals("-0.01", fromNumber("number" to -0.005, "places" to 2))
        assertEquals("1234567.89", fromNumber("number" to 1234567.891, "places" to 2))
        assertFailsWith<ComputeException> { fromNumber("number" to "3") }
        assertFailsWith<ComputeException> { fromNumber("number" to 3, "places" to -1) }
    }

    @Test
    fun `uuid`() {
        val a = string("uuid", emptyMap<String, Any?>()) as String
        val b = string("uuid", emptyMap<String, Any?>()) as String
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(a), a)
        assertNotEquals(a, b)
        fails("uuid", mapOf("version" to 7))
    }

    @Test
    fun `one operation and only one`() {
        assertFailsWith<ComputeException> { compute(returns("string", mapOf("trim" to " a ", "uppercase" to "a"))) }
        assertFailsWith<ComputeException> { compute(returns("string", mapOf("reverse" to "a"))) }
    }

    @Test
    fun `a price built from a total`() {
        val basket = listOf(mapOf("price" to 3.5), mapOf("price" to 2.25))
        val total = returns("math", mapOf("sum" to mapOf("array" to basket, "key_path" to listOf("price"))))
        val spec = mapOf("template" to "Total: £{total}", "values" to mapOf("total" to returns("string", mapOf("from_number" to mapOf("number" to total, "places" to 2)))))
        assertEquals("Total: £5.75", compute(returns("string", spec)))
    }
}
