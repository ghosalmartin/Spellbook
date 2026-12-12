package spellbook

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.DateTimeException
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Currency
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Instant

/**
 * `text` on the JVM, with java.text and java.time. The JDK has no interval, duration, spelt-out or ordinal formatter,
 * so those are written here: intervals collapse what two dates share for patterns with a month name, and durations,
 * spelt-out numbers and ordinals are in English whatever the locale. A plural price uses the currency's display
 * name, which the JDK doesn't make plural.
 */
internal actual object Formatters {

    /** At most this many formatters of each kind are kept, so that content with endless settings can't fill memory. */
    private const val KEPT = 256

    // java.time formatters are immutable, so they are shared; java.text ones aren't, so each thread keeps its own.
    private val dateFormatters = ConcurrentHashMap<Any, DateTimeFormatter>()
    private val numberFormats = ThreadLocal.withInitial { HashMap<Any, NumberFormat>() }

    private fun dateFormatter(key: Any, make: () -> DateTimeFormatter): DateTimeFormatter {
        dateFormatters[key]?.let { return it }
        if (dateFormatters.size >= KEPT) dateFormatters.clear()
        return make().also { dateFormatters[key] = it }
    }

    private fun numberFormat(key: Any, make: () -> NumberFormat): NumberFormat {
        val kept = numberFormats.get()
        kept[key]?.let { return it }
        if (kept.size >= KEPT) kept.clear()
        return make().also { kept[key] = it }
    }

    private fun locale(tag: String?): Locale {
        if (tag == null) return Locale.getDefault(Locale.Category.FORMAT)
        val locale = Locale.forLanguageTag(tag)
        if (locale.language.isEmpty()) throw IllegalArgumentException("Unknown locale $tag")
        return locale
    }

    private fun zone(name: String?): ZoneId =
        if (name == null) ZoneId.systemDefault()
        else try { ZoneId.of(name) } catch (e: DateTimeException) { throw IllegalArgumentException("Unknown time zone $name") }

    actual fun price(amount: Double, settings: PriceSettings): String {
        val locale = locale(settings.locale)
        val currency = try { Currency.getInstance(settings.currency) } catch (e: IllegalArgumentException) { throw IllegalArgumentException("Unknown currency ${settings.currency}") }
        val format = numberFormat(settings to locale) {
            when (settings.format) {
                PriceFormat.Standard -> NumberFormat.getCurrencyInstance(locale)
                PriceFormat.Accounting -> NumberFormat.getCurrencyInstance(Locale.Builder().setLocale(locale).setUnicodeLocaleKeyword("cf", "account").build())
                // ¤¤ is the currency's code, set apart from the number as Apple's platforms do.
                PriceFormat.Iso -> (NumberFormat.getCurrencyInstance(locale) as DecimalFormat).apply {
                    val pattern = toPattern()
                    applyPattern(pattern.replace(currencySign) { sign ->
                        when {
                            pattern.getOrNull(sign.range.last + 1)?.let { it in "#0" } == true -> "¤¤\u00a0"
                            pattern.getOrNull(sign.range.first - 1)?.let { it in "#0" } == true -> "\u00a0¤¤"
                            else -> "¤¤"
                        }
                    })
                }
                PriceFormat.Plural -> NumberFormat.getNumberInstance(locale).apply {
                    minimumFractionDigits = currency.defaultFractionDigits.coerceAtLeast(0)
                    maximumFractionDigits = currency.defaultFractionDigits.coerceAtLeast(0)
                }
            }.apply {
                if (settings.format != PriceFormat.Plural) this.currency = currency
                if (!settings.cents) {
                    minimumFractionDigits = 0
                    maximumFractionDigits = 0
                }
            }
        }
        // The shortest decimal for the double, as `number` and Apple's platforms round it, so that 1.015 is £1.02
        // rather than the £1.01 its binary value, a little under 1.015, would round to.
        val text = format.format(BigDecimal(amount.toString()))
        return if (settings.format == PriceFormat.Plural) "$text ${currency.getDisplayName(locale)}" else text
    }

    private val currencySign = Regex("¤")

    private fun FormatStyle(style: DateStyle): FormatStyle? = when (style) {
        DateStyle.None -> null
        DateStyle.Short -> FormatStyle.SHORT
        DateStyle.Medium -> FormatStyle.MEDIUM
        DateStyle.Long -> FormatStyle.LONG
        DateStyle.Full -> FormatStyle.FULL
    }

    private fun formatter(settings: DateSettings, locale: Locale): DateTimeFormatter = dateFormatter(Triple(settings.pattern, settings.dateStyle to settings.timeStyle, locale)) {
        val pattern = settings.pattern
        if (pattern != null) DateTimeFormatter.ofPattern(pattern, locale)
        else {
            val date = FormatStyle(settings.dateStyle)
            val time = FormatStyle(settings.timeStyle)
            when {
                date != null && time != null -> DateTimeFormatter.ofLocalizedDateTime(date, time)
                date != null -> DateTimeFormatter.ofLocalizedDate(date)
                else -> DateTimeFormatter.ofLocalizedTime(time!!)
            }.withLocale(locale)
        }
    }

    private fun Instant.at(zone: ZoneId): ZonedDateTime = java.time.Instant.ofEpochSecond(epochSeconds, nanosecondsOfSecond.toLong()).atZone(zone)

    actual fun date(date: Instant, settings: DateSettings): String =
        formatter(settings, locale(settings.locale)).format(date.at(zone(settings.timeZone)))

    actual fun interval(from: Instant, to: Instant, settings: DateSettings): String {
        val locale = locale(settings.locale)
        val zone = zone(settings.timeZone)
        val formatter = formatter(settings, locale)
        val a = from.at(zone)
        val b = to.at(zone)
        val first = formatter.format(a)
        val last = formatter.format(b)
        if (first == last) return first
        if (settings.timeStyle != DateStyle.None) {
            // Times on the same day share the date, which is written once.
            if (settings.dateStyle == DateStyle.None || a.toLocalDate() != b.toLocalDate()) return "$first$DASH$last"
            val day = formatter(settings.copy(timeStyle = DateStyle.None), locale).format(a)
            val times = formatter(settings.copy(dateStyle = DateStyle.None), locale)
            return "$day, ${times.format(a)}$DASH${times.format(b)}"
        }
        return collapsed(a, b, settings.dateStyle, locale) ?: "$first$DASH$last"
    }

    /** What goes between the ends of an interval: an en dash between thin spaces, as Apple's platforms write it in English. */
    private const val DASH = "\u2009–\u2009"

    /**
     * Two dates in the same month or year written with what they share once, as 12 – 14 Dec 2026 or 12 Nov – 3 Dec
     * 2026, by splitting the locale's pattern around the day or the year. Only for patterns with a month name and
     * no weekday, where that reads well; null for any other.
     */
    private fun collapsed(a: ZonedDateTime, b: ZonedDateTime, style: DateStyle, locale: Locale): String? {
        if (a.year != b.year) return null
        val pattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle(style), null, IsoChronology.INSTANCE, locale)
        if ('\'' in pattern || 'E' in pattern || !monthName.containsMatchIn(pattern)) return null
        fun part(pattern: String, date: ZonedDateTime) = if (pattern.isEmpty()) "" else DateTimeFormatter.ofPattern(pattern, locale).format(date)
        if (a.month == b.month) {
            val day = dayField.findAll(pattern).singleOrNull()?.range ?: return null
            val before = pattern.substring(0, day.first)
            val after = pattern.substring(day.last + 1)
            val days = pattern.substring(day)
            // A day written with a full stop, as in German, sits closer to the dash.
            val dash = if (days.endsWith('.')) "–" else DASH
            return part(before, a) + part(days, a) + dash + part(days, b) + part(after, a)
        }
        val trailing = trailingYear.find(pattern)
        if (trailing != null) {
            val rest = pattern.substring(0, trailing.range.first)
            return part(rest, a) + DASH + part(rest, b) + part(trailing.value, a)
        }
        val leading = leadingYear.find(pattern) ?: return null
        val rest = pattern.substring(leading.range.last + 1)
        return part(leading.value, a) + part(rest, a) + DASH + part(rest, b)
    }

    private val monthName = Regex("MMM|LLL")
    private val dayField = Regex("d+\\.?")
    private val trailingYear = Regex("[^A-Za-z]*y+[^A-Za-z]*$")
    private val leadingYear = Regex("^[^A-Za-z]*y+[^A-Za-z]*")

    actual fun duration(seconds: Double, settings: DurationSettings): String {
        val units = settings.units
        val smallest = units.last()
        // Whole numbers of the smallest unit, as Apple's platforms count them.
        var rest = kotlin.math.floor(seconds / smallest.seconds).toLong() * smallest.seconds
        val counts = units.map { unit -> (rest / unit.seconds).also { rest -= it * unit.seconds } }
        return when (settings.style) {
            DurationStyle.Positional -> {
                // Leading zeros are dropped, down to the last unit.
                val first = counts.indexOfFirst { it != 0L }.let { if (it < 0) counts.lastIndex else it }
                counts.drop(first).mapIndexed { i, count -> if (i == 0) count.toString() else count.toString().padStart(2, '0') }.joinToString(":")
            }
            else -> {
                val shown = units.indices.filter { counts[it] != 0L }.ifEmpty { listOf(units.lastIndex) }
                val separator = if (settings.style == DurationStyle.Abbreviated) " " else ", "
                shown.joinToString(separator) { i -> name(units[i], counts[i], settings.style) }
            }
        }
    }

    private fun name(unit: DurationUnit, count: Long, style: DurationStyle): String = when (style) {
        DurationStyle.Abbreviated -> "$count" + when (unit) {
            DurationUnit.Days -> "d"
            DurationUnit.Hours -> "h"
            DurationUnit.Minutes -> "m"
            DurationUnit.Seconds -> "s"
        }
        DurationStyle.Short -> "$count " + when (unit) {
            DurationUnit.Days -> if (count == 1L) "day" else "days"
            DurationUnit.Hours -> "hr"
            DurationUnit.Minutes -> "min"
            DurationUnit.Seconds -> "sec"
        }
        else -> "$count " + unit.label.let { if (count == 1L) it.dropLast(1) else it }
    }

    private fun RoundingMode(rounding: Rounding): RoundingMode = when (rounding) {
        Rounding.Ceiling -> RoundingMode.CEILING
        Rounding.Floor -> RoundingMode.FLOOR
        Rounding.Down -> RoundingMode.DOWN
        Rounding.Up -> RoundingMode.UP
        Rounding.HalfEven -> RoundingMode.HALF_EVEN
        Rounding.HalfDown -> RoundingMode.HALF_DOWN
        Rounding.HalfUp -> RoundingMode.HALF_UP
    }

    actual fun number(number: Number, settings: NumberSettings): String {
        val locale = locale(settings.locale)
        val mode = RoundingMode(settings.rounding)
        // The shortest decimal for a double, as Apple's platforms round it, rather than its exact binary value.
        var value = if (number.isIntegral()) BigDecimal.valueOf(number.toLong()) else BigDecimal(number.toDouble().toString())
        settings.increment?.let { step ->
            // The increment is of the number as shown, as on Apple's platforms: a percentage is a hundred times the
            // number, so 0.256 to an increment of 0.5 is 25.5%.
            val shift = if (settings.style == NumberStyle.Percent) 2 else 0
            val increment = BigDecimal(step.toString())
            value = value.movePointRight(shift).divide(increment, MathContext.DECIMAL128).setScale(0, mode).multiply(increment).movePointLeft(shift)
        }
        when (settings.style) {
            NumberStyle.SpellOut -> return English.spelt(value)
            NumberStyle.Ordinal -> return numberFormat(Triple("ordinal", settings.grouping, locale)) {
                NumberFormat.getIntegerInstance(locale).apply { settings.grouping?.let { isGroupingUsed = it } }
            }.format(value.setScale(0, mode)) + English.ordinal(value.setScale(0, mode).toBigInteger())
            else -> Unit
        }
        val kept = numberFormat(settings to locale) {
            when (settings.style) {
                NumberStyle.Percent -> NumberFormat.getPercentInstance(locale)
                NumberStyle.Scientific -> DecimalFormat("0.###############E0", DecimalFormatSymbols.getInstance(locale))
                else -> NumberFormat.getNumberInstance(locale)
            }.apply {
                roundingMode = mode
                settings.grouping?.let { isGroupingUsed = it }
                settings.fractionDigits?.let {
                    minimumFractionDigits = it.first
                    maximumFractionDigits = it.last
                }
                if (settings.style == NumberStyle.Scientific) settings.significantDigits?.let {
                    minimumFractionDigits = it.first - 1
                    maximumFractionDigits = it.last - 1
                }
            }
        }
        val significant = settings.significantDigits
        if (significant == null || settings.style == NumberStyle.Scientific) return kept.format(value)
        // DecimalFormat counts fraction digits, not significant ones, so the digits after the point are worked out
        // from the number's magnitude once it is rounded.
        val shown = if (settings.style == NumberStyle.Percent) value.movePointRight(2) else value
        val rounded = shown.round(MathContext(significant.last, mode))
        val magnitude = if (rounded.signum() == 0) 0 else rounded.precision() - rounded.scale() - 1
        val format = kept.clone() as NumberFormat
        format.minimumFractionDigits = (significant.first - 1 - magnitude).coerceAtLeast(0)
        format.maximumFractionDigits = (significant.last - 1 - magnitude).coerceAtLeast(0)
        return format.format(if (settings.style == NumberStyle.Percent) rounded.movePointLeft(2) else rounded)
    }
}

/** Spelt-out numbers and ordinal suffixes in English, which the JDK doesn't have, in the way of Apple's platforms. */
private object English {

    private val ones = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val tens = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val scales = listOf("", "thousand", "million", "billion", "trillion", "quadrillion", "quintillion")

    fun spelt(value: BigDecimal): String {
        val negative = value.signum() < 0
        val plain = value.abs().stripTrailingZeros().toPlainString()
        val whole = plain.substringBefore('.').toBigInteger()
        val fraction = plain.substringAfter('.', "")
        val words = buildString {
            if (negative) append("minus ")
            append(whole(whole))
            if (fraction.isNotEmpty()) append(" point ").append(fraction.map { ones[it - '0'] }.joinToString(" "))
        }
        return words
    }

    private fun whole(n: java.math.BigInteger): String {
        if (n.signum() == 0) return ones[0]
        val groups = mutableListOf<Int>()
        var rest = n
        val thousand = java.math.BigInteger.valueOf(1000)
        while (rest.signum() > 0) {
            groups += rest.mod(thousand).toInt()
            rest = rest.divide(thousand)
        }
        // Past the named scales, digits are read one by one, which is rare enough not to matter.
        if (groups.size > scales.size) return n.toString().map { ones[it - '0'] }.joinToString(" ")
        return groups.indices.reversed().filter { groups[it] != 0 }.joinToString(" ") { i ->
            hundreds(groups[i]) + if (scales[i].isEmpty()) "" else " " + scales[i]
        }
    }

    private fun hundreds(n: Int): String {
        val parts = mutableListOf<String>()
        if (n >= 100) parts += ones[n / 100] + " hundred"
        val rest = n % 100
        when {
            rest == 0 -> Unit
            rest < 20 -> parts += ones[rest]
            rest % 10 == 0 -> parts += tens[rest / 10]
            else -> parts += tens[rest / 10] + "-" + ones[rest % 10]
        }
        return parts.joinToString(" ")
    }

    fun ordinal(n: java.math.BigInteger): String {
        val last = n.abs().mod(java.math.BigInteger.valueOf(100)).toInt()
        return when {
            last in 11..13 -> "th"
            last % 10 == 1 -> "st"
            last % 10 == 2 -> "nd"
            last % 10 == 3 -> "rd"
            else -> "th"
        }
    }
}
