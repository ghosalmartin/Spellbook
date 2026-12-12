package spellbook

/**
 * A JSON Schema (draft 2020-12) for values that may hold expressions, generated from the keywords' [Signature]s.
 *
 * Give it to a model as the schema to write against, or validate content with it before shipping. A value is
 * anything; an expression must name a known keyword with a spec of the right shape, and only the fields that
 * keyword reads, so typos and missing fields are caught. Keywords without a signature accept any spec.
 */
public object Schema {

    /** The schema for [keywords], as a JSON-like tree. */
    public fun of(keywords: Map<String, Keyword> = Compute.standard): Map<String, Any?> {
        // One expression schema with every keyword under {returns}, rather than a oneOf of a schema per keyword: a
        // validator then reports the one keyword's problem, not every keyword's, and keyword names can't collide with
        // the schema's own definitions.
        val specs = keywords.keys.sorted().associateWith { name ->
            val signature = keywords.getValue(name).signature
            if (signature == null) emptyMap()
            else mapOf("description" to signature.description) + shape(signature.shape).let { if (signature.computed) computed(it) else it }
        }
        return mapOf(
            "\$schema" to "https://json-schema.org/draft/2020-12/schema",
            "\$id" to "https://raw.githubusercontent.com/ghosalmartin/Spellbook/main/schema.json",
            "title" to "Spellbook",
            "description" to "A value that may hold {returns} expressions. Any JSON is a value; a map with a {returns} key must be a valid expression.",
            "\$ref" to "#/\$defs/value",
            "\$defs" to mapOf(
                "value" to mapOf(
                    "description" to "Any value. A map with a {returns} key is an expression and must be valid.",
                    "if" to mapOf("type" to "object", "required" to listOf(Compute.RETURNS)),
                    "then" to mapOf("\$ref" to "#/\$defs/expression"),
                ),
                "expression" to mapOf(
                    "description" to "An expression: {\"{returns}\": {keyword: spec}}, with an optional default used if it fails.",
                    "type" to "object",
                    "properties" to mapOf(
                        Compute.RETURNS to mapOf(
                            "description" to "Exactly one keyword and its spec.",
                            "type" to "object",
                            "minProperties" to 1,
                            "maxProperties" to 1,
                            "properties" to specs,
                            "additionalProperties" to false,
                        ),
                        Compute.DEFAULT to mapOf(
                            "description" to "The value to use if the expression fails. May itself be an expression.",
                            "\$ref" to "#/\$defs/value",
                        ),
                    ),
                    "required" to listOf(Compute.RETURNS),
                    "additionalProperties" to false,
                ),
            ),
        )
    }

    /** The schema for [keywords] as JSON text. */
    public fun json(keywords: Map<String, Keyword> = Compute.standard): String = Json.write(of(keywords))

    private fun computed(schema: Map<String, Any?>): Map<String, Any?> =
        if (schema.isEmpty()) schema else mapOf("anyOf" to listOf(schema, mapOf("\$ref" to "#/\$defs/expression")))

    private fun shape(shape: Shape): Map<String, Any?> = when (shape) {
        Shape.Anything -> mapOf("\$ref" to "#/\$defs/value")
        Shape.Bool -> mapOf("type" to "boolean")
        is Shape.Integer -> buildMap {
            put("type", "integer")
            shape.minimum?.let { put("minimum", it) }
            shape.maximum?.let { put("maximum", it) }
        }
        Shape.Number -> mapOf("type" to "number")
        Shape.Text -> mapOf("type" to "string")
        Shape.Date -> mapOf("anyOf" to listOf(mapOf("type" to "string", "format" to "date-time"), mapOf("type" to "number")))
        is Shape.Choice -> mapOf("enum" to shape.values)
        is Shape.ListOf -> buildMap {
            put("type", "array")
            put("items", shape(shape.element).let { if (shape.computed) computed(it) else it })
            if (shape.minItems > 0) put("minItems", shape.minItems)
        }
        is Shape.OneOf -> mapOf("oneOf" to shape.options.map { shape(it) })
        is Shape.MapOf -> mapOf(
            "type" to "object",
            "additionalProperties" to shape(shape.element).let { if (shape.computed && shape.element != Shape.Anything) computed(it) else it },
        )
        is Shape.Fields -> buildMap {
            put("type", "object")
            put("properties", shape.fields.associate { field ->
                val schema = shape(field.shape).let { if (field.computed && field.shape != Shape.Anything) computed(it) else it }
                field.name to (mapOf("description" to field.description) + schema)
            })
            val required = shape.fields.filter { it.required }.map { it.name }
            if (required.isNotEmpty()) put("required", required)
            put("additionalProperties", false)
        }
    }
}

/** Writes JSON-like trees as indented JSON text. */
internal object Json {

    fun write(value: Any?): String = StringBuilder().also { write(value, it, "") }.append('\n').toString()

    private fun write(value: Any?, out: StringBuilder, indent: String) {
        when (value) {
            null -> out.append("null")
            is Boolean, is Int, is Long, is Short, is Byte -> out.append(value.toString())
            // JSON has no NaN or infinity.
            is Number -> value.toDouble().let { if (it.isFinite()) out.append(it.toString()) else out.append("null") }
            is String -> string(value, out)
            is Map<*, *> -> if (value.isEmpty()) out.append("{}") else {
                out.append("{\n")
                value.entries.forEachIndexed { i, (k, v) ->
                    out.append(indent).append("  ")
                    string(k.toString(), out)
                    out.append(": ")
                    write(v, out, "$indent  ")
                    out.append(if (i < value.size - 1) ",\n" else "\n")
                }
                out.append(indent).append('}')
            }
            is List<*> -> if (value.isEmpty()) out.append("[]") else if (value.all { it !is Map<*, *> && it !is List<*> }) {
                out.append('[')
                value.forEachIndexed { i, v -> if (i > 0) out.append(", "); write(v, out, indent) }
                out.append(']')
            } else {
                out.append("[\n")
                value.forEachIndexed { i, v ->
                    out.append(indent).append("  ")
                    write(v, out, "$indent  ")
                    out.append(if (i < value.size - 1) ",\n" else "\n")
                }
                out.append(indent).append(']')
            }
            else -> string(value.toString(), out)
        }
    }

    private fun string(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) when {
            c == '"' -> out.append("\\\"")
            c == '\\' -> out.append("\\\\")
            c == '\n' -> out.append("\\n")
            c == '\r' -> out.append("\\r")
            c == '\t' -> out.append("\\t")
            c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> out.append(c)
        }
        out.append('"')
    }
}
