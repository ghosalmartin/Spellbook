package spellbook

import kotlin.time.Instant

/**
 * `text`: values as display text. A price, date, interval, duration or number is written in a locale by the
 * platform's own formatters, through [Formatters]; `join` is plain string joining, the same in every locale.
 */
internal object Text {

    private val locale = optional("locale", Shape.Text, "A BCP 47 language tag, such as en-GB; the device's locale if absent.")

    private val styles = Shape.Choice(DateStyle.entries.map { it.label })

    private val timeZone = optional("time_zone", Shape.Text, "An IANA time zone, such as Europe/London; the device's if absent.")

    private fun digits(least: Long, what: String) = Shape.Fields(
        optional("minimum", Shape.Integer(minimum = least, maximum = MAX_DIGITS.toLong()), "The fewest $what to show."),
        optional("maximum", Shape.Integer(minimum = least, maximum = MAX_DIGITS.toLong()), "The most $what to show, rounding the rest."),
    )

    val signature: Signature = Signature(
        "Display text: a `price`, `date`, `interval`, `duration` or `number` written for a locale, or strings joined with `join`.",
        Shape.OneOf(
            Shape.Fields(
                required(
                    "price",
                    Shape.Fields(
                        required("amount", Shape.Number, "The amount, in the currency's main unit, such as pounds."),
                        required("currency", Shape.Text, "An ISO 4217 currency code, such as GBP."),
                        optional("format", Shape.Choice(PriceFormat.entries.map { it.label }), "How to show the currency: standard, by its symbol (£100.50); iso, by its code (GBP 100.50); plural, by its name (100.50 British pounds); or accounting, by its symbol with a negative amount in brackets ((£100.50)). Standard if absent."),
                        optional("trim_zero_cents", Shape.Bool, "Leave out the fraction of a whole amount, so that £100.00 is £100."),
                    ),
                    "A price in a currency.",
                    computed = false,
                ),
                locale,
            ),
            Shape.Fields(
                required(
                    "date",
                    Shape.Fields(
                        required("date", Shape.Date, "The date."),
                        optional("date_style", styles, "How much of the date to show; medium if neither style is given, otherwise none."),
                        optional("time_style", styles, "How much of the time to show; none if absent."),
                        optional("pattern", Shape.Text, "A Unicode date pattern, such as d MMM yyyy, instead of styles."),
                        timeZone,
                    ),
                    "A date, its time, or both.",
                    computed = false,
                ),
                locale,
            ),
            Shape.Fields(
                required(
                    "interval",
                    Shape.Fields(
                        required("from", Shape.Date, "The first date."),
                        required("to", Shape.Date, "The last date."),
                        optional("date_style", styles, "How much of each date to show; medium if neither style is given, otherwise none."),
                        optional("time_style", styles, "How much of each time to show; none if absent."),
                        timeZone,
                    ),
                    "The span between two dates, with what they share written once, as in 12 – 14 Dec 2026.",
                    computed = false,
                ),
                locale,
            ),
            Shape.Fields(
                required(
                    "duration",
                    Shape.Fields(
                        required("seconds", Shape.Number, "How long, in seconds; not negative, and no more than 10,000,000,000,000, about 317,000 years."),
                        optional("style", Shape.Choice(DurationStyle.entries.map { it.label }), "positional (1:05:00), abbreviated (1h 5m), short (1 hr, 5 min) or full (1 hour, 5 minutes); abbreviated if absent."),
                        optional("units", Shape.ListOf(Shape.Choice(DurationUnit.entries.map { it.label }), minItems = 1), "The units to use; days, hours, minutes and seconds if absent."),
                    ),
                    "A length of time.",
                    computed = false,
                ),
                locale,
            ),
            Shape.Fields(
                required(
                    "number",
                    Shape.Fields(
                        required("number", Shape.Number, "The number."),
                        optional("style", Shape.Choice(NumberStyle.entries.map { it.label }), "decimal (1,234.5), percent (25% for 0.25), scientific (1.2345E3), spell_out (one thousand two hundred thirty-four) or ordinal (1st); decimal if absent."),
                        optional("significant_digits", digits(1, "significant digits"), "How many significant digits to show, instead of fraction digits."),
                        optional("fraction_digits", digits(0, "digits after the decimal point"), "How many digits to show after the decimal point."),
                        optional("rounding", Shape.Choice(Rounding.entries.map { it.label }), "How to round digits that aren't shown; half_even if absent."),
                        optional("increment", Shape.Number, "Round to a multiple of this, such as 0.05."),
                        optional("grouping", Shape.Bool, "Whether to group thousands, as in 1,234; the locale's habit if absent."),
                    ),
                    "A number.",
                    computed = false,
                ),
                locale,
            ),
            Shape.Fields(
                required(
                    "join",
                    Shape.Fields(
                        required("array", Shape.ListOf(Shape.Text), "The strings to join."),
                        optional("separator", Shape.Text, "What goes between them; \", \" if absent."),
                        optional("last_separator", Shape.Text, "What goes between the last two instead, such as \" and \"; the separator if absent."),
                    ),
                    "Strings joined, the same in every locale.",
                    computed = false,
                ),
                locale,
            ),
        ),
    )

    private val variants = listOf("price", "date", "interval", "duration", "number", "join")

    fun Context.compute(spec: Any?): String {
        val present = variants.filter { spec.has(it) }
        if (present.size != 1) fail("Expected one of price, date, interval, duration, number or join")
        val variant = present.single()
        val locale = if (spec.has("locale")) field(spec, "locale") { locale(string(it)) } else null
        return field(spec, variant) { variant(variant, it, locale) }
    }

    private fun Context.variant(variant: String, spec: Any?, locale: String?): String = when (variant) {
        "price" -> {
            val amount = finite(spec, "amount").toDouble()
            val currency = field(spec, "currency") {
                val code = string(it)
                if (!currencyCode.matches(code)) fail { "Expected an ISO 4217 currency code, such as GBP, but got ${code.describe()}" }
                code.uppercase()
            }
            val format = choice(spec, "format", PriceFormat.entries, PriceFormat.Standard) { it.label }
            val cents = !(bool(spec, "trim_zero_cents", false) && amount % 1.0 == 0.0)
            Formatters.price(amount, PriceSettings(locale, currency, format, cents))
        }
        "date" -> {
            val date = writable(spec, "date")
            val pattern = if (spec.has("pattern")) field(spec, "pattern") { string(it).ifEmpty { fail("Expected a pattern but got an empty string") } } else null
            if (pattern != null && (spec.has("date_style") || spec.has("time_style"))) fail("Expected a pattern or styles, not both")
            val (dateStyle, timeStyle) = if (pattern == null) styles(spec) else DateStyle.None to DateStyle.None
            Formatters.date(date, DateSettings(locale, timeZone(spec), dateStyle, timeStyle, pattern))
        }
        "interval" -> {
            val from = writable(spec, "from")
            val to = writable(spec, "to")
            val (dateStyle, timeStyle) = styles(spec)
            Formatters.interval(from, to, DateSettings(locale, timeZone(spec), dateStyle, timeStyle, null))
        }
        "duration" -> {
            val seconds = finite(spec, "seconds").toDouble()
            if (seconds < 0) within("seconds") { fail { "Expected no fewer than 0 seconds but got $seconds" } }
            // Past this Apple's platforms write a wrong duration, and the JVM's count of seconds would overflow.
            if (seconds > MAX_DURATION_SECONDS) within("seconds") { fail { "Expected no more than $MAX_DURATION_SECONDS seconds but got $seconds" } }
            val style = choice(spec, "style", DurationStyle.entries, DurationStyle.Abbreviated) { it.label }
            val units = if (spec.has("units")) list(spec, "units") { unit ->
                string(unit).let { name -> DurationUnit.entries.firstOrNull { it.label == name } ?: fail { "Expected one of ${DurationUnit.entries.joinToString { it.label }} but got ${name.describe()}" } }
            }.toSet().sorted() else DurationUnit.entries
            if (units.isEmpty()) within("units") { fail("Expected at least one unit") }
            Formatters.duration(seconds, DurationSettings(locale, style, units))
        }
        "number" -> number(spec, locale)
        "join" -> {
            val strings = list(spec, "array") { string(it) }
            val separator = if (spec.has("separator")) string(spec, "separator") else ", "
            val last = if (spec.has("last_separator")) string(spec, "last_separator") else separator
            when (strings.size) {
                0 -> ""
                1 -> strings[0]
                else -> strings.subList(0, strings.size - 1).joinToString(separator) + last + strings.last()
            }
        }
        else -> error("Unreachable: $variant")
    }

    private fun Context.number(spec: Any?, locale: String?): String {
        val number = finite(spec, "number")
        val style = choice(spec, "style", NumberStyle.entries, NumberStyle.Decimal) { it.label }
        if (style == NumberStyle.Ordinal && !number.isIntegral() && number.toDouble() % 1.0 != 0.0) within("number") { fail { "Expected a whole number for an ordinal but got $number" } }
        if (spec.has("significant_digits") && spec.has("fraction_digits")) fail("Expected significant_digits or fraction_digits, not both")
        val significant = if (spec.has("significant_digits")) digits(spec, "significant_digits", least = 1, otherwise = 6) else null
        val fraction = if (spec.has("fraction_digits")) digits(spec, "fraction_digits", least = 0, otherwise = 3) else null
        val rounding = choice(spec, "rounding", Rounding.entries, Rounding.HalfEven) { it.label }
        val increment = if (spec.has("increment")) field(spec, "increment") {
            double(it).also { n -> if (!(n > 0 && n.isFinite())) fail { "Expected an increment more than 0 but got $n" } }
        } else null
        val grouping = if (spec.has("grouping")) bool(spec, "grouping") else null
        return Formatters.number(number, NumberSettings(locale, style, significant, fraction, rounding, increment, grouping))
    }

    /** A minimum and maximum number of digits, each at least [least]; the maximum is [otherwise], or the minimum if more. */
    private fun Context.digits(spec: Any?, name: String, least: Int, otherwise: Int): IntRange = field(spec, name) { raw ->
        val digits = map(raw)
        fun read(key: String, fallback: Int) = if (!digits.has(key)) fallback else field(digits, key) {
            int(it).also { n -> if (n !in least..MAX_DIGITS) fail { "Expected from $least to $MAX_DIGITS digits but got $n" } }
        }
        val minimum = read("minimum", least)
        val maximum = read("maximum", maxOf(minimum, otherwise))
        if (minimum > maximum) fail { "Expected a minimum of no more than the maximum, $maximum, but got $minimum" }
        minimum..maximum
    }

    private fun Context.styles(spec: Any?): Pair<DateStyle, DateStyle> {
        val either = spec.has("date_style") || spec.has("time_style")
        val dateStyle = choice(spec, "date_style", DateStyle.entries, if (either) DateStyle.None else DateStyle.Medium) { it.label }
        val timeStyle = choice(spec, "time_style", DateStyle.entries, DateStyle.None) { it.label }
        if (dateStyle == DateStyle.None && timeStyle == DateStyle.None) fail("Expected a date_style or time_style other than none")
        return dateStyle to timeStyle
    }

    /**
     * The date in the field [name], if the platforms can write it: past [MAX_DATE_SECONDS] from 1970 either way, Apple's
     * platforms write nothing and the JVM's fail, so it fails on both.
     */
    private fun Context.writable(spec: Any?, name: String): Instant {
        val date = instant(spec, name)
        if (date.epochSeconds !in -MAX_DATE_SECONDS..MAX_DATE_SECONDS) within(name) { fail { "Expected a date within $MAX_DATE_SECONDS seconds of 1970 but got $date" } }
        return date
    }

    private fun Context.timeZone(spec: Any?): String? =
        if (spec.has("time_zone")) field(spec, "time_zone") { string(it).ifEmpty { fail("Expected a time zone but got an empty string") } } else null

    private fun Context.finite(spec: Any?, name: String): Number = field(spec, name) {
        val value = value(it)
        val n = value as? Number ?: fail { "Expected a number but got ${value.describe()}" }
        if (!n.toDouble().isFinite()) fail { "Expected a finite number but got $n" }
        n
    }

    private fun Context.locale(tag: String): String {
        if (!languageTag.matches(tag)) fail { "Expected a BCP 47 language tag, such as en-GB, but got ${tag.describe()}" }
        return tag.replace('_', '-')
    }

    private inline fun <T> Context.choice(spec: Any?, name: String, values: List<T>, otherwise: T, crossinline label: (T) -> String): T =
        if (!spec.has(name)) otherwise else field(spec, name) {
            val chosen = string(it)
            values.firstOrNull { value -> label(value) == chosen } ?: fail { "Expected one of ${values.joinToString { value -> label(value) }} but got ${chosen.describe()}" }
        }

    private val currencyCode = Regex("[A-Za-z]{3}")
    private val languageTag = Regex("[A-Za-z]{2,8}([-_][A-Za-z0-9]{1,8})*")
}

/** The longest duration `text` writes, in seconds: about 317,000 years. */
internal const val MAX_DURATION_SECONDS: Double = 1e13

/** How far from 1970, in seconds either way, a date `text` writes may be: about 3.2 million years. */
internal const val MAX_DATE_SECONDS: Long = 100_000_000_000_000

/** The most digits `text` shows on either side of the decimal point. */
internal const val MAX_DIGITS: Int = 20

internal enum class PriceFormat(val label: String) { Standard("standard"), Iso("iso"), Plural("plural"), Accounting("accounting") }

internal enum class DateStyle(val label: String) { None("none"), Short("short"), Medium("medium"), Long("long"), Full("full") }

internal enum class DurationStyle(val label: String) { Positional("positional"), Abbreviated("abbreviated"), Short("short"), Full("full") }

/** Largest first, which is the order a duration is written in. */
internal enum class DurationUnit(val label: String, val seconds: Long) { Days("days", 86_400), Hours("hours", 3_600), Minutes("minutes", 60), Seconds("seconds", 1) }

internal enum class NumberStyle(val label: String) { Decimal("decimal"), Percent("percent"), Scientific("scientific"), SpellOut("spell_out"), Ordinal("ordinal") }

internal enum class Rounding(val label: String) {
    Ceiling("ceiling"), Floor("floor"), Down("down"), Up("up"), HalfEven("half_even"), HalfDown("half_down"), HalfUp("half_up"),
}

// The settings of each kind of formatting, which are also what platforms cache their formatters by. A null locale or
// time zone is the device's.

/** [cents] is false to leave out the fraction, for a whole amount when `trim_zero_cents` is set. */
internal data class PriceSettings(val locale: String?, val currency: String, val format: PriceFormat, val cents: Boolean)

/** Either a [pattern], or styles of which at least one isn't [DateStyle.None]. */
internal data class DateSettings(val locale: String?, val timeZone: String?, val dateStyle: DateStyle, val timeStyle: DateStyle, val pattern: String?)

internal data class DurationSettings(val locale: String?, val style: DurationStyle, val units: List<DurationUnit>)

internal data class NumberSettings(
    val locale: String?,
    val style: NumberStyle,
    val significantDigits: IntRange?,
    val fractionDigits: IntRange?,
    val rounding: Rounding,
    val increment: Double?,
    val grouping: Boolean?,
)

/**
 * The platform's formatters, for `text`. Each is made once for its settings and kept. They throw
 * [IllegalArgumentException] for what the platform doesn't know, such as a currency or time zone, which fails the
 * expression.
 */
internal expect object Formatters {
    fun price(amount: Double, settings: PriceSettings): String
    fun date(date: Instant, settings: DateSettings): String
    fun interval(from: Instant, to: Instant, settings: DateSettings): String
    fun duration(seconds: Double, settings: DurationSettings): String
    fun number(number: Number, settings: NumberSettings): String
}
