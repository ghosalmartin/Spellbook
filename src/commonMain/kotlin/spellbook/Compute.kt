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
 * Evaluation is synchronous, and pure except for the keywords that read the clock or draw at random when they are
 * computed (`date`'s `now`, `math`'s `random` and `string`'s `uuid`), which don't compute again by themselves. A
 * keyword whose value hasn't arrived yet fails as [Context.loading], so that a layer above can compute again when it
 * has.
 */
public class Compute(public val keywords: Map<String, Keyword> = standard) {

    /** Computes [value]. */
    public fun compute(value: Any?): Any? = Context(this).outermost(value)

    /** Computes [value] with [element] as the current element (the one [Keywords.item] reads). */
    public fun compute(value: Any?, element: Any?): Any? = Context(this).with(element).outermost(value)

    // The regular expressions content has used, kept between evaluations: compiling one costs many times what
    // matching it does. The map is never changed, only replaced, so any thread may read it.
    @OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
    private val regexes = kotlin.concurrent.atomics.AtomicReference<Map<String, Regex>>(emptyMap())

    /** [pattern] compiled, or as it was compiled before. At most [MAX_REGEXES] are kept, and none too long to match. */
    @OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
    internal fun regex(pattern: String): Regex {
        val kept = regexes.load()
        kept[pattern]?.let { return it }
        val regex = Regex(pattern)
        // The oldest makes way for a new one, so that one pattern too many doesn't cost compiling all of them again.
        if (pattern.length <= MAX_REGEX_LENGTH) regexes.store((if (kept.size >= MAX_REGEXES) kept - kept.keys.first() else kept) + (pattern to regex))
        return regex
    }

    public companion object {
        public const val RETURNS: String = "{returns}"
        public const val DEFAULT: String = "default"

        /** The standard keywords: logic, values, arithmetic, text and reshaping, all synchronous. */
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
 * A failure, returned in place of a value. Failing is ordinary control flow (`either` tries branches, `default`
 * replaces failures, `exists` asks whether a value fails), so it has to be cheap, and throwing is not: unwinding costs
 * microseconds a frame on native targets, and every new exception records a stack trace there. So inside the engine
 * a failure is this marker, returned, and what failed and where is kept in the [Evaluation]. It is never thrown.
 */
@PublishedApi internal object Failed

/**
 * What public readers throw when what they read fails, so that a keyword's code stays simple; the keyword's boundary
 * catches it and returns [Failed], so a throw never travels further than one keyword. It is a [Throwable] but not an
 * [Exception], so that a keyword's own `catch (e: Exception)` doesn't swallow a failure by accident. Each
 * [Evaluation] makes its own, the first time it throws, so nothing mutable is shared between threads.
 */
@PublishedApi internal expect class Unwind() : Throwable

/** How deeply expressions may nest before evaluation gives up, rather than overflowing the stack. */
public const val MAX_DEPTH: Int = 256

/** The longest regular expression `comparison`'s `matching` and `string`'s `replace` compile. */
internal const val MAX_REGEX_LENGTH: Int = 1_000

/** The most regular expressions a [Compute] keeps compiled, so that content with endless patterns can't fill memory. */
internal const val MAX_REGEXES: Int = 128

/**
 * The longest string a regular expression is matched against. Matching recurses, on some patterns once for every
 * character, so a long string can overflow the stack, and backtracking can take time out of all proportion to it.
 */
internal const val MAX_REGEX_INPUT: Int = 10_000

/**
 * Whether this is the platform's error for an overflowing stack, which a keyword's boundary turns into a failure so
 * that its `default` applies, rather than letting it escape every `catch (e: Exception)` above.
 */
internal expect fun Throwable.isStackOverflow(): Boolean

/** A failure kept, to fail with again later or to read: where it happened, why, and whether it is loading. */
internal class Snapshot(
    val reason: String?,
    val explain: (() -> String)?,
    val cause: Throwable?,
    val loading: Boolean,
    /** Innermost first, as [Evaluation.path]. */
    val path: List<Any>,
) {
    fun reason(): String = reason ?: explain!!()
}

/** State shared by everything one call to [Compute.compute] evaluates. Never shared between threads. */
@PublishedApi internal class Evaluation {
    var depth = 0
    private var regexes: HashMap<String, Regex>? = null
    private var signal: Unwind? = null

    // The latest failure. Its reason is only worked out if someone reads it.
    private var reason: String? = null
    private var explain: (() -> String)? = null
    private var cause: Throwable? = null
    var loading = false
        private set

    /** Where the latest failure happened, innermost first, filled in as it travels out. */
    val path = ArrayList<Any>(16)

    /** What to throw to unwind out of a keyword after a failure. */
    val unwind: Unwind get() = signal ?: Unwind().also { signal = it }

    fun regex(pattern: String, engine: Compute): Regex {
        val cache = regexes ?: HashMap<String, Regex>().also { regexes = it }
        return cache.getOrPut(pattern) { engine.regex(pattern) }
    }

    /** Records a new failure and returns [Failed]. */
    fun failed(reason: String?, explain: (() -> String)?, cause: Throwable? = null, loading: Boolean = false): Failed {
        this.reason = reason
        this.explain = explain
        this.cause = cause
        this.loading = loading
        path.clear()
        return Failed
    }

    /** Records a new failure and throws. */
    fun fail(reason: String?, explain: (() -> String)?, loading: Boolean = false): Nothing {
        failed(reason, explain, loading = loading)
        throw unwind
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

    /** The latest failure, kept so that it outlives the next one. */
    fun snapshot(): Snapshot = Snapshot(reason, explain, cause, loading, ArrayList(path))

    /** Makes [snapshot] the latest failure again, and returns [Failed]. */
    fun restore(snapshot: Snapshot): Failed {
        reason = snapshot.reason
        explain = snapshot.explain
        cause = snapshot.cause
        loading = snapshot.loading
        path.clear()
        path.addAll(snapshot.path)
        return Failed
    }

    /** The latest failure as an exception, for the caller. */
    fun exception(): ComputeException =
        ComputeException(reason ?: explain!!().also { reason = it }, path.asReversed().toList(), loading, cause)
}

/**
 * A failure kept by [Context.capture], to fail with again through [Context.fail], as a cache of computed values
 * would. Its [path] is from where it was captured inward.
 */
public class Failure internal constructor(internal val snapshot: Snapshot) {
    public val reason: String get() = snapshot.reason()
    public val path: List<Any> get() = snapshot.path.asReversed()
    public val loading: Boolean get() = snapshot.loading
    override fun toString(): String = "Failure($path: $reason)"
}

/**
 * Notes values that are loading while a keyword carries on through the rest of a list, so that one evaluation finds
 * every value it is waiting for, not just the first. The answer is loading all the same, unless something else fails
 * outright.
 */
internal class Waiting {
    private var first: Snapshot? = null

    /** After a failure: whether it is loading, in which case it is noted and the caller may carry on. */
    fun note(evaluation: Evaluation): Boolean {
        if (!evaluation.loading) return false
        if (first == null) first = evaluation.snapshot()
        return true
    }

    /** The first loading value noted, as the failure, or null if there was none. */
    fun failure(evaluation: Evaluation): Failed? = first?.let { evaluation.restore(it) }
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
 * [orElse] or [capture]. Failures travel as an internal signal, not a [ComputeException], so don't catch [Throwable]
 * (or use `runCatching`) around readers. To compute a sub-expression, use [value] rather than [Compute.compute],
 * which would start a separate evaluation with its own nesting limit.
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

    /** [pattern] compiled once, and kept by the [engine] for the evaluations that follow. */
    public fun regex(pattern: String): Regex = evaluation.regex(pattern, engine)

    /**
     * [pattern] compiled once, to match against [input], failing if either is longer than the most
     * allowed, [MAX_REGEX_LENGTH] and [MAX_REGEX_INPUT].
     */
    internal fun regex(pattern: String, input: String): Regex {
        if (pattern.length > MAX_REGEX_LENGTH) fail { "Expected a regular expression of at most $MAX_REGEX_LENGTH characters but got ${pattern.length}" }
        if (input.length > MAX_REGEX_INPUT) fail { "Expected a string of at most $MAX_REGEX_INPUT characters to match but got ${input.length}" }
        return evaluation.regex(pattern, engine)
    }

    // Failing and recovering.

    /** Fails, so that the expression's `default` applies, or the failure reaches the caller. */
    public fun fail(reason: String): Nothing = evaluation.fail(reason, null)

    /**
     * Fails with a reason that is only worked out if it is read, which saves building it when a `default` applies.
     * It may be read after the keyword has returned, so it must not read anything that changes after the failure.
     */
    public fun fail(reason: () -> String): Nothing = evaluation.fail(null, reason)

    /** Fails again with a [failure] kept by [capture]. */
    public fun fail(failure: Failure): Nothing {
        evaluation.restore(failure.snapshot)
        throw evaluation.unwind
    }

    /**
     * Fails because a value isn't available yet, such as data still on its way. A `default` applies, as it does to a
     * failure, so content can show a placeholder; but `exists`, `count` and `either` don't decide anything on a value
     * that is loading, and pass it on. A caller sees [ComputeException.loading].
     */
    public fun loading(what: String): Nothing = evaluation.fail(what, null, loading = true)

    /** Computes [read], or [otherwise] if it fails. A value that is loading isn't a failure here, and is passed on. */
    public inline fun <T> orElse(read: Context.() -> T, otherwise: Context.() -> T): T = try {
        read()
    } catch (e: Unwind) {
        if (evaluation.loading) throw e
        otherwise()
    }

    /** Computes [read], returning its value, or a [Failure] to fail with later, as a cache would keep either. */
    public fun capture(read: Context.() -> Any?): Any? = try {
        read()
    } catch (e: Unwind) {
        Failure(evaluation.snapshot())
    } catch (e: Exception) {
        evaluation.failedBecause(e)
        Failure(evaluation.snapshot())
    }

    /** Computes [read], adding [segment] to the path of any failure. */
    public inline fun <T> within(segment: Any, read: Context.() -> T): T = try {
        read()
    } catch (e: Unwind) {
        evaluation.within(segment)
        throw e
    } catch (e: Exception) {
        evaluation.failedBecause(e)
        evaluation.within(segment)
        throw evaluation.unwind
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
    private fun toInt(value: Any?): Any? = value.toIntOrNull() ?: failed { "Expected an integer but got ${value.describe()}" }
    private fun toDouble(value: Any?): Any? = (value as? Number)?.toDouble() ?: failed { "Expected a number but got ${value.describe()}" }
    private fun toText(value: Any?): Any? = value as? String ?: failed { "Expected a string but got ${value.describe()}" }
    private fun toInstant(value: Any?): Any? = value.toInstantOrNull() ?: failed { "Expected a date but got ${value.describe()}" }
    private fun toMap(value: Any?): Any? = value.asMap() ?: failed { "Expected a map but got ${value.describe()}" }
    private fun toList(value: Any?): Any? = value as? List<*> ?: failed { "Expected a list but got ${value.describe()}" }

    // Values, unnamed: an element of a list, or a whole spec.

    /** Computes a value of any type. Literals are returned as they are, without looking inside them. */
    public fun value(spec: Any?): Any? = attempt(spec).orThrow()

    public fun bool(spec: Any?): Boolean = attempt(spec) { toBool(it) }.orThrow() as Boolean

    public fun int(spec: Any?): Int = attempt(spec) { toInt(it) }.orThrow() as Int

    public fun double(spec: Any?): Double = attempt(spec) { toDouble(it) }.orThrow() as Double

    public fun string(spec: Any?): String = attempt(spec) { toText(it) }.orThrow() as String

    public fun instant(spec: Any?): kotlin.time.Instant = attempt(spec) { toInstant(it) }.orThrow() as kotlin.time.Instant

    /** Computes a map. Its values are not computed. */
    public fun map(spec: Any?): Map<String, Any?> = attempt(spec) { toMap(it) }.orThrow().asMap()!!

    /** Computes a list, but not its elements: compute those as they are needed, so that a keyword can stop early. */
    @Suppress("UNCHECKED_CAST")
    public fun elements(spec: Any?): List<Any?> = attempt(spec) { toList(it) }.orThrow() as List<Any?>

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
        val waiting = Waiting()
        for (i in list.indices) {
            val value = attempt(list[i])
            if (value === Failed) {
                evaluation.within(i)
                if (waiting.note(evaluation)) continue
                throw evaluation.unwind
            }
            out += value
        }
        if (waiting.failure(evaluation) != null) throw evaluation.unwind
        return out
    }

    // Fields, by name. A missing field fails, unless there's a fallback.

    /** Reads the field [name] of [spec] with [read], adding [name] to the path of any failure. */
    public inline fun <T> field(spec: Any?, name: String, read: Context.(Any?) -> T): T {
        val map = spec as? Map<*, *> ?: evaluation.fail(null, { "Expected a map with $name but got ${spec.describe()}" })
        if (name !in map) {
            evaluation.failed(null, { "Missing $name" })
            evaluation.within(name)
            throw evaluation.unwind
        }
        return within(name) { read(map[name]) }
    }

    public fun value(spec: Any?, name: String): Any? = attempt(spec, name).orThrow()
    public fun bool(spec: Any?, name: String): Boolean = attempt(spec, name) { toBool(it) }.orThrow() as Boolean
    public fun int(spec: Any?, name: String): Int = attempt(spec, name) { toInt(it) }.orThrow() as Int
    public fun double(spec: Any?, name: String): Double = attempt(spec, name) { toDouble(it) }.orThrow() as Double
    public fun string(spec: Any?, name: String): String = attempt(spec, name) { toText(it) }.orThrow() as String
    public fun instant(spec: Any?, name: String): kotlin.time.Instant = attempt(spec, name) { toInstant(it) }.orThrow() as kotlin.time.Instant
    public fun map(spec: Any?, name: String): Map<String, Any?> = attempt(spec, name) { toMap(it) }.orThrow().asMap()!!
    @Suppress("UNCHECKED_CAST")
    public fun elements(spec: Any?, name: String): List<Any?> = attempt(spec, name) { toList(it) }.orThrow() as List<Any?>
    public fun list(spec: Any?, name: String): List<Any?> = field(spec, name) { list(it) }
    public fun <T> list(spec: Any?, name: String, element: Context.(Any?) -> T): List<T> = field(spec, name) { list(it, element) }

    public fun bool(spec: Any?, name: String, otherwise: Boolean): Boolean = if (spec.has(name)) bool(spec, name) else otherwise
    public fun int(spec: Any?, name: String, otherwise: Int): Int = if (spec.has(name)) int(spec, name) else otherwise

    @PublishedApi internal fun Any?.orThrow(): Any? = if (this === Failed) throw evaluation.unwind else this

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
        } catch (e: Unwind) {
            Failed
        } catch (e: Exception) {
            evaluation.failedBecause(e)
        } catch (e: Throwable) {
            // A keyword that overflows the stack, such as a regular expression that recurses too deeply, fails like
            // any other, so that its default applies; the stack has unwound to here by now. Anything else goes on.
            if (!e.isStackOverflow()) throw e
            evaluation.failed("Ran out of stack computing $name", null, e)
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
