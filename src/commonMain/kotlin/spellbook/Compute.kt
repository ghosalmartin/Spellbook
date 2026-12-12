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
 * trees: maps with string keys, lists, strings, booleans, numbers, `null`, and [kotlin.time.Instant] for dates.
 *
 * Evaluation is synchronous and pure. A keyword whose value hasn't arrived yet fails as [Context.loading], so that a
 * layer above can compute again when it has.
 */
public class Compute(public val keywords: Map<String, Keyword> = standard) {

    /** Computes [value]. */
    public fun compute(value: Any?): Any? = Context(this).outermost(value)

    /** Computes [value] with [element] as the current element (the one [Keywords.item] reads). */
    public fun compute(value: Any?, element: Any?): Any? = Context(this).with(element).outermost(value)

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
 *
 * When [loading] is true, nothing is wrong yet: some value the expression needs hasn't arrived, and computing again
 * once it has may succeed.
 */
public class ComputeException internal constructor(
    /** What went wrong, without the path. */
    public val reason: String,
    /** Where the failure happened: field and keyword names as strings, list indices as ints. */
    public val path: List<Any>,
    /** Whether the expression is waiting for a value rather than wrong. */
    public val loading: Boolean,
    cause: Throwable?,
) : StacklessException(null, cause) {

    override val message: String
        get() = if (path.isEmpty()) reason else "${path.joinToString("") { if (it is Int) "[$it]" else ".$it" }.removePrefix(".")}: $reason"
}

/**
 * The base of [ComputeException], which skips recording a stack trace on the JVM: the path says where a failure
 * happened, and the trace would only show the engine.
 */
public expect abstract class StacklessException(message: String?, cause: Throwable?) : Exception

/**
 * A failure. Failing is ordinary control flow (`either` tries branches, `default` replaces failures, `exists` asks
 * whether a value fails), so it has to be cheap, and throwing is not: unwinding costs microseconds a frame on native
 * targets, and every new exception records a stack trace there. So inside the engine a failure is this one object,
 * returned in place of a value, and what failed and where is kept in the [Evaluation]. Public readers throw it, so
 * that a keyword's code stays simple, and the keyword's boundary turns that back into a returned value, so a throw
 * never travels further than one keyword. It carries nothing, so threads can share it.
 */
@PublishedApi internal object Failed : StacklessException(null, null)

/** How deeply expressions may nest before evaluation gives up, rather than overflowing the stack. */
public const val MAX_DEPTH: Int = 256

/** State shared by everything one call to [Compute.compute] evaluates. Never shared between threads. */
@PublishedApi internal class Evaluation {
    var depth = 0
    private var regexes: HashMap<String, Regex>? = null

    // The latest failure. Its reason is only worked out if someone reads it.
    private var reason: String? = null
    private var explain: (() -> String)? = null
    private var cause: Throwable? = null
    var loading = false
        private set

    /** Where the latest failure happened, innermost first, filled in as it travels out. */
    val path = ArrayList<Any>(16)

    fun regex(pattern: String): Regex {
        val cache = regexes ?: HashMap<String, Regex>().also { regexes = it }
        return cache.getOrPut(pattern) { Regex(pattern) }
    }

    /** Records a new failure and returns [Failed], to be returned or thrown. */
    fun failed(reason: String?, explain: (() -> String)?, cause: Throwable? = null, loading: Boolean = false): Failed {
        this.reason = reason
        this.explain = explain
        this.cause = cause
        this.loading = loading
        path.clear()
        return Failed
    }

    /** Records a failure because of [e], thrown by something other than the engine, such as a bad regular expression. */
    fun failedBecause(e: Throwable): Failed {
        if (e is ComputeException) {
            // A failure from a nested engine keeps its reason and path.
            failed(e.reason, null, e, e.loading)
            e.path.asReversed().forEach { path += it }
            return Failed
        }
        return failed(e.message ?: e::class.simpleName ?: "Failed", null, e)
    }

    /** The latest failure again, at the same place, with [prefix] before its reason. */
    fun restated(prefix: String): Failed {
        val inner = reason
        val innerExplain = explain
        reason = null
        explain = { prefix + (inner ?: innerExplain!!()) }
        return Failed
    }

    /** Adds [segment] to the latest failure's path and returns [Failed]. */
    fun within(segment: Any): Failed {
        path += segment
        return Failed
    }

    /** The latest failure as an exception, for the caller. */
    fun exception(): ComputeException =
        ComputeException(reason ?: explain!!().also { reason = it }, path.asReversed().toList(), loading, cause)
}

/**
 * What a [Keyword] computes in: the engine and the current element.
 *
 * Keywords read their spec's fields by name, `bool(spec, "if")`, so that a failure can say which field it came from.
 * Each reader computes the field (any field may be an expression), falls back to its `default` if that fails, and
 * converts the result. A list reader also computes each element, so a list may mix literals and expressions. A
 * missing field is a failure unless the reader is given a fallback, as in `bool(spec, "reversed", false)`.
 *
 * A keyword fails with [fail], or [loading] when a value it needs hasn't arrived, and recovers from a failure with
 * [orElse]. Don't catch exceptions around readers: failures travel with an internal signal, not a [ComputeException].
 */
public class Context internal constructor(
    public val engine: Compute,
    /** The current element, which `item` reads; meaningful only when [hasElement]. */
    public val element: Any?,
    /** Whether there is a current element. It may be null. */
    public val hasElement: Boolean,
    @PublishedApi internal val evaluation: Evaluation,
) {

    internal constructor(engine: Compute) : this(engine, null, false, Evaluation())

    /** This context with [element] as the current element. */
    public fun with(element: Any?): Context = Context(engine, element, true, evaluation)

    /** This context with no current element, for a value that shouldn't see the element, such as one stored elsewhere. */
    public fun withoutElement(): Context = if (hasElement) Context(engine, null, false, evaluation) else this

    /** Whether a keyword's spec has the field [name]. */
    public fun Any?.has(name: String): Boolean = (this as? Map<*, *>)?.containsKey(name) == true

    /** [pattern] compiled once per evaluation. */
    public fun regex(pattern: String): Regex = evaluation.regex(pattern)

    // Failing and recovering.

    /** Fails, so that the expression's `default` applies, or the failure reaches the caller. */
    public fun fail(reason: String): Nothing = throw evaluation.failed(reason, null)

    /**
     * Fails with a reason that is only worked out if it is read, which saves building it when a `default` applies.
     * It may be read after the keyword has returned, so it must not read anything that changes after the failure.
     */
    public fun fail(reason: () -> String): Nothing = throw evaluation.failed(null, reason)

    /**
     * Fails because a value isn't available yet, such as data still on its way. A `default` applies, as it does to a
     * failure, so content can show a placeholder; but `exists`, `count` and `either` don't decide anything on a value
     * that is loading, and pass it on. A caller sees [ComputeException.loading].
     */
    public fun loading(what: String): Nothing = throw evaluation.failed(what, null, loading = true)

    /** Computes [read], or [otherwise] if it fails. A value that is loading isn't a failure here, and is passed on. */
    public inline fun <T> orElse(read: Context.() -> T, otherwise: Context.() -> T): T = try {
        read()
    } catch (e: Failed) {
        if (evaluation.loading) throw e
        otherwise()
    }

    /** Computes [read], adding [segment] to the path of any failure. */
    public inline fun <T> within(segment: Any, read: Context.() -> T): T = try {
        read()
    } catch (e: Failed) {
        throw evaluation.within(segment)
    } catch (e: Exception) {
        evaluation.failedBecause(e)
        throw evaluation.within(segment)
    }

    // Inside the engine: failures are returned, as Failed, rather than thrown.

    /** Records a failure and returns [Failed], for a keyword to return. */
    internal fun failed(reason: () -> String): Failed = evaluation.failed(null, reason)

    internal fun failedLoading(): Boolean = evaluation.loading

    /**
     * Computes [spec] and converts it, falling back to its `default` if either fails, and that default's, and so on.
     * Returns [Failed] when there's no default left.
     */
    internal inline fun attempt(spec: Any?, convert: (Any?) -> Any?): Any? {
        var current = spec
        var defaults = 0
        while (true) {
            var value = evaluate(current)
            if (value !== Failed) value = convert(value)
            if (value !== Failed) return value
            val map = current as? Map<*, *>
            if (map == null || Compute.RETURNS !in map || Compute.DEFAULT !in map) {
                repeat(defaults) { evaluation.path += Compute.DEFAULT }
                return Failed
            }
            current = map[Compute.DEFAULT]
            defaults++
        }
    }

    /** The field [name] of [spec], computed and converted as [attempt] does, or [Failed]. */
    internal inline fun attempt(spec: Any?, name: String, convert: (Any?) -> Any?): Any? {
        val map = spec as? Map<*, *> ?: return failed { "Expected a map with $name but got ${spec.describe()}" }
        if (name !in map) return evaluation.failed(null, { "Missing $name" }).also { evaluation.path += name }
        val value = attempt(map[name], convert)
        if (value === Failed) evaluation.path += name
        return value
    }

    internal fun attempt(spec: Any?): Any? = attempt(spec) { it }

    internal fun attempt(spec: Any?, name: String): Any? = attempt(spec, name) { it }

    internal fun toBool(value: Any?): Any? = value as? Boolean ?: failed { "Expected a boolean but got ${value.describe()}" }

    // Values, unnamed: an element of a list, or a whole spec.

    /** Computes a value of any type. Literals are returned as they are, without looking inside them. */
    public fun value(spec: Any?): Any? = attempt(spec).orThrow()

    public fun bool(spec: Any?): Boolean = attempt(spec) { toBool(it) }.orThrow() as Boolean

    public fun int(spec: Any?): Int = attempt(spec) { it.toIntOrNull() ?: failed { "Expected an integer but got ${it.describe()}" } }.orThrow() as Int

    public fun double(spec: Any?): Double = attempt(spec) { (it as? Number)?.toDouble() ?: failed { "Expected a number but got ${it.describe()}" } }.orThrow() as Double

    public fun string(spec: Any?): String = attempt(spec) { it as? String ?: failed { "Expected a string but got ${it.describe()}" } }.orThrow() as String

    public fun instant(spec: Any?): kotlin.time.Instant = attempt(spec) { it.toInstantOrNull() ?: failed { "Expected a date but got ${it.describe()}" } }.orThrow() as kotlin.time.Instant

    /** Computes a map. Its values are not computed. */
    public fun map(spec: Any?): Map<String, Any?> = attempt(spec) { it.asMap() ?: failed { "Expected a map but got ${it.describe()}" } }.orThrow().asMap()!!

    /** Computes a list, but not its elements: compute those as they are needed, so that a keyword can stop early. */
    public fun elements(spec: Any?): List<Any?> = attempt(spec) { it as? List<*> ?: failed { "Expected a list but got ${it.describe()}" } }.orThrow() as List<Any?>

    /** Computes a list, then each element with [element]. */
    public fun <T> list(spec: Any?, element: Context.(Any?) -> T): List<T> {
        val list = elements(spec)
        val out = ArrayList<T>(list.size)
        for (i in list.indices) out += within(i) { element(list[i]) }
        return out
    }

    /** Computes a list whose elements are values of any type. */
    public fun list(spec: Any?): List<Any?> {
        val list = elements(spec)
        val out = ArrayList<Any?>(list.size)
        for (i in list.indices) {
            val value = attempt(list[i])
            if (value === Failed) throw evaluation.within(i)
            out += value
        }
        return out
    }

    // Fields, by name. A missing field fails, unless there's a fallback.

    /** Reads the field [name] of [spec] with [read], adding [name] to the path of any failure. */
    public inline fun <T> field(spec: Any?, name: String, read: Context.(Any?) -> T): T {
        val map = spec as? Map<*, *> ?: throw evaluation.failed(null, { "Expected a map with $name but got ${spec.describe()}" })
        if (name !in map) throw evaluation.failed(null, { "Missing $name" }).also { evaluation.path += name }
        return within(name) { read(map[name]) }
    }

    public fun value(spec: Any?, name: String): Any? = attempt(spec, name).orThrow()
    public fun bool(spec: Any?, name: String): Boolean = attempt(spec, name) { toBool(it) }.orThrow() as Boolean
    public fun int(spec: Any?, name: String): Int = field(spec, name) { int(it) }
    public fun double(spec: Any?, name: String): Double = field(spec, name) { double(it) }
    public fun string(spec: Any?, name: String): String = field(spec, name) { string(it) }
    public fun instant(spec: Any?, name: String): kotlin.time.Instant = field(spec, name) { instant(it) }
    public fun map(spec: Any?, name: String): Map<String, Any?> = field(spec, name) { map(it) }
    public fun elements(spec: Any?, name: String): List<Any?> = field(spec, name) { elements(it) }
    public fun list(spec: Any?, name: String): List<Any?> = field(spec, name) { list(it) }
    public fun <T> list(spec: Any?, name: String, element: Context.(Any?) -> T): List<T> = field(spec, name) { list(it, element) }

    public fun bool(spec: Any?, name: String, otherwise: Boolean): Boolean = if (spec.has(name)) bool(spec, name) else otherwise
    public fun int(spec: Any?, name: String, otherwise: Int): Int = if (spec.has(name)) int(spec, name) else otherwise

    @PublishedApi internal fun Any?.orThrow(): Any? = if (this === Failed) throw Failed else this

    /** Computes the whole of [value], turning a failure into a [ComputeException]. */
    internal fun outermost(value: Any?): Any? {
        val result = attempt(value)
        if (result === Failed) throw evaluation.exception()
        return result
    }

    /** Computes [spec] if it is an expression, or returns it as it is. A failure is returned as [Failed]. */
    internal fun evaluate(spec: Any?): Any? {
        val map = spec as? Map<*, *> ?: return spec
        if (Compute.RETURNS !in map) return spec
        val returns = map[Compute.RETURNS] as? Map<*, *> ?: return failed { "Expected ${Compute.RETURNS} to be a map but got ${map[Compute.RETURNS].describe()}" }
        val name = returns.keys.singleOrNull() as? String ?: return failed { "Expected one and only one keyword but got ${returns.keys}" }
        val keyword = engine.keywords[name] ?: return failed { "Unknown keyword '$name'" }
        if (evaluation.depth >= MAX_DEPTH) return failed { "Expressions nest more than $MAX_DEPTH deep" }
        evaluation.depth++
        val value = try {
            with(keyword) { compute(returns[name]) }
        } catch (e: Failed) {
            Failed
        } catch (e: Exception) {
            evaluation.failedBecause(e)
        } finally {
            evaluation.depth--
        }
        return if (value === Failed) evaluation.within(name) else value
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
