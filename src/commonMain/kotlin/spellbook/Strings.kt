package spellbook

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * `string`: building and taking apart strings, the same in every locale. Values joined into a string are written as
 * [plainText] writes them, so a number has no trailing .0 and null is nothing. Positions and lengths count UTF-16
 * code units, as `count` does.
 */
internal object Strings {

    /** The longest string `pad_start` and `pad_end` make. */
    const val MAX_PAD: Int = 10_000

    private fun option(name: String, shape: Shape, description: String, vararg more: Field) =
        Shape.Fields(listOf(required(name, shape, description)) + more)

    private val of = required("of", Shape.Text, "The string.")

    private val rounding = optional("rounding", Shape.Choice(Rounding.entries.map { it.label }), "How to round digits that aren't kept, as `math.round` does; half_up if absent.")

    private fun pad(name: String, side: String) = option(
        name,
        Shape.Fields(
            of,
            required("length", Shape.Integer(minimum = 0, maximum = MAX_PAD.toLong()), "The length to pad to; a string already as long is left as it is."),
            optional("with", Shape.Text, "What to pad with, repeated and cut to fit; a space if absent."),
        ),
        "A string padded at the $side to a length.",
    )

    val signature: Signature = Signature(
        "Strings: `concat`, `template`, `uppercase`, `lowercase`, `capitalise`, `titlecase`, `trim`, `slice`, `split`, `replace`, `pad_start`, `pad_end`, `url_encode`, `url_decode`, `to_number`, `from_number` or a random `uuid`. Numbers, booleans, dates and null join in as plain text: 3 not 3.0, null as nothing.",
        Shape.OneOf(
            option("concat", Shape.ListOf(Shape.Anything), "Values joined end to end, each as plain text; a list or map fails."),
            option(
                "template", Shape.Text, "Text with placeholders in braces, such as Hello {name}, each replaced by its value as plain text. A placeholder may be a key path with dots, such as {user.name}. Write {{ and }} for braces themselves.",
                optional("values", Shape.MapOf(Shape.Anything), "The values of the placeholders, each of which may be an expression. A placeholder without a value fails."),
            ),
            option("uppercase", Shape.Text, "A string in capitals."),
            option("lowercase", Shape.Text, "A string in small letters."),
            option("capitalise", Shape.Text, "A string with its first letter a capital, and the rest as it is."),
            option("titlecase", Shape.Text, "A string with the first letter of each word a capital, and the rest as it is."),
            option("trim", Shape.Text, "A string without white space at either end."),
            option(
                "slice",
                Shape.Fields(
                    of,
                    optional("from", Shape.Integer(), "The first position; 0 if absent."),
                    optional("to", Shape.Integer(), "The position to stop before; the end if absent."),
                ),
                "The part of a string from one position up to but not including another, clamped to the string, as `array_slice` does.",
            ),
            option(
                "split",
                Shape.Fields(of, required("separator", Shape.Text, "What separates the parts; an empty string splits into characters.")),
                "The parts of a string between separators, as a list.",
            ),
            option(
                "replace",
                Shape.Fields(
                    of,
                    required("pattern", Shape.Text, "What to replace: text as it is, or a regular expression when `regex` is true, of at most 1,000 characters, in a string of at most 10,000."),
                    optional("with", Shape.Text, "What to put in its place, in which $1 is a regular expression's first group; nothing if absent."),
                    optional("regex", Shape.Bool, "Whether the pattern is a regular expression; false if absent."),
                ),
                "A string with every match of a pattern replaced.",
            ),
            pad("pad_start", "start"),
            pad("pad_end", "end"),
            option("url_encode", Shape.Text, "A string percent-encoded as UTF-8 for a URL, leaving only letters, digits and - . _ ~ as they are."),
            option("url_decode", Shape.Text, "A percent-encoded string decoded; a malformed one fails. A + stays a +."),
            option("to_number", Shape.Anything, "A number read from a string such as 42, -1.5 or 2e3, as an integer when it is one; a number is left as it is, and anything else fails."),
            option(
                "from_number",
                Shape.Fields(
                    required("number", Shape.Number, "The number."),
                    optional("places", Shape.Integer(minimum = 0, maximum = MAX_DIGITS.toLong()), "Exactly how many digits to write after the decimal point, rounding the rest; as many as it has if absent."),
                    rounding,
                ),
                "A number as plain text, without grouping or an exponent, the same in every locale; `text` writes numbers for a locale.",
            ),
            option("uuid", Shape.Fields(), "A random version 4 UUID, in lower case, made afresh each time the expression is computed. Its spec is an empty map."),
        ),
    )

    private val operations = listOf(
        "concat", "template", "uppercase", "lowercase", "capitalise", "titlecase", "trim", "slice", "split", "replace",
        "pad_start", "pad_end", "url_encode", "url_decode", "to_number", "from_number", "uuid",
    )

    fun Context.compute(spec: Any?): Any {
        val present = operations.filter { spec.has(it) }
        if (present.size != 1) fail { "Expected one of ${operations.joinToString()} but got ${spec.describe()}" }
        val operation = present.single()
        if (operation == "template") return template(spec)
        return field(spec, operation) { operate(operation, it) }
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun Context.operate(operation: String, spec: Any?): Any = when (operation) {
        "concat" -> buildString { list(spec) { plain(value(it)) }.forEach { append(it) } }
        "uppercase" -> string(spec).uppercase()
        "lowercase" -> string(spec).lowercase()
        "capitalise" -> string(spec).replaceFirstChar { it.titlecase() }
        "titlecase" -> string(spec).titlecased()
        "trim" -> string(spec).trim()
        "slice" -> {
            val of = string(spec, "of")
            val from = int(spec, "from", 0)
            val to = int(spec, "to", of.length)
            if (from > to) fail("Start index $from is greater than end index $to")
            of.substring(from.coerceIn(0, of.length), to.coerceIn(0, of.length))
        }
        "split" -> {
            val of = string(spec, "of")
            val separator = string(spec, "separator")
            if (separator.isEmpty()) of.characters() else of.split(separator)
        }
        "replace" -> {
            val of = string(spec, "of")
            val pattern = string(spec, "pattern")
            val with = if (spec.has("with")) string(spec, "with") else ""
            if (bool(spec, "regex", false)) {
                // A bad regular expression, or a $ in the replacement naming no group, throws, which fails the expression.
                within("pattern") { regex(pattern, of) }.replace(of, with)
            } else {
                if (pattern.isEmpty()) within("pattern") { fail("Expected a pattern but got an empty string") }
                of.replace(pattern, with)
            }
        }
        "pad_start", "pad_end" -> {
            val of = string(spec, "of")
            val length = int(spec, "length")
            // A length past the most would ask for a string too big for memory, which no catch can recover from.
            if (length !in 0..MAX_PAD) within("length") { fail { "Expected a length from 0 to $MAX_PAD but got $length" } }
            val with = if (spec.has("with")) string(spec, "with") else " "
            if (with.isEmpty()) within("with") { fail("Expected something to pad with but got an empty string") }
            if (of.length >= length) of else {
                val padding = with.repeat((length - of.length) / with.length + 1).take(length - of.length)
                if (operation == "pad_start") padding + of else of + padding
            }
        }
        "url_encode" -> urlEncoded(string(spec))
        "url_decode" -> string(spec).let { urlDecoded(it) ?: fail { "Not a percent-encoded string: ${it.describe()}" } }
        "to_number" -> when (val value = value(spec)) {
            is Number -> number(value).let { if (it is Long) it.narrowed() else it }
            is String -> parsedNumber(value.trim()) ?: fail { "Not a number: ${value.describe()}" }
            else -> fail { "Expected a string but got ${value.describe()}" }
        }
        "from_number" -> {
            val number = number(spec, "number")
            if (!spec.has("places")) Decimal.of(number).plain() else {
                val places = int(spec, "places")
                if (places !in 0..MAX_DIGITS) within("places") { fail { "Expected from 0 to $MAX_DIGITS places but got $places" } }
                val rounding = if (!spec.has("rounding")) Rounding.HalfUp else field(spec, "rounding") {
                    val name = string(it)
                    Rounding.entries.firstOrNull { r -> r.label == name } ?: fail { "Expected one of ${Rounding.entries.joinToString { r -> r.label }} but got ${name.describe()}" }
                }
                Decimal.of(number).rounded(places, rounding).plain(places)
            }
        }
        "uuid" -> {
            if (map(spec).isNotEmpty()) fail { "Expected an empty map but got ${spec.describe()}" }
            Uuid.random().toString()
        }
        else -> error("Unreachable: $operation")
    }

    private fun Context.template(spec: Any?): String {
        val template = string(spec, "template")
        val values = if (spec.has("values")) map(spec, "values") else emptyMap()
        val out = StringBuilder(template.length + 16)
        var i = 0
        while (i < template.length) {
            val c = template[i]
            when {
                template.startsWith("{{", i) -> { out.append('{'); i += 2 }
                template.startsWith("}}", i) -> { out.append('}'); i += 2 }
                c == '{' -> {
                    val end = template.indexOf('}', i + 1)
                    if (end < 0) within("template") { fail { "Expected a } to close the placeholder at $i" } }
                    val name = template.substring(i + 1, end)
                    if (name.isEmpty() || '{' in name) within("template") { fail { "Expected a placeholder name at $i" } }
                    out.append(placeholder(name, values))
                    i = end + 1
                }
                c == '}' -> within("template") { fail { "Expected {{ or }} for a brace at $i, or a { to open a placeholder" } }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }

    /** The plain text of the placeholder [name]: a value by that name, or a key path into one, with dots. */
    private fun Context.placeholder(name: String, values: Map<String, Any?>): String = within("values") {
        if (name in values) return@within within(name) { plain(value(values[name])) }
        val path = name.split('.')
        if (path.size < 2 || path[0] !in values) fail { "No value for {$name}" }
        within(path[0]) {
            val value = value(values[path[0]])
            // A key of digits is an index, into a list.
            val keys = path.drop(1).map { key -> key.toIntOrNull(radix = 10) ?: key }
            val found = value.lookup(keys)
            if (found === Missing) fail { "No value for {$name}: ${value.whyMissing(keys)}" }
            plain(found)
        }
    }

    private fun Context.plain(value: Any?): String = plainText(value) ?: fail { "Expected text, a number, a boolean, a date or null but got ${value.describe()}" }

    private fun String.titlecased(): String {
        val out = StringBuilder(length)
        var start = true
        for (c in this) {
            out.append(if (start && c.isLetter()) c.titlecase() else c.toString())
            if (c.isLetter() || c.isDigit()) start = false else if (c.isWhitespace()) start = true
        }
        return out.toString()
    }

    /** Each character, keeping a surrogate pair, such as an emoji, together. */
    private fun String.characters(): List<String> {
        val out = ArrayList<String>(length)
        var i = 0
        while (i < length) {
            val pair = this[i].isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()
            out += substring(i, if (pair) i + 2 else i + 1)
            i += if (pair) 2 else 1
        }
        return out
    }

    private const val HEX = "0123456789ABCDEF"

    private fun urlEncoded(s: String): String {
        val out = StringBuilder(s.length)
        for (byte in s.encodeToByteArray()) {
            val b = byte.toInt() and 0xFF
            val c = b.toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' || c == '_' || c == '~') out.append(c)
            else out.append('%').append(HEX[b shr 4]).append(HEX[b and 0xF])
        }
        return out.toString()
    }

    /** [s] with its percent escapes decoded as UTF-8, or null when an escape or the UTF-8 is malformed. */
    private fun urlDecoded(s: String): String? {
        if ('%' !in s) return s
        val bytes = ArrayList<Byte>(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '%') {
                if (i + 2 >= s.length) return null
                val high = HEX.indexOf(s[i + 1].uppercaseChar())
                val low = HEX.indexOf(s[i + 2].uppercaseChar())
                if (high < 0 || low < 0) return null
                bytes += (high * 16 + low).toByte()
                i += 3
            } else {
                // What isn't escaped is written out as its own UTF-8, up to the next escape.
                val end = s.indexOf('%', i).let { if (it < 0) s.length else it }
                for (b in s.substring(i, end).encodeToByteArray()) bytes += b
                i = end
            }
        }
        return runCatching { bytes.toByteArray().decodeToString(throwOnInvalidSequence = true) }.getOrNull()
    }

    private val numeral = Regex("[+-]?\\d+(\\.\\d+)?([eE][+-]?\\d+)?")

    /** A number read from [s], an integer when it is written as one and fits in a [Long], or null. */
    private fun parsedNumber(s: String): Number? {
        if (!numeral.matches(s)) return null
        if ('.' !in s && 'e' !in s && 'E' !in s) s.removePrefix("+").toLongOrNull()?.let { return it.narrowed() }
        return s.toDouble().takeIf { it.isFinite() }
    }
}
