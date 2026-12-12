package spellbook

/** Markdown documentation for keywords, generated from their [Signature]s. */
public object Reference {

    /** A section per keyword, alphabetically: what it computes, then its fields. */
    public fun markdown(keywords: Map<String, Keyword> = Compute.standard): String = buildString {
        for (name in keywords.keys.sorted()) {
            val signature = keywords.getValue(name).signature
            append("### `").append(name).append("`\n\n")
            if (signature == null) {
                append("No description.\n\n")
                continue
            }
            append(signature.description).append("\n\n")
            spec(signature.shape, signature.computed)
        }
    }.trimEnd() + "\n"

    private fun StringBuilder.spec(shape: Shape, computed: Boolean) {
        when (shape) {
            is Shape.Fields -> fields(shape)
            is Shape.OneOf -> if (shape.options.all { it is Shape.Fields }) {
                append("One of:\n\n")
                for (option in shape.options) fields(option as Shape.Fields)
            } else {
                append("Spec: ").append(type(shape)).append(".\n\n")
            }
            else -> append("Spec: ").append(type(shape)).append(if (computed) ", or an expression" else "").append(".\n\n")
        }
    }

    private fun StringBuilder.fields(shape: Shape.Fields) {
        append("| Field | Type | Required | Expression | Description |\n|---|---|---|---|---|\n")
        rows(shape, "")
        append('\n')
    }

    /** A row per field, then rows for the fields of a nested map, named with dots, as in `into.counts`. */
    private fun StringBuilder.rows(shape: Shape.Fields, prefix: String) {
        for (field in shape.fields) {
            append("| `").append(prefix).append(field.name).append("` | ")
            append(type(field.shape).replace("|", "\\|"))
            append(" | ").append(if (field.required) "yes" else "no")
            append(" | ").append(if (field.computed) "yes" else "no")
            append(" | ").append(field.description.replace("|", "\\|"))
            append(" |\n")
            val nested = field.shape
            if (nested is Shape.Fields) rows(nested, "$prefix${field.name}.")
            if (nested is Shape.OneOf) nested.options.filterIsInstance<Shape.Fields>().forEach { rows(it, "$prefix${field.name}.") }
            if (nested is Shape.ListOf && nested.element is Shape.Fields) rows(nested.element, "$prefix${field.name}[].")
        }
    }

    private fun type(shape: Shape): String = when (shape) {
        Shape.Anything -> "any"
        Shape.Bool -> "boolean"
        is Shape.Integer -> when {
            shape.minimum != null && shape.maximum != null -> "integer from ${shape.minimum} to ${shape.maximum}"
            shape.minimum != null -> "integer ≥ ${shape.minimum}"
            shape.maximum != null -> "integer ≤ ${shape.maximum}"
            else -> "integer"
        }
        Shape.Number -> "number"
        Shape.Text -> "string"
        Shape.Date -> "date"
        is Shape.Choice -> shape.values.joinToString(" or ") { "`$it`" }
        is Shape.ListOf -> (if (shape.element == Shape.OneOf(Shape.Text, Shape.index)) "key path" else "list of ${type(shape.element)}") +
            if (shape.minItems > 0) ", at least ${shape.minItems}" else ""
        is Shape.OneOf -> shape.options.joinToString(" or ") { option ->
            if (option is Shape.Fields) "{" + option.fields.joinToString(", ") { it.name } + "}" else type(option)
        }
        is Shape.Fields -> "{" + shape.fields.joinToString(", ") { if (it.required) it.name else "${it.name}?" } + "}"
        is Shape.MapOf -> "map of ${type(shape.element)}"
    }
}
