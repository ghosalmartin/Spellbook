package spellbook

/**
 * A number as decimal digits, for rounding to a number of places and writing without an exponent, exactly as the
 * number reads rather than as its binary value: 1.005 rounds to 1.01, as it would on paper, where multiplying by 100
 * first would give 100.49999999999999 and round down.
 *
 * The value is [digits] with the decimal point after the first [point] of them (before them when [point] is 0 or
 * less, after trailing zeros when it is past the end), negated when [negative].
 */
internal class Decimal private constructor(val negative: Boolean, val digits: String, val point: Int) {

    private val zero: Boolean get() = digits.all { it == '0' }

    /** Rounded to [places] digits after the point, or to tens, hundreds and so on when [places] is negative. */
    fun rounded(places: Int, rounding: Rounding): Decimal {
        var digits = digits
        var point = point
        // At least one digit is kept, even if it is a zero in front, so that rounding up has something to carry into.
        while (point + places < 1) {
            digits = "0$digits"
            point++
        }
        val keep = point + places
        if (keep >= digits.length) return this
        val kept = digits.substring(0, keep)
        val first = digits[keep] - '0'
        val rest = digits.substring(keep + 1).any { it != '0' }
        val dropped = first != 0 || rest
        val up = when (rounding) {
            Rounding.Down -> false
            Rounding.Up -> dropped
            Rounding.Ceiling -> dropped && !negative
            Rounding.Floor -> dropped && negative
            Rounding.HalfUp -> first >= 5
            Rounding.HalfDown -> first > 5 || (first == 5 && rest)
            Rounding.HalfEven -> first > 5 || (first == 5 && (rest || (kept.last() - '0') % 2 == 1))
        }
        if (!up) return Decimal(negative, kept, point)
        val carried = StringBuilder(kept)
        var i = carried.length - 1
        while (i >= 0 && carried[i] == '9') carried[i--] = '0'
        return if (i < 0) Decimal(negative, "1$carried", point + 1)
        else {
            carried[i] = carried[i] + 1
            Decimal(negative, carried.toString(), point)
        }
    }

    /** Written without an exponent, with exactly [places] digits after the point, or as few as it needs when null. */
    fun plain(places: Int? = null): String {
        val whole = when {
            point <= 0 -> "0"
            point >= digits.length -> digits + "0".repeat(point - digits.length)
            else -> digits.substring(0, point)
        }.trimStart('0').ifEmpty { "0" }
        var fraction = when {
            point >= digits.length -> ""
            point <= 0 -> "0".repeat(-point) + digits
            else -> digits.substring(point)
        }
        fraction = if (places == null) fraction.trimEnd('0') else fraction.take(places.coerceAtLeast(0)).padEnd(places.coerceAtLeast(0), '0')
        val text = if (fraction.isEmpty()) whole else "$whole.$fraction"
        return if (negative && !zero) "-$text" else text
    }

    /** As a number: a whole number when it has no fraction and fits in a [Long], otherwise a [Double]. */
    fun number(): Number {
        val text = plain()
        if ('.' !in text) text.toLongOrNull()?.let { return it.narrowed() }
        return text.toDouble()
    }

    companion object {
        private val pattern = Regex("(-?)(\\d+)(?:\\.(\\d*))?(?:[eE]([+-]?\\d+))?")

        /** [n] as the digits it is written with, the shortest that read back as the same number. [n] must be finite. */
        fun of(n: Number): Decimal {
            if (n.isIntegral()) {
                val long = n.toLong()
                return Decimal(long < 0, long.toString().removePrefix("-"), long.toString().removePrefix("-").length)
            }
            val match = pattern.matchEntire(n.toDouble().toString()) ?: error("Unexpected number $n")
            val (sign, whole, fraction, exponent) = match.destructured
            return Decimal(sign == "-", whole + fraction, whole.length + (exponent.ifEmpty { "0" }.removePrefix("+").toInt()))
        }
    }
}

/** An [Int] when it fits, which is what whole numbers usually are, otherwise the [Long]. */
internal fun Long.narrowed(): Number = if (this in Int.MIN_VALUE..Int.MAX_VALUE) toInt() else this

/**
 * [value] as plain text, for joining into strings: a string as it is, a number without an exponent or a trailing .0,
 * a boolean as true or false, a date in ISO 8601, and null as nothing. A list or map has no plain text, so is null.
 */
internal fun plainText(value: Any?): String? = when (value) {
    is String -> value
    null -> ""
    is Boolean -> value.toString()
    is Number -> if (value.toDouble().isFinite()) Decimal.of(value).plain() else null
    is kotlin.time.Instant -> value.toString()
    else -> null
}
