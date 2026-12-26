package spellbook

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.toDuration

/**
 * The standard keywords. Each reads its spec's fields by name through the [Context], so any field may itself be an
 * expression, and a failure says which field it came from.
 */
public object Keywords {

    private val thisShape = Shape.Fields(
        optional("condition", Shape.Bool, "Whether to return the value; true if absent."),
        required("value", Shape.Anything, "The value."),
    )

    private val operands = Shape.Fields(
        required("first_operand", Shape.Anything, "The first operand."),
        required("second_operand", Shape.Anything, "The second operand."),
        optional("not", Shape.Bool, "Negate the answer."),
    )

    private val copyShape = Shape.Fields(
        required("value", Shape.Anything, "The value to copy."),
        required("to", Shape.keyPath(), "Where to put it; an empty path replaces the whole value."),
    )

    private val order = Shape.Choice(listOf("ascending", "descending"))

    /** `yes`: true when every `if` is true and no `unless` is. */
    public val yes: Keyword = keyword(
        Signature(
            "True when every `if` is true and no `unless` is.",
            Shape.Fields(
                optional("if", Shape.ListOf(Shape.Bool), "Conditions that must all be true."),
                optional("unless", Shape.ListOf(Shape.Bool), "Conditions that must all be false."),
            ),
        ),
    ) { spec ->
        // Stops at the first condition that decides the answer, so later ones may fail without failing it. A
        // condition that is loading doesn't decide anything, so the rest are still read: one of them may decide
        // the answer anyway, and the values they wait for are found now rather than one at a time.
        val waiting = Waiting()
        fun Context.all(name: String, expected: Boolean): Any? {
            if (!spec.has(name)) return true
            val conditions = attempt(spec, name) { it as? List<*> ?: failed { "Expected a list but got ${it.describe()}" } }
            if (conditions === Failed) return Failed
            conditions as List<*>
            for (i in conditions.indices) {
                val condition = attempt(conditions[i]) { toBool(it) }
                if (condition === Failed) {
                    evaluation.within(i)
                    evaluation.within(name)
                    if (waiting.note(evaluation)) continue
                    return Failed
                }
                if (condition != expected) return false
            }
            return true
        }
        val ifs = all("if", expected = true)
        when {
            ifs != true -> ifs
            else -> all("unless", expected = false).let { if (it == true) waiting.failure(evaluation) ?: true else it }
        }
    }

    /** `any`: whether any of a list of conditions is true. */
    public val any: Keyword = keyword(
        Signature(
            "True when any of its conditions is true, reading them in order and stopping at the first that is.",
            Shape.ListOf(Shape.Bool),
            computed = true,
        ),
    ) { spec ->
        val conditions = elements(spec)
        // A condition that is loading doesn't decide anything: a later one that is true decides the answer anyway.
        val waiting = Waiting()
        for (i in conditions.indices) {
            val condition = attempt(conditions[i]) { toBool(it) }
            if (condition === Failed) {
                evaluation.within(i)
                if (waiting.note(evaluation)) continue
                return@keyword Failed
            }
            if (condition == true) return@keyword true
        }
        waiting.failure(evaluation) ?: false
    }

    /** `object`: a map whose values are computed. */
    public val `object`: Keyword = keyword(
        Signature(
            "A map with each of its values computed, so that a map can hold expressions. Values are computed one level deep: nest `object` for more.",
            Shape.MapOf(Shape.Anything),
        ),
    ) { spec ->
        val fields = spec.asMap() ?: return@keyword failed { "Expected a map but got ${spec.describe()}" }
        val out = LinkedHashMap<String, Any?>(fields.size + fields.size / 3 + 1)
        val waiting = Waiting()
        for ((name, value) in fields) {
            val computed = attempt(value)
            if (computed === Failed) {
                evaluation.within(name)
                if (waiting.note(evaluation)) continue
                return@keyword Failed
            }
            out[name] = computed
        }
        waiting.failure(evaluation) ?: out
    }

    /** `list`: a list whose elements are computed. */
    public val list: Keyword = keyword(
        Signature(
            "A list with each of its elements computed, so that a list can hold expressions.",
            Shape.ListOf(Shape.Anything),
        ),
    ) { spec -> list(spec) }

    /** `this`: its `value`, unless its `condition` is false, which is a failure (so `either` moves on). */
    public val `this`: Keyword = keyword(
        Signature("Its `value`, or a failure if its `condition` is false, so that `either` moves on.", thisShape),
    ) { spec ->
        val condition = if (spec.has("condition")) attempt(spec, "condition") { toBool(it) } else true
        when (condition) {
            Failed -> Failed
            false -> failed { "Condition is false" }
            else -> attempt(spec, "value")
        }
    }

    /** `either`: the first of a list of `this` specs that succeeds. Each candidate may itself be an expression. */
    public val either: Keyword = keyword(
        Signature(
            "The value of the first `this` that succeeds, like a chain of if and else if.",
            Shape.ListOf(thisShape, minItems = 1),
            computed = true,
        ),
    ) { spec ->
        val these = elements(spec)
        if (these.isEmpty()) return@keyword failed { "No branches" }
        // The last failure, which points where a fix most often belongs: still the latest if it was the last branch,
        // otherwise kept, since the branches after it may fail and recover inside.
        var lastFailed = false
        var kept: Snapshot? = null
        for (i in these.indices) {
            // Each candidate is computed only when it is reached, so a later one may fail without failing this.
            val candidate = attempt(these[i])
            if (candidate !== Failed) {
                // A false condition is the usual way a branch declines, so it moves on without failing.
                val condition = if (candidate.has("condition")) attempt(candidate, "condition") { toBool(it) } else true
                if (condition == false) {
                    lastFailed = false
                    continue
                }
                val value = if (condition === Failed) Failed else attempt(candidate, "value")
                if (value !== Failed) return@keyword value
            }
            evaluation.path += i
            // A branch waiting for data might yet succeed, so the choice waits too.
            if (failedLoading()) return@keyword Failed
            lastFailed = true
            kept = if (i < these.lastIndex) evaluation.snapshot() else null
        }
        when {
            lastFailed -> evaluation.restated("No branch succeeded; the last failed because ")
            kept != null -> {
                evaluation.restore(kept)
                evaluation.restated("No branch succeeded; the last failed because ")
            }
            else -> failed { "No branch's condition is true" }
        }
    }

    /** `exists`: whether its `value` computes without failing. */
    public val exists: Keyword = keyword(
        Signature(
            "Whether its `value` computes without failing.",
            Shape.Fields(optional("value", Shape.Anything, "The value to try.")),
        ),
    ) { spec ->
        if (!spec.has("value")) return@keyword false
        // A value that is loading may yet exist, so it is passed on.
        if (attempt(spec, "value") !== Failed) true else if (failedLoading()) Failed else false
    }

    /**
     * `literal`: its spec, as it is, not computed. An expression inside it is kept as data, to be stored, passed on
     * and computed later, somewhere else.
     */
    public val literal: Keyword = keyword(
        Signature("Its spec as it is, not computed, so that an expression inside it is kept as data, to compute later.", Shape.Anything),
    ) { spec -> spec }

    /** `count`: the number of elements, entries or characters `of` has, or 0 when it is missing or fails. */
    public val count: Keyword = keyword(
        Signature(
            "The number of elements in a list, entries in a map or characters in a string; 0 if it is missing or fails.",
            Shape.Fields(optional("of", Shape.Anything, "What to count.")),
        ),
    ) { spec ->
        val of = attempt(spec, "of")
        if (of === Failed) return@keyword if (failedLoading()) Failed else 0
        when (of) {
            is List<*> -> of.size
            is Map<*, *> -> of.size
            is String -> of.length
            null -> 0
            else -> 1
        }
    }

    /** `error`: always fails, with its `message`. */
    public val error: Keyword = keyword(
        Signature(
            "Always fails with its `message`, to reach a `default` or the next branch of an `either`.",
            Shape.Fields(required("message", Shape.Text, "Why it failed.")),
        ),
    ) { spec ->
        val message = attempt(spec, "message") { it as? String ?: failed { "Expected a string but got ${it.describe()}" } }
        if (message === Failed) Failed else evaluation.failed(message as String, null)
    }

    /** `item`: the value at a key path in the current element. */
    public val item: Keyword = keyword(
        Signature(
            "The value at a key path in the current element, inside `array_filter`, `array_map`, `array_group` or `map`. A key may be an expression.",
            Shape.keyPath(),
        ),
    ) { spec ->
        if (!hasElement) return@keyword failed { "No current element to read ${spec.describe()} from" }
        var path = spec as? List<*> ?: return@keyword failed { "Expected a key path but got ${spec.describe()}" }
        // Keys written out are used as they are; only a path with an expression in it costs a copy.
        if (path.any { it.isExpression() }) {
            val keys = ArrayList<Any?>(path.size)
            val waiting = Waiting()
            for (i in path.indices) {
                val key = attempt(path[i])
                if (key === Failed) {
                    evaluation.within(i)
                    if (waiting.note(evaluation)) continue
                    return@keyword Failed
                }
                keys += key
            }
            waiting.failure(evaluation)?.let { return@keyword it }
            path = keys
        }
        val value = element.lookup(path)
        if (value === Missing) failed { element.whyMissing(path) } else value
    }

    /**
     * `comparison`: one of `equal`, `matching`, `containing`, `starting`, `ending`, `greater` or `less`, with
     * `first_operand`, `second_operand` and an optional `not`. `matching` is true when the second operand, a regular
     * expression, matches part of the first; `containing`, `starting` and `ending` ignore case.
     */
    public val comparison: Keyword = keyword(
        Signature(
            "Compares two operands: `equal`, `matching` (the second, a regular expression of at most 1,000 characters, matches part of the first, of at most 10,000), `containing`, `starting` or `ending` (the first contains, starts with or ends with the second, ignoring case), `greater` or `less`.",
            Shape.OneOf(listOf("equal", "matching", "containing", "starting", "ending", "greater", "less").map { op ->
                Shape.Fields(required(op, operands, "The operands to compare.", computed = false))
            }),
        ),
    ) { spec ->
        val operation = (spec as? Map<*, *>)?.keys?.singleOrNull() as? String
            ?: return@keyword failed { "Expected one of equal, matching, containing, starting, ending, greater or less but got ${spec.describe()}" }
        if (operation !in comparisons) return@keyword failed { "Unknown comparison $operation" }.let { evaluation.within(operation) }
        val operands = spec[operation]
        val left = attempt(operands, "first_operand")
        // A first operand that is loading doesn't stop the second being read, to find what that waits for too.
        val waiting = Waiting()
        if (left === Failed && !waiting.note(evaluation)) return@keyword evaluation.within(operation)
        val right = attempt(operands, "second_operand")
        if (right === Failed) return@keyword evaluation.within(operation)
        if (left === Failed) return@keyword waiting.failure(evaluation)?.let { evaluation.within(operation) }
        val not = if (operands.has("not")) attempt(operands, "not") { toBool(it) } else false
        if (not === Failed) return@keyword evaluation.within(operation)
        val answer: Any = when (operation) {
            "equal" -> equalJson(left, right)
            "matching" ->
                if (left !is String || right !is String) failed { "Matching needs two strings but got ${left.describe()} and ${right.describe()}" }
                // A bad regular expression throws, which is rare enough to leave as a throw.
                else within(operation) { regex(right, left).containsMatchIn(left) }
            "containing" ->
                if (left !is String || right !is String) failed { "Containing needs two strings but got ${left.describe()} and ${right.describe()}" }
                else left.contains(right, ignoreCase = true)
            "starting" ->
                if (left !is String || right !is String) failed { "Starting needs two strings but got ${left.describe()} and ${right.describe()}" }
                else left.startsWith(right, ignoreCase = true)
            "ending" ->
                if (left !is String || right !is String) failed { "Ending needs two strings but got ${left.describe()} and ${right.describe()}" }
                else left.endsWith(right, ignoreCase = true)
            "greater", "less" -> {
                // A date also compares with a number of seconds since 1970 or an ISO 8601 string. NaN has no order.
                val order = compareJson(left, right)
                if (order == null) failed { "Cannot tell which of ${left.describe()} and ${right.describe()} is $operation" }
                else if (operation == "greater") order > 0 else order < 0
            }
            else -> error("Unreachable: $operation")
        }
        if (answer === Failed) evaluation.within(operation) else answer != not
    }

    private val comparisons = setOf("equal", "matching", "containing", "starting", "ending", "greater", "less")

    /** `map`: copies values computed from `src` into `dst` (which defaults to `src`) at the given key paths. */
    public val map: Keyword = keyword(
        Signature(
            "`src` (or `dst`) with computed values copied in at key paths. Inside, `item` reads from `src`.",
            Shape.Fields(
                required("src", Shape.Anything, "The source, which `item` reads from."),
                optional("dst", Shape.Anything, "Where to copy into; `src` if absent."),
                optional("copy", Shape.ListOf(copyShape), "The values to copy and where to."),
            ),
        ),
    ) { spec ->
        val src = value(spec, "src")
        val context = with(element = src)
        val dst = if (spec.has("dst")) context.value(spec, "dst") else src
        if (spec.has("copy")) context.field(spec, "copy") { copying(it, into = dst) } else dst
    }

    /** `array_filter`: the elements of `array` for which `predicate`, computed with each as the element, is true. */
    public val arrayFilter: Keyword = keyword(
        Signature(
            "The elements of `array` for which `predicate` is true. Inside the predicate, `item` reads the element.",
            Shape.Fields(
                required("array", Shape.ListOf(Shape.Anything), "The elements to filter."),
                required("predicate", Shape.Bool, "Computed for each element."),
            ),
        ),
    ) { spec ->
        val array = list(spec, "array")
        val out = ArrayList<Any?>()
        // An element whose predicate is loading doesn't stop the others, so that one evaluation finds every value
        // they wait for. The answer is loading all the same.
        val waiting = Waiting()
        for (i in array.indices) {
            val keep = with(element = array[i]).attempt(spec, "predicate") { toBool(it) }
            if (keep === Failed) {
                evaluation.within(i)
                if (waiting.note(evaluation)) continue
                return@keyword Failed
            }
            if (keep == true) out += array[i]
        }
        waiting.failure(evaluation) ?: out
    }

    /** `array_map`: each element of `over` with `copy` applied as `map` does, into the element or a new map; optionally flattened. */
    public val arrayMap: Keyword = keyword(
        Signature(
            "Each element of `over` with `copy` applied as `map` does, into the element or a new map.",
            Shape.Fields(
                required("over", Shape.ListOf(Shape.Anything), "The elements to map."),
                optional("copy", Shape.ListOf(copyShape), "The values to copy, read from each element, and where to."),
                optional("into_self", Shape.Bool, "Copy into each element rather than into a new map."),
                optional("flattened", Shape.Bool, "Flatten list results into one list."),
                optional("index_to", Shape.Text, "A key to put each element's index at, from 0, in each result that is a map, as when an element must say where it is."),
            ),
        ),
    ) { spec ->
        var array = list(spec, "over")
        val intoSelf = bool(spec, "into_self", false)
        val indexTo = if (spec.has("index_to")) string(spec, "index_to") else null
        if (spec.has("copy")) {
            // What doesn't depend on the element (the list of copies, and key paths written out in full) is read
            // once, rather than once per element.
            val plan = plan(spec.field("copy"))
            val owned = Owned(this)
            val waiting = Waiting()
            array = array.mapIndexed { i, element ->
                val into = if (intoSelf) element else emptyMap<String, Any?>()
                try {
                    within(i) {
                        with(element = element).field(spec, "copy") { if (plan != null) copying(plan, into, owned) else copying(it, into) }
                    }
                } catch (e: Unwind) {
                    // Carries on past an element that is loading, as array_filter does.
                    if (!waiting.note(evaluation)) throw e
                    null
                }
            }
            if (waiting.failure(evaluation) != null) throw evaluation.unwind
        }
        if (indexTo != null) array = array.mapIndexed { i, result -> if (result is Map<*, *>) result + (indexTo to i) else result }
        if (bool(spec, "flattened", false)) array.flatMap { it as? List<*> ?: listOf(it) } else array
    }

    /** `array_slice`: the elements of `of` from `from` up to `to`, clamped to the array, optionally reversed first. */
    public val arraySlice: Keyword = keyword(
        Signature(
            "The elements of `of` from `from` up to but not including `to`, clamped to the list; fails on an empty list.",
            Shape.Fields(
                required("of", Shape.ListOf(Shape.Anything, minItems = 1), "The list to slice."),
                optional("from", Shape.Integer(), "The first index; 0 if absent."),
                optional("to", Shape.Integer(), "The index to stop before; the end if absent."),
                optional("reversed", Shape.Bool, "Reverse the list first."),
            ),
        ),
    ) { spec ->
        // Only the elements of the slice are computed, so a slice of a long list costs what it returns.
        val of = elements(spec, "of")
        if (of.isEmpty()) fail("Array is empty")
        val reversed = bool(spec, "reversed", false)
        val from = int(spec, "from", 0)
        val to = int(spec, "to", of.size)
        if (from > to) fail("Start index $from is greater than end index $to")
        val start = from.coerceIn(0, of.size)
        val end = to.coerceIn(0, of.size)
        val out = ArrayList<Any?>(end - start)
        val waiting = Waiting()
        for (i in start until end) {
            val at = if (reversed) of.lastIndex - i else i
            val value = attempt(of[at])
            if (value === Failed) {
                evaluation.within(at)
                evaluation.within("of")
                if (waiting.note(evaluation)) continue
                return@keyword Failed
            }
            out += value
        }
        waiting.failure(evaluation) ?: out
    }

    /** `array_subscript`: the element of `of` at `index`, counting from the end when `reversed`. */
    public val arraySubscript: Keyword = keyword(
        Signature(
            "The element of `of` at `index`.",
            Shape.Fields(
                required("index", Shape.index, "The index."),
                required("of", Shape.ListOf(Shape.Anything), "The list."),
                optional("reversed", Shape.Bool, "Count from the end."),
            ),
        ),
    ) { spec ->
        val index = int(spec, "index")
        // Only the element asked for is computed, so reading one element of a long list costs one element.
        val array = elements(spec, "of")
        val at = if (bool(spec, "reversed", false)) array.lastIndex - index else index
        if (index < 0 || at !in array.indices) return@keyword failed { "No element at $index of ${array.describe()}" }
        within("of") { within(at) { value(array[at]) } }
    }

    /** `array_sort`: `array` sorted by each predicate in turn (a `key_path` and an `order`), stable for ties. */
    public val arraySort: Keyword = keyword(
        Signature(
            "The elements of `array` sorted by each predicate in turn, keeping the order of ties.",
            Shape.Fields(
                required("array", Shape.ListOf(Shape.Anything), "The elements to sort."),
                optional(
                    "predicates",
                    Shape.ListOf(
                        Shape.Fields(
                            optional("key_path", Shape.keyPath(computed = false), "Where to find the sort key in each element; the element itself if absent.", computed = false),
                            optional("value", Shape.Anything, "The sort key, computed for each element with it as `item`, instead of a key path."),
                            required("order", order, "The direction.", computed = false),
                        ),
                        computed = false,
                    ),
                    "What to sort by, most significant first.",
                    computed = false,
                ),
            ),
        ),
    ) { spec ->
        val array = list(spec, "array")
        if (!spec.has("predicates")) return@keyword array
        val predicates = field(spec, "predicates") { predicates ->
            val list = predicates as? List<*> ?: fail { "Expected a list but got ${predicates.describe()}" }
            list.mapIndexed { i, predicate ->
                within(i) {
                    if (predicate.has("key_path") && predicate.has("value")) fail("Expected a key_path or a value, not both")
                    val path = if (predicate.has("key_path")) field(predicate, "key_path") { it as? List<*> ?: fail { "Expected a key path but got ${it.describe()}" } } else null
                    SortBy(path, predicate.has("value"), predicate, field(predicate, "order") { order(it) })
                }
            }
        }
        // Each element's keys are read once, not on every comparison. A computed key that fails sorts last, as a
        // missing one does; one that is loading is noted, and the rest are still computed, to find what they wait for.
        val waiting = Waiting()
        val keys = array.mapIndexed { i, element ->
            predicates.mapIndexed { p, by ->
                if (!by.computed) element.keyAt(by.path) else {
                    val key = with(element = element).attempt(by.spec, "value")
                    if (key !== Failed) key else {
                        evaluation.within(p)
                        evaluation.within("predicates")
                        evaluation.within(i)
                        waiting.note(evaluation)
                        Missing
                    }
                }
            }
        }
        waiting.failure(evaluation)?.let { return@keyword it }
        array.indices.sortedWith { i, j ->
            for (p in predicates.indices) {
                val order = inOrder(keys[i][p], keys[j][p], predicates[p].descending)
                if (order != 0) return@sortedWith order
            }
            0
        }.map { array[it] }
    }

    /** `array_zip`: the arrays in `together` interleaved, grouped one element of each per group unless `flattened`. */
    public val arrayZip: Keyword = keyword(
        Signature(
            "The lists in `together` interleaved, one element of each per group, up to the shortest list.",
            Shape.Fields(
                required("together", Shape.ListOf(Shape.ListOf(Shape.Anything)), "The lists to interleave."),
                optional("flattened", Shape.Bool, "Return one flat list instead of groups."),
            ),
        ),
    ) { spec ->
        val arrays = list(spec, "together") { list(it) }
        val flattened = bool(spec, "flattened", false)
        if (arrays.isEmpty()) return@keyword emptyList<Any?>()
        val rounds = arrays.minOf { it.size }
        val zipped = (0 until rounds).flatMap { i -> arrays.map { it[i] } }
        if (flattened) zipped else zipped.grouped(listOf(arrays.size), Overflow.Patterned)
    }

    /**
     * `array_group`: either `into` groups of the given `counts` (applied once, repeated as a pattern, or with the
     * rest in one last group, per `overflow`), or `by` a computed value, with groups ordered by that value.
     */
    public val arrayGroup: Keyword = keyword(
        Signature(
            "The elements of `array` in groups, either `into` groups of given sizes or `by` a computed value.",
            Shape.OneOf(
                Shape.Fields(
                    required("array", Shape.ListOf(Shape.Anything), "The elements to group."),
                    required(
                        "into",
                        Shape.Fields(
                            required("counts", Shape.ListOf(Shape.Integer(minimum = 1), minItems = 1), "The sizes of the groups."),
                            optional("overflow", Shape.Choice(listOf("trimmed", "patterned", "grouped")), "What to do with elements left after the counts: drop them, repeat the counts, or put them in one more group."),
                            optional("remainder", Shape.Choice(listOf("trimmed")), "What to do with a last group too small for its count: drop it."),
                        ),
                        "Groups of given sizes.",
                        computed = false,
                    ),
                ),
                Shape.Fields(
                    required("array", Shape.ListOf(Shape.Anything), "The elements to group."),
                    required(
                        "by",
                        Shape.Fields(
                            required("value", Shape.Anything, "Computed for each element; elements with equal values share a group."),
                            optional("order", order, "The order of the groups by value; ascending if absent."),
                        ),
                        "Groups of elements with equal values.",
                        computed = false,
                    ),
                ),
            ),
        ),
    ) { spec ->
        if (spec.has("into") == spec.has("by")) fail("Expected exactly one of into or by")
        val array = list(spec, "array")
        if (spec.has("into")) field(spec, "into") { into ->
            val counts = list(into, "counts") { int(it) }
            val overflow = if (into.has("overflow")) field(into, "overflow") { overflow(string(it)) } else Overflow.Trimmed
            if (into.has("remainder") && string(into, "remainder") != "trimmed") fail("Unsupported remainder")
            if (counts.isEmpty() || counts.any { it <= 0 }) fail { "Group counts must be positive: $counts" }
            array.grouped(counts, overflow)
        } else field(spec, "by") { by ->
            // Grouped by a hash of each value, so that many groups stay cheap.
            val groups = LinkedHashMap<Any?, Pair<Any?, MutableList<Any?>>>()
            val waiting = Waiting()
            for (i in array.indices) {
                val index = with(element = array[i]).attempt(by, "value")
                if (index === Failed) {
                    evaluation.within(i)
                    if (waiting.note(evaluation)) continue
                    throw evaluation.unwind
                }
                groups.getOrPut(index.jsonKey()) { index to mutableListOf() }.second += array[i]
            }
            if (waiting.failure(evaluation) != null) throw evaluation.unwind
            val descending = if (by.has("order")) field(by, "order") { order(string(it)) } else false
            groups.values.sortedWith { a, b -> inOrder(a.first, b.first, descending) }.map { it.second }
        }
    }

    /** `number`: the `abs`, `ceil` or `floor` of a number. Integers stay integers. */
    public val number: Keyword = keyword(
        Signature(
            "The `abs`, `ceil` or `floor` of a number. Integers stay integers.",
            Shape.Fields(
                required(
                    "from",
                    Shape.OneOf(listOf("abs", "ceil", "floor").map { op -> Shape.Fields(required(op, Shape.Number, "The number.")) }),
                    "The operation and its number.",
                    computed = false,
                ),
            ),
        ),
    ) { spec ->
        field(spec, "from") { from ->
            fun num(key: String): Number = field(from, key) { value(it).let { n -> n as? Number ?: fail { "Expected a number but got ${n.describe()}" } } }
            when {
                from.has("abs") -> when (val n = num("abs")) {
                    is Int -> if (n == Int.MIN_VALUE) -(n.toLong()) else kotlin.math.abs(n)
                    is Long -> if (n == Long.MIN_VALUE) -(n.toDouble()) else kotlin.math.abs(n)
                    else -> kotlin.math.abs(n.toDouble())
                }
                from.has("ceil") -> num("ceil").let { if (it.isIntegral()) it else kotlin.math.ceil(it.toDouble()) }
                from.has("floor") -> num("floor").let { if (it.isIntegral()) it else kotlin.math.floor(it.toDouble()) }
                else -> fail("Expected one of abs, ceil or floor")
            }
        }
    }

    private val duration = Shape.Fields(
        DurationUnit.entries.map { unit -> optional(unit.label, Shape.Number, "How many ${unit.label}; may be negative or a fraction.") },
    )

    private val shift = listOf(
        optional("plus", duration, "A length of time to add. A day is 24 hours, whatever the time zone does."),
        optional("minus", duration, "A length of time to take away."),
    )

    private val dates = listOf("since", "from", "date", "now")

    /**
     * `date`: a date `since` the Unix `epoch` (seconds), `from` an `iso` 8601 string, a `date` as it is, or `now`,
     * with an optional length of time added (`plus`) or taken away (`minus`).
     */
    public val date: Keyword = keyword(
        Signature(
            "A date, from seconds `since` the Unix epoch, `from` an ISO 8601 string, a `date` as it is, or `now`, the time when the expression is computed; with days, hours, minutes or seconds added (`plus`) or taken away (`minus`).",
            Shape.OneOf(
                Shape.Fields(listOf(required("since", Shape.Fields(required("epoch", Shape.Number, "Seconds since 1970-01-01.")), "Seconds since the Unix epoch.")) + shift),
                Shape.Fields(listOf(required("from", Shape.Fields(required("iso", Shape.Text, "An ISO 8601 date, such as 2024-01-01T00:00:00Z.")), "An ISO 8601 string.")) + shift),
                Shape.Fields(listOf(required("date", Shape.Date, "A date, such as one computed elsewhere.")) + shift),
                Shape.Fields(listOf(required("now", Shape.Fields(), "The current time, read when the expression is computed; it doesn't compute again by itself as time passes. Its spec is an empty map.")) + shift),
            ),
        ),
    ) { spec ->
        val present = dates.filter { spec.has(it) }
        if (present.size != 1) fail("Expected one of since.epoch (seconds since 1970), from.iso (an ISO 8601 string), date or now")
        val date = when (present.single()) {
            "since" -> field(spec, "since") { since ->
                val epoch = double(map(since), "epoch")
                if (!epoch.isFinite()) fail { "Expected a finite number of seconds but got $epoch" }
                epochPlusSeconds(epoch)
            }
            "from" -> field(spec, "from") { from ->
                val iso = string(map(from), "iso")
                runCatching { Instant.parse(iso) }.getOrElse { fail { "Not an ISO 8601 date: ${iso.describe()}" } }
            }
            "date" -> instant(spec, "date")
            else -> field(spec, "now") { now ->
                if (map(now).isNotEmpty()) fail { "Expected an empty map but got ${now.describe()}" }
                Clock.System.now()
            }
        }
        val plus = if (spec.has("plus")) field(spec, "plus") { length(it) } else Duration.ZERO
        val minus = if (spec.has("minus")) field(spec, "minus") { length(it) } else Duration.ZERO
        if (plus == Duration.ZERO && minus == Duration.ZERO) date else date + plus - minus
    }

    /** `seconds`: the number of seconds `from` one date `to` another. */
    public val seconds: Keyword = keyword(
        Signature(
            "The number of seconds `from` one date `to` another.",
            Shape.Fields(
                required("from", Shape.Date, "The earlier date."),
                required("to", Shape.Date, "The later date."),
            ),
        ),
    ) { spec ->
        val from = instant(spec, "from")
        val to = instant(spec, "to")
        to.secondsSinceEpoch() - from.secondsSinceEpoch()
    }

    /**
     * `text`: a price, date, interval, duration or number as display text, written for a `locale` (the device's if
     * absent) by the platform's formatters, or strings joined.
     */
    public val text: Keyword = keyword(Text.signature) { spec -> with(Text) { compute(spec) } }

    /**
     * `math`: arithmetic (`add`, `subtract`, `multiply`, `divide`, `modulo`, `power`, `negate`), `round`, `clamp`,
     * `interpolate`, totals of a list (`sum`, `average`, `min`, `max`) and a `random` integer. Integers in give an
     * integer out when the answer is whole.
     */
    public val math: Keyword = keyword(Maths.signature) { spec -> with(Maths) { compute(spec) } }

    /**
     * `string`: strings joined (`concat`), filled in (`template`), changed (case, `trim`, `slice`, `replace`, padding,
     * URL encoding), split, read as a number or written from one, or a random `uuid`.
     */
    public val string: Keyword = keyword(Strings.signature) { spec -> with(Strings) { compute(spec) } }

    public val standard: Map<String, Keyword> = mapOf(
        "any" to any,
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
        "list" to list,
        "literal" to literal,
        "map" to map,
        "math" to math,
        "number" to number,
        "object" to `object`,
        "seconds" to seconds,
        "string" to string,
        "text" to text,
        "this" to `this`,
        "yes" to yes,
    )
}

/** The length of time in a `date`'s `plus` or `minus`: days, hours, minutes and seconds, added up. */
private fun Context.length(spec: Any?): Duration {
    val fields = map(spec)
    fields.keys.firstOrNull { key -> DurationUnit.entries.none { it.label == key } }?.let { fail { "Unknown unit $it; expected days, hours, minutes or seconds" } }
    var total = Duration.ZERO
    for (unit in DurationUnit.entries) {
        if (!fields.has(unit.label)) continue
        val n = number(fields, unit.label)
        val of = when (unit) {
            DurationUnit.Days -> kotlin.time.DurationUnit.DAYS
            DurationUnit.Hours -> kotlin.time.DurationUnit.HOURS
            DurationUnit.Minutes -> kotlin.time.DurationUnit.MINUTES
            DurationUnit.Seconds -> kotlin.time.DurationUnit.SECONDS
        }
        total += if (n.isIntegral()) n.toLong().toDuration(of) else n.toDouble().toDuration(of)
    }
    if (total.isInfinite()) fail("Expected a length of time that fits in a date")
    return total
}

private fun Context.order(name: Any?): Boolean = when (name) {
    "ascending" -> false
    "descending" -> true
    else -> fail { "Expected ascending or descending but got ${name.describe()}" }
}

private fun Context.overflow(name: String): Overflow = when (name) {
    "trimmed" -> Overflow.Trimmed
    "grouped" -> Overflow.Grouped
    "patterned" -> Overflow.Patterned
    else -> fail { "Unknown overflow $name" }
}

/**
 * Applies `map`'s copies (each a `value` and a key path `to`) to [into], with the source as the current element.
 *
 * The result is built in place: containers are copied the first time a copy writes into them and mutated after
 * that, so several copies into one object don't each copy it again. Input data is never mutated.
 */
private fun Context.copying(copies: Any?, into: Any?): Any? {
    val owned = Owned(this)
    var dst = into
    val waiting = Waiting()
    for ((i, copy) in list(copies) { map(it) }.withIndex()) {
        try {
            within(i) {
                val value = value(copy, "value")
                val path = list(copy, "to")
                // An empty path replaces the whole value.
                dst = if (path.isEmpty()) value else owned.setting(dst, path, 0, value)
            }
        } catch (e: Unwind) {
            if (!waiting.note(evaluation)) throw e
        }
    }
    if (waiting.failure(evaluation) != null) throw evaluation.unwind
    return dst
}

/** A copy whose key path, when written out in full, is read once for every element; otherwise [path] is null. */
private class Copy(val spec: Map<String, Any?>, val path: List<Any?>?) {
    /** Whether it has a `value`, and what it is, read once rather than once per element. */
    val hasValue = "value" in spec
    val value = spec["value"]

    /** Whether the value is written out as it is, rather than computed. */
    val literal = hasValue && !value.isExpression()

    /**
     * The key path, when the value is `item` with keys written out and nothing else: the commonest value, read
     * straight from the element. Anything it can't find goes the long way, for the failure to say why.
     */
    val itemPath: List<*>? = (value as? Map<*, *>)?.takeIf { it.size == 1 }?.get(Compute.RETURNS)?.let { it as? Map<*, *> }
        ?.takeIf { it.size == 1 }?.get("item")?.let { it as? List<*> }?.takeIf { path -> path.none { it.isExpression() } }

    /** The key, when the path is one key of a map: the commonest copy, which writes straight into the result. */
    val key = path?.singleOrNull() as? String
}

/** The copies of `array_map`, read ahead of the elements, or null when the list itself is an expression. */
private fun Context.plan(copies: Any?): List<Copy>? {
    if (copies.isExpression() || copies !is List<*>) return null
    return copies.map { copy ->
        val map = copy.asMap()?.takeUnless { copy.isExpression() } ?: return null
        val to = map["to"]
        val path = if (to is List<*> && to.none { it.isExpression() }) list(map, "to") else null
        Copy(map, path)
    }
}

private fun Any?.isExpression(): Boolean = this is Map<*, *> && Compute.RETURNS in this

/** [copying] with copies read ahead by [plan]. */
private fun Context.copying(plan: List<Copy>, into: Any?, owned: Owned = Owned(this)): Any? {
    owned.reset(this)
    var dst = into
    val waiting = Waiting()
    for (i in plan.indices) {
        val copy = plan[i]
        try {
            within(i) {
                val value = when {
                    copy.literal -> copy.value
                    copy.itemPath != null && hasElement && engine.keywords["item"] === Keywords.item && evaluation.depth < MAX_DEPTH ->
                        element.lookup(copy.itemPath).takeUnless { it === Missing } ?: within("value") { attempt(copy.value).orThrow() }
                    copy.hasValue -> within("value") { attempt(copy.value).orThrow() }
                    else -> value(copy.spec, "value")
                }
                val key = copy.key
                val written = if (key != null) owned.mapped(dst) else null
                if (written != null) {
                    // A map this made, and one key: what setting would do, without walking a path.
                    written[key!!] = value
                    return@within
                }
                val path = copy.path ?: list(copy.spec, "to")
                dst = if (path.isEmpty()) value else owned.setting(dst, path, 0, value)
            }
        } catch (e: Unwind) {
            // Carries on past a copy that is loading, to find what the others wait for.
            if (!waiting.note(evaluation)) throw e
        }
    }
    if (waiting.failure(evaluation) != null) throw evaluation.unwind
    return dst
}

/** How far past the end of a list a key path may index; padding further would only waste memory. */
internal const val MAX_PADDING: Int = 10_000

/** The containers one `copying` created, which it may therefore mutate. Few enough to search by identity. */
private class Owned(private var context: Context) {
    private val containers = ArrayList<Any>(4)

    /** Ready for another `copying`, which owns none of what this one made. */
    fun reset(context: Context) {
        this.context = context
        containers.clear()
    }

    private fun mine(c: Any?): Boolean {
        if (c == null) return false
        for (i in containers.indices) if (containers[i] === c) return true
        return false
    }

    /** [target] as a map to write into, when it is one this made; otherwise null. */
    @Suppress("UNCHECKED_CAST")
    fun mapped(target: Any?): MutableMap<String, Any?>? = if (target is MutableMap<*, *> && mine(target)) target as MutableMap<String, Any?> else null

    private fun map(from: Map<*, *>?): MutableMap<String, Any?> {
        @Suppress("UNCHECKED_CAST")
        if (mine(from)) return from as MutableMap<String, Any?>
        // Room for a few more keys than it starts with, so that the copies that follow don't make it grow.
        val map = LinkedHashMap<String, Any?>(((from?.size ?: 0) + 4) * 4 / 3 + 1)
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
            is Map<*, *> -> value as? Map<*, *> ?: context.fail("Cannot set ${target.describe()} to ${value.describe()}")
            is List<*> -> value as? List<*> ?: context.fail("Cannot set ${target.describe()} to ${value.describe()}")
            else -> value
        }
        val key = path[i]
        return when (target) {
            is Map<*, *> -> {
                val name = when (key) {
                    is String -> key
                    is Number -> (key.toIntOrNull() ?: context.fail("Bad index $key")).toString()
                    else -> context.fail("Bad key $key")
                }
                val map = map(target)
                map[name] = descending(map[name], path, i + 1, value)
                map
            }
            is List<*> -> {
                if (key !is Number) {
                    // A string key on a list replaces the whole list, but only at the end of the path.
                    if (i < path.size - 1) context.fail { "Cannot read $key of ${target.describe()}" }
                    return value as? List<*> ?: context.fail { "Cannot set ${target.describe()} to ${value.describe()}" }
                }
                val index = key.toIntOrNull()?.takeIf { it >= 0 } ?: context.fail { "Bad index $key" }
                if (index > target.size + MAX_PADDING) context.fail { "Index $index is more than $MAX_PADDING past the end of ${target.describe()}" }
                val list = list(target)
                while (list.size <= index) list += null
                list[index] = descending(list[index], path, i + 1, value)
                list
            }
            else -> if (target.jsonCount() == 0) descending(target, path, i, value)
                else context.fail { "Cannot set ${path.drop(i)} inside ${target.describe()}" }
        }
    }

    private fun descending(child: Any?, path: List<*>, i: Int, value: Any?): Any? = when {
        i == path.size -> value
        child.jsonCount() == 0 -> setting(if (path[i] is Number) list(emptyList<Any?>()) else map(null), path, i, value)
        else -> setting(child, path, i, value)
    }
}

/** One predicate of `array_sort`: a key path, or a value computed for each element, and the direction. */
private class SortBy(val path: List<*>?, val computed: Boolean, val spec: Any?, val descending: Boolean)

/** A sort key: the value at [path], or [Missing] when there is none. */
private fun Any?.keyAt(path: List<*>?): Any? = if (path == null) this else lookup(path)

/** Orders two sort keys by [totalOrder]; missing keys go last in either direction. */
private fun inOrder(a: Any?, b: Any?, descending: Boolean): Int {
    if (a === Missing || b === Missing) return totalOrder(a, b)
    val order = totalOrder(a, b)
    return if (descending) -order else order
}

internal enum class Overflow { Trimmed, Grouped, Patterned }

/** Splits into groups of [counts]; a last group that would be short is dropped. */
internal fun <T> List<T>.grouped(counts: List<Int>, overflow: Overflow): List<List<T>> {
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

/** The value at a key path of string keys (into maps) and integer indices (into lists), or [Missing]. */
internal fun Any?.lookup(path: List<*>): Any? {
    var value = this
    for (key in path) {
        value = when (key) {
            is String -> {
                val map = value as? Map<*, *> ?: return Missing
                if (key !in map) return Missing
                map[key]
            }
            is Number -> {
                val list = value as? List<*> ?: return Missing
                val index = key.toIntOrNull() ?: return Missing
                if (index !in list.indices) return Missing
                list[index]
            }
            else -> return Missing
        }
    }
    return value
}

/** Why [lookup] found nothing at [path], worked out only when a failure's reason is read. */
internal fun Any?.whyMissing(path: List<*>): String {
    var value = this
    for (key in path) {
        val next = value.lookup(listOf(key))
        if (next === Missing) return when (key) {
            is String -> "No value at $key in ${value.describe()}"
            is Number -> key.toIntOrNull()?.let { "No value at $it in ${value.describe()}" } ?: "Bad index $key"
            else -> "Bad key $key"
        }
        value = next
    }
    return "No value at $path"
}

/** The size of a collection or string, 0 for null and 1 for any other leaf. */
internal fun Any?.jsonCount(): Int = when (this) {
    null -> 0
    is List<*> -> size
    is Map<*, *> -> size
    is String -> length
    else -> 1
}
