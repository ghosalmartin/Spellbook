package spellbook

import kotlin.time.Instant

/**
 * A date from an [Instant], an ISO 8601 string, or a number of seconds since the Unix epoch (1970-01-01), the same
 * epoch `date.since.epoch` uses.
 */
internal fun Any?.toInstantOrNull(): Instant? = when (this) {
    is Instant -> this
    is String -> runCatching { Instant.parse(this) }.getOrNull()
    is Number -> toDouble().takeIf { it.isFinite() }?.let { epochPlusSeconds(it) }
    else -> null
}

internal fun epochPlusSeconds(seconds: Double): Instant {
    val whole = kotlin.math.floor(seconds)
    return Instant.fromEpochSeconds(whole.toLong(), ((seconds - whole) * 1e9).toLong())
}

internal fun Instant.secondsSinceEpoch(): Double = epochSeconds + nanosecondsOfSecond / 1e9

internal fun Number.isIntegral(): Boolean = this is Int || this is Long || this is Short || this is Byte

/**
 * Equality as JSON sees it: numbers are equal when their values are (`1 == 1.0`, `0.0 == -0.0`), and lists and maps
 * when their contents are. NaN, which JSON can't hold, equals NaN, so that a value always equals itself.
 */
public fun jsonEquals(a: Any?, b: Any?): Boolean = when {
    // The same value is equal to itself without looking inside, as an unchanged list from the store is.
    a === b -> true
    a is Number && b is Number -> compareNumbers(a, b) == 0 || (a.toDouble().isNaN() && b.toDouble().isNaN())
    a is List<*> && b is List<*> -> a.size == b.size && a.indices.all { jsonEquals(a[it], b[it]) }
    a is Map<*, *> && b is Map<*, *> -> a.size == b.size && a.all { (k, v) -> b.containsKey(k) && jsonEquals(v, b[k]) }
    else -> a == b
}

/** A hash code that agrees with [jsonEquals]: values that are equal as JSON hash alike. */
public fun jsonHash(value: Any?): Int = value.jsonKey().hashCode()

/**
 * A key equal for values that are [jsonEquals], for hashing: whole numbers become longs, and lists and maps are
 * normalised element by element.
 */
internal fun Any?.jsonKey(): Any? = when (this) {
    is Number -> if (isIntegral()) toLong() else toDouble().let { d ->
        if (d % 1.0 == 0.0 && d >= Long.MIN_VALUE.toDouble() && d < Long.MAX_VALUE.toDouble()) d.toLong() else d
    }
    is List<*> -> map { it.jsonKey() }
    is Map<*, *> -> entries.associate { (k, v) -> k to v.jsonKey() }
    else -> this
}

private fun Double.isWholeLong(): Boolean = this % 1.0 == 0.0 && this >= Long.MIN_VALUE.toDouble() && this < Long.MAX_VALUE.toDouble()

/**
 * Compares two numbers exactly, including a long against a double beyond 2^53. Null when either is NaN, which has
 * no order.
 */
internal fun compareNumbers(a: Number, b: Number): Int? {
    if (a.isIntegral() && b.isIntegral()) return a.toLong().compareTo(b.toLong())
    val x = a.toDouble()
    val y = b.toDouble()
    if (x.isNaN() || y.isNaN()) return null
    if (a.isIntegral() && y.isWholeLong()) return a.toLong().compareTo(y.toLong())
    if (b.isIntegral() && x.isWholeLong()) return x.toLong().compareTo(b.toLong())
    return if (x < y) -1 else if (x > y) 1 else 0 // so that -0.0 and 0.0 are equal, as they are under jsonEquals
}

/**
 * Orders two values of the same kind: numbers, strings or dates. A date also orders against a number (seconds since
 * the Unix epoch) or an ISO 8601 string. Returns null when they can't be ordered, so that callers can decide whether
 * that is an error.
 */
internal fun compareJson(a: Any?, b: Any?): Int? = when {
    a is Number && b is Number -> compareNumbers(a, b)
    a is String && b is String -> a.compareTo(b)
    a is Instant || b is Instant -> {
        val x = a.toInstantOrNull()
        val y = b.toInstantOrNull()
        if (x != null && y != null) x.compareTo(y) else null
    }
    else -> null
}

/** Equality for `comparison.equal`: [jsonEquals], except that a date equals a number or ISO string for the same moment. */
internal fun equalJson(a: Any?, b: Any?): Boolean =
    if ((a is Instant) != (b is Instant)) compareJson(a, b) == 0 else jsonEquals(a, b)

/**
 * A total order for sorting and grouping: missing keys last, then values that order among themselves (numbers,
 * strings, dates) in their order, and values of different kinds by kind, so that a sort never sees a contradiction.
 */
internal fun totalOrder(a: Any?, b: Any?): Int {
    val ka = kind(a)
    val kb = kind(b)
    if (ka != kb) return ka.compareTo(kb)
    return when (ka) {
        KIND_NUMBER -> compareNumbers(a as Number, b as Number) ?: (a.toDouble().isNaN()).compareTo(b.toDouble().isNaN())
        KIND_STRING -> (a as String).compareTo(b as String)
        KIND_DATE -> (a as Instant).compareTo(b as Instant)
        KIND_BOOL -> (a as Boolean).compareTo(b as Boolean)
        else -> 0
    }
}

private const val KIND_NUMBER = 0
private const val KIND_STRING = 1
private const val KIND_DATE = 2
private const val KIND_BOOL = 3
private const val KIND_OTHER = 4
private const val KIND_NULL = 5
internal const val KIND_MISSING = 6

/** Marks a sort key that isn't there. */
internal object Missing

private fun kind(value: Any?): Int = when (value) {
    is Number -> KIND_NUMBER
    is String -> KIND_STRING
    is Instant -> KIND_DATE
    is Boolean -> KIND_BOOL
    null -> KIND_NULL
    Missing -> KIND_MISSING
    else -> KIND_OTHER
}
