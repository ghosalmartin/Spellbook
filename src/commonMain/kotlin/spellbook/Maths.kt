package spellbook

import kotlin.math.pow
import kotlin.random.Random

/**
 * `math`: arithmetic, rounding, and totals over lists. Whole numbers stay whole: when every number in is an integer
 * and the answer is whole, the answer is an integer (an [Int], or a [Long] when it doesn't fit), so 6 divided by 3
 * is 2 and 7 divided by 2 is 3.5. Any number with a fraction in gives a [Double], as `number` does. An integer answer
 * too big for a [Long] becomes a [Double] rather than overflowing. An answer that isn't finite fails.
 */
internal object Maths {

    /** A binary operation's numbers, as a list of two, in the order they are written in a formula. */
    private fun operands(name: String, first: String, second: String) =
        option(name, Shape.ListOf(Shape.Number, minItems = 2), "Two numbers: the $first, then the $second.")

    private val rounding = optional("rounding", Shape.Choice(Rounding.entries.map { it.label }), "How to round: ceiling, floor, down (towards zero), up (away from zero), half_even, half_down or half_up (halves away from zero); half_up if absent.")

    private val aggregate = Shape.OneOf(
        Shape.ListOf(Shape.Number),
        Shape.Fields(
            required("array", Shape.ListOf(Shape.Anything), "The elements."),
            optional("key_path", Shape.keyPath(), "Where to find the number in each element; the element itself if absent."),
        ),
    )

    private fun option(name: String, shape: Shape, description: String) = Shape.Fields(required(name, shape, description))

    val signature: Signature = Signature(
        "Arithmetic: `add`, `subtract`, `multiply`, `divide`, `modulo`, `power`, `negate`, `round`, `clamp` or `interpolate`; totals of a list with `sum`, `average`, `min` or `max`; or a `random` integer. Integers in give an integer out when the answer is whole.",
        Shape.OneOf(
            option("add", Shape.ListOf(Shape.Number), "Numbers to add up; 0 if there are none."),
            operands("subtract", "number", "number to take from it"),
            option("multiply", Shape.ListOf(Shape.Number), "Numbers to multiply together; 1 if there are none."),
            operands("divide", "dividend", "divisor, which may not be 0"),
            operands("modulo", "dividend", "divisor, which may not be 0; the answer has the divisor's sign, so -1 modulo 3 is 2"),
            operands("power", "base", "exponent"),
            option("negate", Shape.Number, "The number to negate."),
            option(
                "round",
                Shape.Fields(
                    required("value", Shape.Number, "The number to round."),
                    optional("places", Shape.Integer(minimum = -MAX_DIGITS.toLong(), maximum = MAX_DIGITS.toLong()), "Digits to keep after the decimal point, or before it when negative, so -2 rounds to hundreds; 0 if absent, which gives an integer."),
                    rounding,
                ),
                "A number rounded to decimal places, as written in decimal, so 1.005 rounds to 1.01.",
            ),
            option(
                "clamp",
                Shape.Fields(
                    required("value", Shape.Number, "The number."),
                    required("min", Shape.Number, "The least it may be."),
                    required("max", Shape.Number, "The most it may be; not less than min."),
                ),
                "A number kept between a least and a most value.",
            ),
            option(
                "interpolate",
                Shape.Fields(
                    required("from", Shape.Number, "The value at amount 0."),
                    required("to", Shape.Number, "The value at amount 1."),
                    required("amount", Shape.Number, "How far from `from` to `to`, usually from 0 to 1; outside that it extrapolates."),
                ),
                "The number an amount of the way between two others.",
            ),
            option("sum", aggregate, "Numbers, or elements to read a number from at a key path, to add up; 0 if there are none."),
            option("average", aggregate, "Numbers, or elements to read a number from at a key path, to take the mean of; fails if there are none."),
            option("min", aggregate, "Numbers, or elements to read a number from at a key path, to find the least of; fails if there are none."),
            option("max", aggregate, "Numbers, or elements to read a number from at a key path, to find the greatest of; fails if there are none."),
            option(
                "random",
                Shape.Fields(
                    required("min", Shape.Integer(), "The least it may be."),
                    required("max", Shape.Integer(), "The most it may be; not less than min."),
                ),
                "A random integer from min to max, both included, drawn afresh each time the expression is computed.",
            ),
        ),
    )

    private val operations = listOf(
        "add", "subtract", "multiply", "divide", "modulo", "power", "negate", "round", "clamp", "interpolate",
        "sum", "average", "min", "max", "random",
    )

    fun Context.compute(spec: Any?): Any {
        val present = operations.filter { spec.has(it) }
        if (present.size != 1) fail { "Expected one of ${operations.joinToString()} but got ${spec.describe()}" }
        val operation = present.single()
        return field(spec, operation) { operate(operation, it) }.let { answer ->
            if (answer is Number && !answer.toDouble().isFinite()) within(operation) { fail { "The answer, $answer, isn't finite" } }
            if (answer is Long) answer.narrowed() else answer
        }
    }

    private fun Context.operate(operation: String, spec: Any?): Any = when (operation) {
        "add" -> list(spec) { number(it) }.fold(0 as Number) { a, b -> plus(a, b) }
        "subtract" -> two(spec).let { (a, b) -> plus(a, negated(b)) }
        "multiply" -> list(spec) { number(it) }.fold(1 as Number) { a, b -> times(a, b) }
        "divide" -> two(spec).let { (a, b) -> divided(a, b) }
        "modulo" -> two(spec).let { (a, b) -> modulo(a, b) }
        "power" -> two(spec).let { (a, b) -> power(a, b) }
        "negate" -> negated(number(spec))
        "round" -> {
            val value = number(spec, "value")
            val places = int(spec, "places", 0)
            if (places !in -MAX_DIGITS..MAX_DIGITS) within("places") { fail { "Expected from -$MAX_DIGITS to $MAX_DIGITS places but got $places" } }
            round(value, places, rounding(spec))
        }
        "clamp" -> {
            val value = number(spec, "value")
            val min = number(spec, "min")
            val max = number(spec, "max")
            if (compareNumbers(min, max)!! > 0) fail { "Expected min, $min, to be no more than max, $max" }
            when {
                compareNumbers(value, min)!! < 0 -> min
                compareNumbers(value, max)!! > 0 -> max
                else -> value
            }
        }
        "interpolate" -> {
            val from = number(spec, "from")
            val to = number(spec, "to")
            val amount = number(spec, "amount")
            plus(from, times(plus(to, negated(from)), amount))
        }
        "sum" -> numbers(spec).fold(0 as Number) { a, b -> plus(a, b) }
        "average" -> numbers(spec).let { numbers ->
            if (numbers.isEmpty()) fail("Expected at least one number to average")
            divided(numbers.fold(0 as Number) { a, b -> plus(a, b) }, numbers.size)
        }
        "min", "max" -> numbers(spec).let { numbers ->
            if (numbers.isEmpty()) fail { "Expected at least one number to find the $operation of" }
            if (operation == "min") numbers.reduce { a, b -> if (compareNumbers(b, a)!! < 0) b else a }
            else numbers.reduce { a, b -> if (compareNumbers(b, a)!! > 0) b else a }
        }
        "random" -> {
            val min = int(spec, "min")
            val max = int(spec, "max")
            if (min > max) fail { "Expected min, $min, to be no more than max, $max" }
            Random.nextLong(min.toLong(), max.toLong() + 1)
        }
        else -> error("Unreachable: $operation")
    }

    /** The two numbers of a binary operation. */
    private fun Context.two(spec: Any?): Pair<Number, Number> {
        val numbers = list(spec) { number(it) }
        if (numbers.size != 2) fail { "Expected two numbers but got ${numbers.size}" }
        return numbers[0] to numbers[1]
    }

    /** The numbers of a total: a list of them, or elements with a number at a key path in each. */
    private fun Context.numbers(spec: Any?): List<Number> = when (val value = value(spec)) {
        is List<*> -> list(value) { number(it) }
        is Map<*, *> -> {
            val array = list(value, "array")
            val path = if (value.has("key_path")) list(value, "key_path") else emptyList()
            within("array") {
                array.mapIndexed { i, element ->
                    within(i) {
                        val found = element.lookup(path)
                        if (found === Missing) fail { element.whyMissing(path) }
                        number(found)
                    }
                }
            }
        }
        else -> fail { "Expected a list of numbers, or an array and a key_path, but got ${value.describe()}" }
    }

    private fun Context.rounding(spec: Any?): Rounding = if (!spec.has("rounding")) Rounding.HalfUp else field(spec, "rounding") {
        val name = string(it)
        Rounding.entries.firstOrNull { rounding -> rounding.label == name }
            ?: fail { "Expected one of ${Rounding.entries.joinToString { rounding -> rounding.label }} but got ${name.describe()}" }
    }
}

/** A finite number, as a [Long] when it is an integer and a [Double] otherwise. */
internal fun Context.number(spec: Any?): Number {
    val value = value(spec)
    val n = value as? Number ?: fail { "Expected a number but got ${value.describe()}" }
    if (n.isIntegral()) return n.toLong()
    val double = n.toDouble()
    if (!double.isFinite()) fail { "Expected a finite number but got $n" }
    return double
}

internal fun Context.number(spec: Any?, name: String): Number = field(spec, name) { number(it) }

/** [n] rounded to [places] as [Decimal] does: an integer when no places are kept, otherwise a [Double]. */
internal fun round(n: Number, places: Int, rounding: Rounding): Number {
    if (n.isIntegral() && places >= 0) return n
    val rounded = Decimal.of(n).rounded(places, rounding).number()
    return if (places > 0) rounded.toDouble() else rounded
}

private fun Number.bothIntegral(other: Number) = isIntegral() && other.isIntegral()

private fun plus(a: Number, b: Number): Number {
    if (a.bothIntegral(b)) {
        val x = a.toLong()
        val y = b.toLong()
        val sum = x + y
        if (((x xor sum) and (y xor sum)) >= 0) return sum
    }
    return a.toDouble() + b.toDouble()
}

private fun negated(n: Number): Number = if (n.isIntegral() && n.toLong() != Long.MIN_VALUE) -n.toLong() else -n.toDouble()

private fun times(a: Number, b: Number): Number {
    if (a.bothIntegral(b)) {
        val x = a.toLong()
        val y = b.toLong()
        val product = x * y
        val overflowed = x != 0L && (product / x != y || (x == -1L && y == Long.MIN_VALUE))
        if (!overflowed) return product
    }
    return a.toDouble() * b.toDouble()
}

private fun Context.divided(a: Number, b: Number): Number {
    if (b.toDouble() == 0.0) fail { "Cannot divide $a by zero" }
    if (a.bothIntegral(b)) {
        val x = a.toLong()
        val y = b.toLong()
        if (x % y == 0L && !(x == Long.MIN_VALUE && y == -1L)) return x / y
    }
    return a.toDouble() / b.toDouble()
}

private fun Context.modulo(a: Number, b: Number): Number {
    if (b.toDouble() == 0.0) fail { "Cannot take $a modulo zero" }
    if (a.bothIntegral(b)) return a.toLong().mod(b.toLong())
    // A tiny dividend of the other sign, such as -1e-20 modulo 3, rounds to the divisor itself, which is outside the
    // cycle: it is 0 there.
    val answer = a.toDouble().mod(b.toDouble())
    return if (answer == b.toDouble()) 0.0 else answer
}

private fun Context.power(base: Number, exponent: Number): Number {
    if (base.bothIntegral(exponent) && exponent.toLong() >= 0) {
        val b = base.toLong()
        val e = exponent.toLong()
        // Only 0, 1 and -1 have powers past the 63rd that fit in a Long, and theirs repeat.
        when (b) {
            0L -> return if (e == 0L) 1L else 0L
            1L -> return 1L
            -1L -> return if (e % 2 == 0L) 1L else -1L
        }
        var result: Number = 1L
        for (i in 0 until e.coerceAtMost(64)) {
            result = times(result, b)
            if (result !is Long) break
        }
        if (result is Long) return result
    }
    val answer = base.toDouble().pow(exponent.toDouble())
    if (answer.isNaN()) fail { "$base to the power $exponent isn't a real number" }
    return answer
}
