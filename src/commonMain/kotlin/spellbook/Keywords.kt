package spellbook

import kotlinx.datetime.Instant

/**
 * The standard keywords. Each reads its spec's fields by name through the [Context], so any field may itself be an
 * expression, and a failure says which field it came from.
 */
public object Keywords {

    /** `yes`: true when every `if` is true and no `unless` is. */
    public val yes: Keyword = Keyword { spec ->
        val ifs = if (spec.has("if")) list(spec, "if") { bool(it) } else emptyList()
        val unless = if (spec.has("unless")) list(spec, "unless") { bool(it) } else emptyList()
        ifs.all { it } && unless.none { it }
    }

    /** `this`: its `value`, unless its `condition` is false, which is a failure (so `either` moves on). */
    public val `this`: Keyword = Keyword { spec ->
        if (!bool(spec, "condition", true)) fail("Condition is false")
        value(spec, "value")
    }

    /** `either`: the first of a list of `this` specs that succeeds. Each candidate may itself be an expression. */
    public val either: Keyword = Keyword { spec ->
        val these = list(spec) { value(it) }
        var last: ComputeException? = null
        for (i in these.indices) {
            try {
                return@Keyword with(`this`) { compute(these[i]) }
            } catch (e: ComputeException) {
                last = e.within(i)
            }
        }
        throw ComputeException("No branch succeeded" + (last?.let { ", the last because ${it.message}" } ?: ""))
    }

    /** `exists`: whether its `value` computes without failing. */
    public val exists: Keyword = Keyword { spec ->
        spec.has("value") && try { value(spec, "value"); true } catch (e: ComputeException) { false }
    }

    /** `count`: the number of elements, entries or characters `of` has, or 0 when it is missing or fails. */
    public val count: Keyword = Keyword { spec ->
        val of = try { value(spec, "of") } catch (e: ComputeException) { return@Keyword 0 }
        when (of) {
            is List<*> -> of.size
            is Map<*, *> -> of.size
            is String -> of.length
            null -> 0
            else -> 1
        }
    }

    /** `error`: always fails, with its `message`. */
    public val error: Keyword = Keyword { spec -> fail(string(spec, "message")) }

    /** `item`: the value at a key path in the current element. */
    public val item: Keyword = Keyword { spec ->
        val element = element ?: fail("No current element to read ${spec.describe()} from")
        val path = spec as? List<*> ?: fail("Expected a key path but got ${spec.describe()}")
        element.at(path)
    }

    /**
     * `comparison`: one of `equal`, `matching`, `greater` or `less`, with `first_operand`, `second_operand` and an
     * optional `not`. `matching` is true when the second operand, a regular expression, matches part of the first.
     */
    public val comparison: Keyword = Keyword { spec ->
        val operation = (spec as? Map<*, *>)?.keys?.singleOrNull() as? String
            ?: fail("Expected one of equal, matching, greater or less but got ${spec.describe()}")
        field(spec, operation) { operands ->
            val left = value(operands, "first_operand")
            val right = value(operands, "second_operand")
            val not = bool(operands, "not", false)
            val answer = when (operation) {
                "equal" -> jsonEquals(left, right)
                "matching" -> {
                    if (left !is String || right !is String) fail("Matching needs two strings but got ${left.describe()} and ${right.describe()}")
                    Regex(right).containsMatchIn(left)
                }
                "greater", "less" -> {
                    // Dates are compared as seconds since 2001-01-01, so a date can be compared with a number.
                    val order = compareJson(left.orderable(), right.orderable())
                        ?: fail("Cannot tell which of ${left.describe()} and ${right.describe()} is $operation")
                    if (operation == "greater") order > 0 else order < 0
                }
                else -> fail("Unknown comparison $operation")
            }
            answer != not
        }
    }

    /** `map`: copies values computed from `src` into `dst` (which defaults to `src`) at the given key paths. */
    public val map: Keyword = Keyword { spec ->
        val src = value(spec, "src")
        val context = with(element = src)
        val dst = if (spec.has("dst")) context.value(spec, "dst") else src
        if (spec.has("copy")) context.field(spec, "copy") { copying(it, into = dst) } else dst
    }

    /** `array_filter`: the elements of `array` for which `predicate`, computed with each as the element, is true. */
    public val arrayFilter: Keyword = Keyword { spec ->
        val array = list(spec, "array")
        val out = ArrayList<Any?>()
        for (i in array.indices) {
            val keep = try { with(element = array[i]).bool(spec, "predicate") } catch (e: ComputeException) { throw e.within(i) }
            if (keep) out += array[i]
        }
        out
    }

    /** `array_map`: each element of `over` with `copy` applied as `map` does, into the element or a new map; optionally flattened. */
    public val arrayMap: Keyword = Keyword { spec ->
        var array = list(spec, "over")
        val intoSelf = bool(spec, "into_self", false)
        if (spec.has("copy")) {
            array = array.mapIndexed { i, element ->
                try {
                    with(element = element).field(spec, "copy") { copying(it, into = if (intoSelf) element else emptyMap<String, Any?>()) }
                } catch (e: ComputeException) {
                    throw e.within(i)
                }
            }
        }
        if (bool(spec, "flattened", false)) array.flatMap { it as? List<*> ?: listOf(it) } else array
    }

    /** `array_slice`: the elements of `of` from `from` up to `to`, clamped to the array, optionally reversed first. */
    public val arraySlice: Keyword = Keyword { spec ->
        val of = list(spec, "of")
        if (of.isEmpty()) fail("Array is empty")
        val array = if (bool(spec, "reversed", false)) of.reversed() else of
        val from = int(spec, "from", 0)
        val to = int(spec, "to", array.size)
        if (from > to) fail("Start index $from is greater than end index $to")
        array.subList(from.coerceIn(0, array.size), to.coerceIn(0, array.size))
    }

    /** `array_subscript`: the element of `of` at `index`, counting from the end when `reversed`. */
    public val arraySubscript: Keyword = Keyword { spec ->
        val index = int(spec, "index")
        val array = list(spec, "of")
        (if (bool(spec, "reversed", false)) array.reversed() else array).getOrElse(index) { fail("No element at $index of ${array.describe()}") }
    }

    /** `array_sort`: `array` sorted by each predicate in turn (a `key_path` and an `order`), stable for ties. */
    public val arraySort: Keyword = Keyword { spec ->
        val array = list(spec, "array")
        if (!spec.has("predicates")) return@Keyword array
        val predicates = field(spec, "predicates") { predicates ->
            val list = predicates as? List<*> ?: fail("Expected a list but got ${predicates.describe()}")
            list.mapIndexed { i, predicate ->
                try {
                    val path = predicate.field("key_path") as? List<*>
                    path to field(predicate, "order") { order(it) }
                } catch (e: ComputeException) {
                    throw e.within(i)
                }
            }
        }
        // Each element's keys are read once, not on every comparison.
        val keys = array.map { element -> predicates.map { (path, _) -> element.keyAt(path) } }
        array.indices.sortedWith { i, j ->
            for (p in predicates.indices) {
                val order = inOrder(keys[i][p], keys[j][p], predicates[p].second) ?: continue
                return@sortedWith order
            }
            0
        }.map { array[it] }
    }

    /** `array_zip`: the arrays in `together` interleaved, grouped one element of each per group unless `flattened`. */
    public val arrayZip: Keyword = Keyword { spec ->
        val arrays = list(spec, "together") { list(it) }
        val flattened = bool(spec, "flattened", false)
        if (arrays.isEmpty()) return@Keyword emptyList<Any?>()
        val rounds = arrays.minOf { it.size }
        val zipped = (0 until rounds).flatMap { i -> arrays.map { it[i] } }
        if (flattened) zipped else zipped.grouped(listOf(arrays.size), Overflow.Patterned)
    }

    /**
     * `array_group`: either `into` groups of the given `counts` (applied once, repeated as a pattern, or with the
     * rest in one last group, per `overflow`), or `by` a computed value, with groups ordered by that value.
     */
    public val arrayGroup: Keyword = Keyword { spec ->
        if (spec.has("into") == spec.has("by")) fail("Expected exactly one of into or by")
        val array = list(spec, "array")
        if (spec.has("into")) field(spec, "into") { into ->
            val counts = list(into, "counts") { int(it) }
            val overflow = if (into.has("overflow")) field(into, "overflow") { Overflow.parse(string(it)) } else Overflow.Trimmed
            if (into.has("remainder") && string(into, "remainder") != "trimmed") fail("Unsupported remainder")
            array.grouped(counts, overflow)
        } else field(spec, "by") { by ->
            val groups = mutableListOf<Pair<Any?, MutableList<Any?>>>()
            for (i in array.indices) {
                val index = try { with(element = array[i]).value(by, "value") } catch (e: ComputeException) { throw e.within(i) }
                val group = groups.firstOrNull { jsonEquals(it.first, index) }
                if (group != null) group.second += array[i] else groups += index to mutableListOf(array[i])
            }
            val descending = if (by.has("order")) field(by, "order") { order(string(it)) } else false
            groups.sortedWith { a, b -> inOrder(a.first, b.first, descending) ?: 0 }.map { it.second }
        }
    }

    /** `number`: the `abs`, `ceil` or `floor` of a number. Integers stay integers. */
    public val number: Keyword = Keyword { spec ->
        field(spec, "from") { from ->
            fun num(key: String): Number = field(from, key) { value(it) as? Number ?: fail("Expected a number but got ${it.describe()}") }
            when {
                from.has("abs") -> when (val n = num("abs")) {
                    is Int -> kotlin.math.abs(n)
                    is Long -> kotlin.math.abs(n)
                    else -> kotlin.math.abs(n.toDouble())
                }
                from.has("ceil") -> num("ceil").let { if (it.isIntegral()) it else kotlin.math.ceil(it.toDouble()) }
                from.has("floor") -> num("floor").let { if (it.isIntegral()) it else kotlin.math.floor(it.toDouble()) }
                else -> fail("Expected one of abs, ceil or floor")
            }
        }
    }

    /** `date`: a date `since` the Unix `epoch` (seconds), or `from` an `iso` 8601 string. */
    public val date: Keyword = Keyword { spec ->
        if (spec.has("since") && map(spec, "since").has("epoch")) {
            return@Keyword field(spec, "since") { Instant.fromEpochSeconds(0).plusSeconds(double(it, "epoch")) }
        }
        if (spec.has("from") && map(spec, "from").has("iso")) {
            return@Keyword field(spec, "from") { from ->
                field(from, "iso") { iso ->
                    val text = string(iso)
                    runCatching { Instant.parse(text) }.getOrElse { fail("Not an ISO 8601 date: ${text.describe()}") }
                }
            }
        }
        fail("Expected since.epoch (seconds since 1970) or from.iso (an ISO 8601 string)")
    }

    /** `seconds`: the number of seconds `from` one date `to` another. */
    public val seconds: Keyword = Keyword { spec ->
        val from = instant(spec, "from")
        val to = instant(spec, "to")
        to.secondsSinceEpoch() - from.secondsSinceEpoch()
    }

    public val standard: Map<String, Keyword> = mapOf(
        "array_filter" to arrayFilter,
        "array_group" to arrayGroup,
        "array_map" to arrayMap,
        "array_slice" to arraySlice,
        "array_sort" to arraySort,
        "array_subscript" to arraySubscript,
        "array_zip" to arrayZip,
        "comparison" to comparison,
        "count" to count,
        "date" to date,
        "either" to either,
        "error" to error,
        "exists" to exists,
        "item" to item,
        "map" to map,
        "number" to number,
        "seconds" to seconds,
        "this" to `this`,
        "yes" to yes,
    )
}

private fun order(name: Any?): Boolean = when (name) {
    "ascending" -> false
    "descending" -> true
    else -> fail("Expected ascending or descending but got ${name.describe()}")
}

/**
 * Applies `map`'s copies (each a `value` and a key path `to`) to [into], with the source as the current element.
 *
 * The result is built in place: containers are copied the first time a copy writes into them and mutated after
 * that, so several copies into one object don't each copy it again. Input data is never mutated.
 */
private fun Context.copying(copies: Any?, into: Any?): Any? {
    val owned = Owned()
    var dst = into
    for ((i, copy) in list(copies) { map(it) }.withIndex()) {
        try {
            val value = value(copy, "value")
            val path = list(copy, "to")
            // An empty path replaces the whole value.
            dst = if (path.isEmpty()) value else owned.setting(dst, path, 0, value)
        } catch (e: ComputeException) {
            throw e.within(i)
        }
    }
    return dst
}

/** The containers one `copying` created, which it may therefore mutate. Few enough to search by identity. */
private class Owned {
    private val containers = ArrayList<Any>(4)

    private fun mine(c: Any?) = c != null && containers.any { it === c }

    private fun map(from: Map<*, *>?): MutableMap<String, Any?> {
        @Suppress("UNCHECKED_CAST")
        if (mine(from)) return from as MutableMap<String, Any?>
        val map = LinkedHashMap<String, Any?>((from?.size ?: 0) + 2)
        from?.forEach { (k, v) -> map[k as String] = v }
        containers += map
        return map
    }

    private fun list(from: List<*>): MutableList<Any?> {
        @Suppress("UNCHECKED_CAST")
        if (mine(from)) return from as MutableList<Any?>
        return ArrayList<Any?>(from).also { containers += it }
    }

    /**
     * Sets [value] at `path[i]` and below. On the way down, an empty value (null, an empty string or collection) is
     * replaced by a list or a map, depending on whether the next key is an index or a string; lists are padded with
     * nulls up to an index; and an index used on a map becomes a string key.
     */
    fun setting(target: Any?, path: List<*>, i: Int, value: Any?): Any? {
        if (i == path.size) return when (target) {
            is Map<*, *> -> value as? Map<*, *> ?: fail("Cannot set ${target.describe()} to ${value.describe()}")
            is List<*> -> value as? List<*> ?: fail("Cannot set ${target.describe()} to ${value.describe()}")
            else -> value
        }
        val key = path[i]
        return when (target) {
            is Map<*, *> -> {
                val name = when (key) {
                    is String -> key
                    is Number -> (key.toIntOrNull() ?: fail("Bad index $key")).toString()
                    else -> fail("Bad key $key")
                }
                val map = map(target)
                map[name] = descending(map[name], path, i + 1, value)
                map
            }
            is List<*> -> {
                if (key !is Number) return value as? List<*> ?: fail("Cannot set ${target.describe()} to ${value.describe()}")
                val index = key.toIntOrNull()?.takeIf { it >= 0 } ?: fail("Bad index $key")
                val list = list(target)
                while (list.size <= index) list += null
                list[index] = descending(list[index], path, i + 1, value)
                list
            }
            else -> fail("Path indexing into JSON leaf ${target.describe()} must be empty - got: $path")
        }
    }

    private fun descending(child: Any?, path: List<*>, i: Int, value: Any?): Any? = when {
        i == path.size -> value
        child.jsonCount() == 0 -> setting(if (path[i] is Number) list(emptyList<Any?>()) else map(null), path, i, value)
        else -> setting(child, path, i, value)
    }
}

private fun Any?.orderable(): Any? = if (this is Instant) (this.secondsSinceEpoch() - referenceDate.secondsSinceEpoch()) else this

/** A sort key: the value at [path], or [NoKey] when there is none, so that the next predicate decides. */
private fun Any?.keyAt(path: List<*>?): Any? = if (path == null) this else try { at(path) } catch (e: ComputeException) { NoKey }

private object NoKey

/** Orders two sort keys: equal or incomparable keys give null, so that the next predicate decides. */
private fun inOrder(a: Any?, b: Any?, descending: Boolean): Int? {
    if (a === NoKey || b === NoKey || jsonEquals(a, b)) return null
    val order = compareJson(a.orderable(), b.orderable()) ?: return null
    return if (descending) -order else order
}

internal enum class Overflow {
    Trimmed, Grouped, Patterned;

    companion object {
        fun parse(name: String): Overflow = when (name) {
            "trimmed" -> Trimmed
            "grouped" -> Grouped
            "patterned" -> Patterned
            else -> fail("Unknown overflow $name")
        }
    }
}

/** Splits into groups of [counts]; a last group that would be short is dropped. */
internal fun <T> List<T>.grouped(counts: List<Int>, overflow: Overflow): List<List<T>> {
    if (counts.isEmpty() || counts.any { it <= 0 }) fail("Group counts must be positive: $counts")
    val groups = mutableListOf<List<T>>()
    var start = 0
    var i = 0
    while (true) {
        if (i == counts.size) {
            when (overflow) {
                Overflow.Trimmed -> break
                Overflow.Grouped -> { if (start < size) groups += subList(start, size); break }
                Overflow.Patterned -> i = 0
            }
        }
        val end = start + counts[i]
        if (end > size) break
        groups += subList(start, end)
        start = end
        i++
    }
    return groups
}

/** The value at a key path of string keys (into maps) and integer indices (into lists). */
internal fun Any?.at(path: List<*>): Any? = path.fold(this) { value, key ->
    when (key) {
        is String -> {
            val map = value as? Map<*, *>
            if (map == null || key !in map) fail("No value at $key in ${value.describe()}")
            map[key]
        }
        is Number -> {
            val index = key.toIntOrNull() ?: fail("Bad index $key")
            val list = value as? List<*>
            if (list == null || index !in list.indices) fail("No value at $index in ${value.describe()}")
            list[index]
        }
        else -> fail("Bad key $key")
    }
}

/** The size of a collection or string, 0 for null and 1 for any other leaf. */
internal fun Any?.jsonCount(): Int = when (this) {
    null -> 0
    is List<*> -> size
    is Map<*, *> -> size
    is String -> length
    else -> 1
}
