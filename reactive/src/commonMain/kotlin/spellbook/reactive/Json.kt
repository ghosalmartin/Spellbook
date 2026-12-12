package spellbook.reactive

import kotlin.time.Instant

/**
 * Just enough JSON for request and response bodies, so that Spellbook needs no library: values are the trees
 * expressions work on, maps with string keys, lists, strings, booleans, numbers and null.
 */
internal object Json {

    /**
     * How deeply arrays and objects may nest. Reading and writing recurse, and text from a socket or a response body
     * such as two hundred thousand `[` would otherwise overflow the stack, which no `catch (e: Exception)` catches.
     */
    const val MAX_DEPTH = 512

    /** The longest text [read] parses, so that a huge body fails rather than building a tree too big for memory. */
    const val MAX_LENGTH = 16 * 1024 * 1024

    /** [value] as compact JSON. A date is written as its ISO 8601 string. */
    fun write(value: Any?): String = StringBuilder().also { write(value, it, 0) }.toString()

    private fun write(value: Any?, out: StringBuilder, depth: Int) {
        if ((value is Map<*, *> || value is List<*>) && depth >= MAX_DEPTH) throw IllegalArgumentException("JSON nested more than $MAX_DEPTH deep")
        when (value) {
            null -> out.append("null")
            is Boolean -> out.append(value)
            is Double, is Float -> {
                val d = value.toDouble()
                require(d.isFinite()) { "JSON can't hold $d" }
                if (d % 1.0 == 0.0 && d >= Long.MIN_VALUE.toDouble() && d < Long.MAX_VALUE.toDouble()) out.append(d.toLong()) else out.append(d)
            }
            is Number -> out.append(value)
            is String -> string(value, out)
            is Instant -> string(value.toString(), out)
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    string(k.toString(), out)
                    out.append(':')
                    write(v, out, depth + 1)
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                for (i in value.indices) {
                    if (i > 0) out.append(',')
                    write(value[i], out, depth + 1)
                }
                out.append(']')
            }
            else -> throw IllegalArgumentException("JSON can't hold a ${value::class.simpleName}")
        }
    }

    private fun string(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c < ' ') out.append("\\u").append(c.code.toString(16).padStart(4, '0')) else out.append(c)
            }
        }
        out.append('"')
    }

    /** The value [text] holds. Whole numbers are ints, or longs if they need to be; others are doubles. */
    fun read(text: String): Any? = Reader(text).run {
        if (text.length > MAX_LENGTH) throw IllegalArgumentException("JSON of ${text.length} characters is longer than the most, $MAX_LENGTH")
        val value = value()
        space()
        if (at < text.length) bad("Unexpected ${text[at]}")
        value
    }

    private class Reader(val text: String) {
        var at = 0
        private var depth = 0

        fun bad(why: String): Nothing = throw IllegalArgumentException("$why at $at")

        fun space() {
            while (at < text.length && text[at].let { it == ' ' || it == '\n' || it == '\r' || it == '\t' }) at++
        }

        fun value(): Any? {
            space()
            if (at >= text.length) bad("Unexpected end")
            return when (val c = text[at]) {
                '{' -> nested { obj() }
                '[' -> nested { array() }
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else bad("Unexpected $c")
            }
        }

        private inline fun <T> nested(read: () -> T): T {
            if (++depth > MAX_DEPTH) bad("Nested more than $MAX_DEPTH deep")
            return read().also { depth-- }
        }

        private fun word(word: String, value: Any?): Any? {
            if (!text.startsWith(word, at)) bad("Expected $word")
            at += word.length
            return value
        }

        private fun obj(): Map<String, Any?> {
            at++
            val out = LinkedHashMap<String, Any?>()
            space()
            if (text.getOrNull(at) == '}') return out.also { at++ }
            while (true) {
                space()
                if (text.getOrNull(at) != '"') bad("Expected a key")
                val key = string()
                space()
                if (text.getOrNull(at) != ':') bad("Expected :")
                at++
                out[key] = value()
                space()
                when (text.getOrNull(at)) {
                    ',' -> at++
                    '}' -> return out.also { at++ }
                    else -> bad("Expected , or }")
                }
            }
        }

        private fun array(): List<Any?> {
            at++
            val out = ArrayList<Any?>()
            space()
            if (text.getOrNull(at) == ']') return out.also { at++ }
            while (true) {
                out += value()
                space()
                when (text.getOrNull(at)) {
                    ',' -> at++
                    ']' -> return out.also { at++ }
                    else -> bad("Expected , or ]")
                }
            }
        }

        private fun string(): String {
            at++
            val out = StringBuilder()
            while (true) {
                if (at >= text.length) bad("Unterminated string")
                when (val c = text[at++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (at >= text.length) bad("Unterminated string")
                        when (val e = text[at++]) {
                            '"', '\\', '/' -> out.append(e)
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                if (at + 4 > text.length) bad("Bad escape")
                                out.append(text.substring(at, at + 4).toIntOrNull(16)?.toChar() ?: bad("Bad escape"))
                                at += 4
                            }
                            else -> bad("Bad escape \\$e")
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun number(): Number {
            val start = at
            if (text[at] == '-') at++
            while (at < text.length && text[at].let { it in '0'..'9' || it == '.' || it == 'e' || it == 'E' || it == '+' || it == '-' }) at++
            val s = text.substring(start, at)
            if (s.none { it == '.' || it == 'e' || it == 'E' }) s.toIntOrNull()?.let { return it } ?: s.toLongOrNull()?.let { return it }
            // A number too big for a double, such as 1e999, reads as infinity, which JSON can't hold.
            return s.toDoubleOrNull()?.takeIf { it.isFinite() } ?: bad("Bad number $s")
        }
    }
}
