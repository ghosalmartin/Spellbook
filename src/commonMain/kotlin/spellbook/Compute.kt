package spellbook

/**
 * Evaluates `{returns}` expressions in untyped data.
 *
 * A value is either a literal or an expression:
 * ```json
 * { "{returns}": { "yes": { "if": [true, true] } }, "default": false }
 * ```
 * An expression names exactly one keyword. Each keyword is looked up in [keywords], so callers can add their own
 * (`Compute(Compute.standard + ("greet" to greet))`). If the expression fails for any reason, its `default` is
 * computed in its place, and only when there is no `default` does the failure reach the caller, as a
 * [ComputeException] that says where in the expression it happened.
 *
 * Every field of a keyword's spec may itself be an expression, so expressions nest. Values are untyped JSON-like
 * trees: maps with string keys, lists, strings, booleans, numbers, `null`, and [kotlinx.datetime.Instant] for dates.
 *
 * Evaluation is synchronous and pure. Anything that has to wait for data, such as reading another route, belongs
 * in a layer above that resolves it before computing.
 */
public class Compute(public val keywords: Map<String, Keyword> = standard) {

    /** Computes [value]. */
    public fun compute(value: Any?): Any? = Context(this).value(value)

    /** Computes [value] with [element] as the current element (the one [Keywords.item] reads). */
    public fun compute(value: Any?, element: Any?): Any? = Context(this).with(element).value(value)

    public companion object {
        public const val RETURNS: String = "{returns}"
        public const val DEFAULT: String = "default"

        /** The standard keywords: logic, values and reshaping, all synchronous. */
        public val standard: Map<String, Keyword> get() = Keywords.standard
    }
}

/** A `{returns}` keyword: turns its [spec] into a value, reading any fields it needs through the [Context]. */
public fun interface Keyword {
    public fun Context.compute(spec: Any?): Any?

    /** What this keyword's spec looks like, for schemas and documentation, or null if it doesn't say. */
    public val signature: Signature? get() = null
}

/**
 * Thrown when an expression has no value and no `default` to fall back on.
 *
 * [path] says where: keyword and field names, and list indices, from the outermost expression in. The message
 * starts with it, as in `yes.if[0].comparison.less.first_operand: Expected a number but got "abc"`, so whoever
 * wrote the expression, person or model, can go straight to the part to fix.
 */
public class ComputeException private constructor(
    private var why: String?,
    private val explain: (() -> String)?,
    cause: Throwable?,
    segments: List<Any>,
) : StacklessException(null, cause) {

    @PublishedApi internal constructor(reason: String, cause: Throwable? = null) : this(reason, null, cause, emptyList())

    // Failing is ordinary control flow, so the reason is only worked out if someone reads it.
    internal constructor(explain: () -> String) : this(null, explain, null, emptyList())

    // Filled in innermost first, while the failure travels out through the expression.
    private val segments = ArrayList<Any>(segments.size + 8).apply { addAll(segments) }

    /** What went wrong, without the path. */
    public val reason: String get() = why ?: explain!!().also { why = it }

    /** Where the failure happened: field and keyword names as strings, list indices as ints. */
    public val path: List<Any> get() = segments.asReversed()

    override val message: String
        get() = if (segments.isEmpty()) reason else "${path.joinToString("") { if (it is Int) "[$it]" else ".$it" }.removePrefix(".")}: $reason"

    @PublishedApi internal fun within(segment: Any): ComputeException = apply { segments += segment }

    /** A failure at the same place as this one, with a new [reason] that wraps this one. */
    internal fun restated(reason: String): ComputeException = ComputeException(reason, null, this, segments)
}

/**
 * The base of [ComputeException]. Failing is ordinary control flow here (`either` tries branches until one works,
 * `default` replaces a failure), so on the JVM it skips recording a stack trace, which costs more than the
 * evaluation itself.
 */
public expect abstract class StacklessException(message: String?, cause: Throwable?) : Exception

internal fun fail(message: String): Nothing = throw ComputeException(message)

/** Fails with a reason that is only built if it is read. */
internal fun fail(message: () -> String): Nothing = throw ComputeException(message)

/** How deeply expressions may nest before evaluation gives up, rather than overflowing the stack. */
public const val MAX_DEPTH: Int = 256

/** State shared by everything one call to [Compute.compute] evaluates. Never shared between threads. */
internal class Evaluation {
    var depth = 0
    private var regexes: HashMap<String, Regex>? = null

    fun regex(pattern: String): Regex {
        val cache = regexes ?: HashMap<String, Regex>().also { regexes = it }
        return cache.getOrPut(pattern) { Regex(pattern) }
    }
}

/**
 * What a [Keyword] computes in: the engine and the current element.
 *
 * Keywords read their spec's fields by name, `bool(spec, "if")`, so that a failure can say which field it came from.
 * Each reader computes the field (any field may be an expression), falls back to its `default` if that fails, and
 * converts the result. A list reader also computes each element, so a list may mix literals and expressions. A
 * missing field is a failure unless the reader is given a fallback, as in `bool(spec, "reversed", false)`.
 */
public class Context internal constructor(
    public val engine: Compute,
    /** The current element, which `item` reads; meaningful only when [hasElement]. */
    public val element: Any?,
    /** Whether there is a current element. It may be null. */
    public val hasElement: Boolean,
    internal val evaluation: Evaluation,
) {

    internal constructor(engine: Compute) : this(engine, null, false, Evaluation())

    /** This context with [element] as the current element. */
    public fun with(element: Any?): Context = Context(engine, element, true, evaluation)

    /** Whether a keyword's spec has the field [name]. */
    public fun Any?.has(name: String): Boolean = (this as? Map<*, *>)?.containsKey(name) == true

    /** [pattern] compiled once per evaluation. */
    public fun regex(pattern: String): Regex = evaluation.regex(pattern)

    // Values, unnamed: an element of a list, or a whole spec.

    /** Computes a value of any type. Literals are returned as they are, without looking inside them. */
    public fun value(spec: Any?): Any? = computed(spec) { it }

    public fun bool(spec: Any?): Boolean = computed(spec) { it as? Boolean ?: fail { "Expected a boolean but got ${it.describe()}" } }

    public fun int(spec: Any?): Int = computed(spec) { it.toIntOrNull() ?: fail { "Expected an integer but got ${it.describe()}" } }

    public fun double(spec: Any?): Double = computed(spec) { (it as? Number)?.toDouble() ?: fail { "Expected a number but got ${it.describe()}" } }

    public fun string(spec: Any?): String = computed(spec) { it as? String ?: fail { "Expected a string but got ${it.describe()}" } }

    public fun instant(spec: Any?): kotlinx.datetime.Instant = computed(spec) { it.toInstantOrNull() ?: fail { "Expected a date but got ${it.describe()}" } }

    /** Computes a map. Its values are not computed. */
    public fun map(spec: Any?): Map<String, Any?> = computed(spec) { it.asMap() ?: fail { "Expected a map but got ${it.describe()}" } }

    /** Computes a list, but not its elements: compute those as they are needed, so that a keyword can stop early. */
    public fun elements(spec: Any?): List<Any?> = computed(spec) { it as? List<*> ?: fail { "Expected a list but got ${it.describe()}" } }

    /** Computes a list, then each element with [element]. */
    public fun <T> list(spec: Any?, element: Context.(Any?) -> T): List<T> {
        val list = elements(spec)
        val out = ArrayList<T>(list.size)
        for (i in list.indices) out += try { element(list[i]) } catch (e: ComputeException) { throw e.within(i) }
        return out
    }

    /** Computes a list whose elements are values of any type. */
    public fun list(spec: Any?): List<Any?> = list(spec) { value(it) }

    // Fields, by name. A missing field fails, unless there's a fallback.

    /** Reads the field [name] of [spec] with [read], adding [name] to the path of any failure. */
    public inline fun <T> field(spec: Any?, name: String, read: Context.(Any?) -> T): T {
        val map = spec as? Map<*, *> ?: throw ComputeException("Expected a map with $name but got ${spec.describe()}")
        if (name !in map) throw ComputeException("Missing $name").within(name)
        return try {
            read(map[name])
        } catch (e: ComputeException) {
            throw e.within(name)
        } catch (e: Exception) {
            // Something else thrown while reading, such as a bad regular expression, fails like any other.
            throw ComputeException(e.message ?: e::class.simpleName ?: "Failed", e).within(name)
        }
    }

    public fun value(spec: Any?, name: String): Any? = field(spec, name) { value(it) }
    public fun bool(spec: Any?, name: String): Boolean = field(spec, name) { bool(it) }
    public fun int(spec: Any?, name: String): Int = field(spec, name) { int(it) }
    public fun double(spec: Any?, name: String): Double = field(spec, name) { double(it) }
    public fun string(spec: Any?, name: String): String = field(spec, name) { string(it) }
    public fun instant(spec: Any?, name: String): kotlinx.datetime.Instant = field(spec, name) { instant(it) }
    public fun map(spec: Any?, name: String): Map<String, Any?> = field(spec, name) { map(it) }
    public fun elements(spec: Any?, name: String): List<Any?> = field(spec, name) { elements(it) }
    public fun list(spec: Any?, name: String): List<Any?> = field(spec, name) { list(it) }
    public fun <T> list(spec: Any?, name: String, element: Context.(Any?) -> T): List<T> = field(spec, name) { list(it, element) }

    public fun bool(spec: Any?, name: String, otherwise: Boolean): Boolean = if (spec.has(name)) bool(spec, name) else otherwise
    public fun int(spec: Any?, name: String, otherwise: Int): Int = if (spec.has(name)) int(spec, name) else otherwise

    private fun <T> computed(spec: Any?, convert: (Any?) -> T): T = try {
        convert(evaluate(spec))
    } catch (e: ComputeException) {
        val default = (spec as? Map<*, *>)?.takeIf { Compute.RETURNS in it && Compute.DEFAULT in it } ?: throw e
        // The default is itself a computed value, so it may be an expression with its own default.
        try { computed(default[Compute.DEFAULT], convert) } catch (d: ComputeException) { throw d.within(Compute.DEFAULT) }
    }

    private fun evaluate(spec: Any?): Any? {
        val map = spec as? Map<*, *> ?: return spec
        if (Compute.RETURNS !in map) return spec
        val returns = map[Compute.RETURNS] as? Map<*, *> ?: fail { "Expected ${Compute.RETURNS} to be a map but got ${map[Compute.RETURNS].describe()}" }
        val name = returns.keys.singleOrNull() as? String ?: fail { "Expected one and only one keyword but got ${returns.keys}" }
        val keyword = engine.keywords[name] ?: fail { "Unknown keyword '$name'" }
        if (evaluation.depth >= MAX_DEPTH) fail("Expressions nest more than $MAX_DEPTH deep")
        evaluation.depth++
        return try {
            with(keyword) { compute(returns[name]) }
        } catch (e: ComputeException) {
            throw e.within(name)
        } catch (e: Exception) {
            // A keyword that throws something else, such as a bad regular expression, fails like any other.
            throw ComputeException(e.message ?: e::class.simpleName ?: "Failed", e).within(name)
        } finally {
            evaluation.depth--
        }
    }
}

/** The field [key] of a spec, or null when the spec isn't a map or has no such field. */
internal fun Any?.field(key: String): Any? = asMap()?.get(key)

internal fun Any?.has(key: String): Boolean = (this as? Map<*, *>)?.containsKey(key) == true

// Keys aren't checked, because that would cost a scan of the map on every field read: a key that isn't a string
// is simply never found.
@Suppress("UNCHECKED_CAST")
internal fun Any?.asMap(): Map<String, Any?>? = this as? Map<String, Any?>

/** A short description for error messages, which never prints a whole collection. */
@PublishedApi
internal fun Any?.describe(): String = when (this) {
    null -> "null"
    is List<*> -> "a list of $size"
    is Map<*, *> -> "a map with keys ${keys.take(5)}${if (size > 5) "…" else ""}"
    is String -> if (length > 40) "\"${take(40)}…\"" else "\"$this\""
    else -> "$this (${this::class.simpleName})"
}

internal fun Any?.toIntOrNull(): Int? = when (this) {
    is Int -> this
    is Long -> if (this in Int.MIN_VALUE..Int.MAX_VALUE) toInt() else null
    is Short -> toInt()
    is Byte -> toInt()
    is Double -> if (this % 1.0 == 0.0 && this in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) toInt() else null
    is Float -> if (this % 1f == 0f && this in Int.MIN_VALUE.toFloat()..Int.MAX_VALUE.toFloat()) toInt() else null
    else -> null
}
