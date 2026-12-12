package spellbook

import kotlinx.datetime.Instant

/** 2001-01-01T00:00:00Z, the reference date a number counts seconds from when it is read as a date. */
internal val referenceDate: Instant = Instant.fromEpochSeconds(978_307_200)

/** A date from an [Instant], an ISO 8601 string, or seconds since [referenceDate]. */
internal fun Any?.toInstantOrNull(): Instant? = when (this) {
    is Instant -> this
    is String -> runCatching { Instant.parse(this) }.getOrNull()
    is Number -> referenceDate.plusSeconds(toDouble())
    else -> null
}

internal fun Instant.plusSeconds(seconds: Double): Instant {
    val whole = kotlin.math.floor(seconds)
    return Instant.fromEpochSeconds(epochSeconds + whole.toLong(), nanosecondsOfSecond + ((seconds - whole) * 1e9).toLong())
}

internal fun Instant.secondsSinceEpoch(): Double = epochSeconds + nanosecondsOfSecond / 1e9

internal fun Number.isIntegral(): Boolean = this is Int || this is Long || this is Short || this is Byte

/**
 * Equality as JSON sees it: numbers are equal when their values are (`1 == 1.0`), and lists and maps when their
 * contents are.
 */
public fun jsonEquals(a: Any?, b: Any?): Boolean = when {
    a is Number && b is Number -> if (a.isIntegral() && b.isIntegral()) a.toLong() == b.toLong() else a.toDouble() == b.toDouble()
    a is List<*> && b is List<*> -> a.size == b.size && a.indices.all { jsonEquals(a[it], b[it]) }
    a is Map<*, *> && b is Map<*, *> -> a.size == b.size && a.all { (k, v) -> b.containsKey(k) && jsonEquals(v, b[k]) }
    else -> a == b
}

/**
 * Orders two values of the same kind: numbers, strings or dates. Returns null when they can't be ordered, so that
 * callers can decide whether that is an error.
 */
internal fun compareJson(a: Any?, b: Any?): Int? = when {
    a is Number && b is Number -> if (a.isIntegral() && b.isIntegral()) a.toLong().compareTo(b.toLong()) else a.toDouble().compareTo(b.toDouble())
    a is String && b is String -> a.compareTo(b)
    a is Instant && b is Instant -> a.compareTo(b)
    else -> null
}
