package spellbook

/**
 * What a keyword's spec looks like: its fields, their types, which are required and which accept expressions.
 *
 * Shapes describe keywords for people and tools: [Schema] turns them into a JSON Schema, and [Reference] into
 * documentation. They don't affect evaluation: a keyword checks its own spec, and limits here only let a schema catch, before
 * content ships, a literal that would always fail.
 */
public sealed class Shape {

    /** Any value. */
    public data object Anything : Shape()
    public data object Bool : Shape()
    /** A whole number, at least [minimum] and at most [maximum] where given. */
    public data class Integer(val minimum: Long? = null, val maximum: Long? = null) : Shape() {
        init {
            require(minimum == null || maximum == null || minimum <= maximum) { "Minimum $minimum is more than maximum $maximum" }
        }
    }
    public data object Number : Shape()
    public data object Text : Shape()

    /** A date: an ISO 8601 string, or a number of seconds since the Unix epoch (1970-01-01). */
    public data object Date : Shape()

    /** One of a fixed set of strings. */
    public data class Choice(val values: List<String>) : Shape()

    /**
     * A list of [element], with at least [minItems] of them. When [computed] is true, each element may be an
     * expression, as when a keyword reads the list with [Context.list].
     */
    public data class ListOf(val element: Shape, val computed: Boolean = true, val minItems: Int = 0) : Shape()

    /** A map with any keys, whose values are [element]; each may be an expression when [computed] is true. */
    public data class MapOf(val element: Shape, val computed: Boolean = true) : Shape()

    /** A map with named [fields] and no others. */
    public data class Fields(val fields: List<Field>) : Shape() {
        public constructor(vararg fields: Field) : this(fields.toList())
    }

    /** Exactly one of [options]. */
    public data class OneOf(val options: List<Shape>) : Shape() {
        public constructor(vararg options: Shape) : this(options.toList())
    }

    public companion object {
        /** A key path: string keys into maps and integer indices into lists. */
        public fun keyPath(computed: Boolean = true): Shape = ListOf(OneOf(Text, index), computed)

        /** An index into a list. */
        public val index: Integer = Integer(minimum = 0)
    }
}

/**
 * A field of a [Shape.Fields]. When [computed] is true, the field may be an expression (with a `default`) as well as
 * a literal of its [shape], which is how keywords read fields with the [Context] readers.
 */
public data class Field(
    val name: String,
    val shape: Shape,
    val required: Boolean,
    val description: String,
    val computed: Boolean = true,
)

/** A required field. */
public fun required(name: String, shape: Shape, description: String, computed: Boolean = true): Field =
    Field(name, shape, required = true, description = description, computed = computed)

/** An optional field. */
public fun optional(name: String, shape: Shape, description: String, computed: Boolean = true): Field =
    Field(name, shape, required = false, description = description, computed = computed)

/**
 * A keyword's description and the [shape] of its spec. When [computed] is true, the whole spec may itself be an
 * expression.
 */
public data class Signature(val description: String, val shape: Shape, val computed: Boolean = false)

/** A [Keyword] that describes itself with a [Signature]. */
public fun keyword(signature: Signature, compute: Context.(spec: Any?) -> Any?): Keyword = object : Keyword {
    override val signature: Signature = signature
    override fun Context.compute(spec: Any?): Any? = compute(this, spec)
}
