package spellbook

import kotlin.time.Instant
import platform.Foundation.ISOCurrencyCodes
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSCalendarUnit
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSCalendarUnitSecond
import platform.Foundation.NSDate
import platform.Foundation.NSDateComponentsFormatter
import platform.Foundation.NSDateComponentsFormatterUnitsStyle
import platform.Foundation.NSDateComponentsFormatterUnitsStyleAbbreviated
import platform.Foundation.NSDateComponentsFormatterUnitsStyleFull
import platform.Foundation.NSDateComponentsFormatterUnitsStylePositional
import platform.Foundation.NSDateComponentsFormatterUnitsStyleShort
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterFullStyle
import platform.Foundation.NSDateFormatterLongStyle
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSDateFormatterStyle
import platform.Foundation.NSDateIntervalFormatter
import platform.Foundation.NSDateIntervalFormatterFullStyle
import platform.Foundation.NSDateIntervalFormatterLongStyle
import platform.Foundation.NSDateIntervalFormatterMediumStyle
import platform.Foundation.NSDateIntervalFormatterNoStyle
import platform.Foundation.NSDateIntervalFormatterShortStyle
import platform.Foundation.NSDateIntervalFormatterStyle
import platform.Foundation.NSLocale
import platform.Foundation.NSLock
import platform.Foundation.NSNumber
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterCurrencyAccountingStyle
import platform.Foundation.NSNumberFormatterCurrencyISOCodeStyle
import platform.Foundation.NSNumberFormatterCurrencyPluralStyle
import platform.Foundation.NSNumberFormatterCurrencyStyle
import platform.Foundation.NSNumberFormatterDecimalStyle
import platform.Foundation.NSNumberFormatterOrdinalStyle
import platform.Foundation.NSNumberFormatterPercentStyle
import platform.Foundation.NSNumberFormatterRoundCeiling
import platform.Foundation.NSNumberFormatterRoundDown
import platform.Foundation.NSNumberFormatterRoundFloor
import platform.Foundation.NSNumberFormatterRoundHalfDown
import platform.Foundation.NSNumberFormatterRoundHalfEven
import platform.Foundation.NSNumberFormatterRoundHalfUp
import platform.Foundation.NSNumberFormatterRoundUp
import platform.Foundation.NSNumberFormatterRoundingMode
import platform.Foundation.NSNumberFormatterScientificStyle
import platform.Foundation.NSNumberFormatterSpellOutStyle
import platform.Foundation.NSTimeZone
import platform.Foundation.currentLocale
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.localeIdentifier
import platform.Foundation.timeZoneWithName

/**
 * `text` on Apple's platforms, with Foundation's formatters: NSNumberFormatter, NSDateFormatter,
 * NSDateIntervalFormatter and NSDateComponentsFormatter.
 */
internal actual object Formatters {

    /** At most this many formatters are kept, so that content with endless settings can't fill memory. */
    private const val KEPT = 256

    // Not every Foundation formatter is documented as safe to share between threads, so one lock covers making,
    // finding and using them.
    private val lock = NSLock()
    private val kept = HashMap<Any, Any>()

    private inline fun <T> locked(read: () -> T): T {
        lock.lock()
        try {
            return read()
        } finally {
            lock.unlock()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> kept(key: Any, make: () -> T): T {
        kept[key]?.let { return it as T }
        if (kept.size >= KEPT) kept.clear()
        return make().also { kept[key] = it }
    }

    // The device's locale and time zone are looked up on every call, and are part of the key, so that a change in
    // the settings shows at once.
    private fun locale(tag: String?): NSLocale = if (tag == null) NSLocale.currentLocale else NSLocale(localeIdentifier = tag)

    private fun localeKey(tag: String?): String = tag ?: NSLocale.currentLocale.localeIdentifier

    private fun zone(name: String?): NSTimeZone =
        if (name == null) NSTimeZone.localTimeZone else NSTimeZone.timeZoneWithName(name) ?: throw IllegalArgumentException("Unknown time zone $name")

    private fun Instant.toNSDate(): NSDate = NSDate.dateWithTimeIntervalSince1970(secondsSinceEpoch())

    private fun NSNumberFormatter.string(number: NSNumber): String =
        stringFromNumber(number) ?: throw IllegalArgumentException("Cannot write $number")

    // Read once: asking Foundation for its list and searching it costs many times what writing a price does.
    @Suppress("UNCHECKED_CAST")
    private val currencies: Set<String> by lazy { (NSLocale.ISOCurrencyCodes as List<String>).toHashSet() }

    actual fun price(amount: Double, settings: PriceSettings): String {
        if (settings.currency !in currencies) throw IllegalArgumentException("Unknown currency ${settings.currency}")
        return locked {
            kept(settings to localeKey(settings.locale)) {
                NSNumberFormatter().apply {
                    locale = locale(settings.locale)
                    numberStyle = when (settings.format) {
                        PriceFormat.Standard -> NSNumberFormatterCurrencyStyle
                        PriceFormat.Iso -> NSNumberFormatterCurrencyISOCodeStyle
                        PriceFormat.Plural -> NSNumberFormatterCurrencyPluralStyle
                        PriceFormat.Accounting -> NSNumberFormatterCurrencyAccountingStyle
                    }
                    currencyCode = settings.currency
                    if (!settings.cents) {
                        minimumFractionDigits = 0u
                        maximumFractionDigits = 0u
                    }
                }
            }.string(NSNumber(double = amount))
        }
    }

    private fun dateStyle(style: DateStyle): NSDateFormatterStyle = when (style) {
        DateStyle.None -> NSDateFormatterNoStyle
        DateStyle.Short -> NSDateFormatterShortStyle
        DateStyle.Medium -> NSDateFormatterMediumStyle
        DateStyle.Long -> NSDateFormatterLongStyle
        DateStyle.Full -> NSDateFormatterFullStyle
    }

    private fun intervalStyle(style: DateStyle): NSDateIntervalFormatterStyle = when (style) {
        DateStyle.None -> NSDateIntervalFormatterNoStyle
        DateStyle.Short -> NSDateIntervalFormatterShortStyle
        DateStyle.Medium -> NSDateIntervalFormatterMediumStyle
        DateStyle.Long -> NSDateIntervalFormatterLongStyle
        DateStyle.Full -> NSDateIntervalFormatterFullStyle
    }

    // Foundation writes nothing for a date too far away to write, which fails here as it does on the JVM.
    actual fun date(date: Instant, settings: DateSettings): String {
        val zone = zone(settings.timeZone)
        return locked {
            kept(Triple("date", settings, localeKey(settings.locale) to zone.name)) {
                NSDateFormatter().apply {
                    locale = locale(settings.locale)
                    timeZone = zone
                    val pattern = settings.pattern
                    if (pattern != null) dateFormat = pattern
                    else {
                        dateStyle = dateStyle(settings.dateStyle)
                        timeStyle = dateStyle(settings.timeStyle)
                    }
                }
            }.stringFromDate(date.toNSDate())
        }.ifEmpty { throw IllegalArgumentException("Cannot write $date") }
    }

    actual fun interval(from: Instant, to: Instant, settings: DateSettings): String {
        val zone = zone(settings.timeZone)
        return locked {
            kept(Triple("interval", settings, localeKey(settings.locale) to zone.name)) {
                NSDateIntervalFormatter().apply {
                    locale = locale(settings.locale)
                    timeZone = zone
                    dateStyle = intervalStyle(settings.dateStyle)
                    timeStyle = intervalStyle(settings.timeStyle)
                }
            }.stringFromDate(from.toNSDate(), toDate = to.toNSDate())
        }.ifEmpty { throw IllegalArgumentException("Cannot write $from to $to") }
    }

    private fun unitsStyle(style: DurationStyle): NSDateComponentsFormatterUnitsStyle = when (style) {
        DurationStyle.Positional -> NSDateComponentsFormatterUnitsStylePositional
        DurationStyle.Abbreviated -> NSDateComponentsFormatterUnitsStyleAbbreviated
        DurationStyle.Short -> NSDateComponentsFormatterUnitsStyleShort
        DurationStyle.Full -> NSDateComponentsFormatterUnitsStyleFull
    }

    private fun unit(unit: DurationUnit): NSCalendarUnit = when (unit) {
        DurationUnit.Days -> NSCalendarUnitDay
        DurationUnit.Hours -> NSCalendarUnitHour
        DurationUnit.Minutes -> NSCalendarUnitMinute
        DurationUnit.Seconds -> NSCalendarUnitSecond
    }

    actual fun duration(seconds: Double, settings: DurationSettings): String = locked {
        kept(settings to localeKey(settings.locale)) {
            NSDateComponentsFormatter().apply {
                // The formatter takes its language from its calendar's locale.
                calendar = NSCalendar(calendarIdentifier = NSCalendarIdentifierGregorian).also { it.locale = locale(settings.locale) }
                unitsStyle = unitsStyle(settings.style)
                allowedUnits = settings.units.fold(0uL) { units, unit -> units or unit(unit) }
            }
        }.stringFromTimeInterval(seconds) ?: throw IllegalArgumentException("Cannot write $seconds seconds")
    }

    private fun roundingMode(rounding: Rounding): NSNumberFormatterRoundingMode = when (rounding) {
        Rounding.Ceiling -> NSNumberFormatterRoundCeiling
        Rounding.Floor -> NSNumberFormatterRoundFloor
        Rounding.Down -> NSNumberFormatterRoundDown
        Rounding.Up -> NSNumberFormatterRoundUp
        Rounding.HalfEven -> NSNumberFormatterRoundHalfEven
        Rounding.HalfDown -> NSNumberFormatterRoundHalfDown
        Rounding.HalfUp -> NSNumberFormatterRoundHalfUp
    }

    actual fun number(number: Number, settings: NumberSettings): String = locked {
        kept(settings to localeKey(settings.locale)) {
            NSNumberFormatter().apply {
                locale = locale(settings.locale)
                numberStyle = when (settings.style) {
                    NumberStyle.Decimal -> NSNumberFormatterDecimalStyle
                    NumberStyle.Percent -> NSNumberFormatterPercentStyle
                    NumberStyle.Scientific -> NSNumberFormatterScientificStyle
                    NumberStyle.SpellOut -> NSNumberFormatterSpellOutStyle
                    NumberStyle.Ordinal -> NSNumberFormatterOrdinalStyle
                }
                roundingMode = roundingMode(settings.rounding)
                settings.grouping?.let { usesGroupingSeparator = it }
                settings.significantDigits?.let {
                    usesSignificantDigits = true
                    minimumSignificantDigits = it.first.toULong()
                    maximumSignificantDigits = it.last.toULong()
                }
                settings.fractionDigits?.let {
                    minimumFractionDigits = it.first.toULong()
                    maximumFractionDigits = it.last.toULong()
                }
                settings.increment?.let { roundingIncrement = NSNumber(double = it) }
            }
        }.string(if (number.isIntegral()) NSNumber(longLong = number.toLong()) else NSNumber(double = number.toDouble()))
    }
}
