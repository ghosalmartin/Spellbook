# Spellbook

Logic carried in data. Spellbook evaluates `{returns}` expressions in untyped trees (maps, lists, strings, numbers, booleans, dates), so a server can ship rules, choices and reshaping without an app release.

It is Kotlin Multiplatform, for JVM, iOS and macOS, built with Kotlin 2.5, and depends on nothing but the standard library.

## Install

From a tagged commit via [JitPack](https://jitpack.io):

```kotlin
repositories { maven("https://jitpack.io") }
dependencies {
    implementation("com.github.ghosalmartin.Spellbook:spellbook:<tag>")
}
```

JitPack builds on Linux, so it serves the JVM artifact only. For iOS or macOS, build locally with `./gradlew publishToMavenLocal` on a Mac and depend on `io.github.ghosalmartin:spellbook:0.1.0-SNAPSHOT`.

## Expressions

An expression is a map with one `{returns}` entry naming one keyword. Any field inside it may be another expression. If it fails, its `default` is used:

```kotlin
val compute = Compute()

compute.compute(mapOf("{returns}" to mapOf("yes" to mapOf("if" to listOf(true), "unless" to listOf(false)))))  // true

compute.compute(mapOf(
    "{returns}" to mapOf("array_subscript" to mapOf("index" to 5, "of" to listOf(1, 2, 3))),
    "default" to 0,
))  // 0
```

Anything that isn't an expression is a literal and comes back as it is, without looking inside: an expression nested in a literal map or list is data, not evaluated. Where a keyword reads a list field (as `yes.if` or `array_filter.array` do), each element of the list may be an expression.

Dates are `kotlin.time.Instant`s. Where a date is expected, an ISO 8601 string or a number of seconds since the Unix epoch (1970-01-01) also works, and dates compare with both.

## Keywords

Every keyword describes its spec with a `Signature`, from which the reference below and the JSON Schema in [`schema.json`](schema.json) are generated (`Reference.markdown()` and `Schema.json()`). Tests keep both in step with the code.

The schema checks that every expression names a known keyword and has the fields that keyword reads, of the right types, and no others. Give it to a model as the schema to write against, or validate content with it before it ships.

<!-- keywords -->

### `any`

True when any of its conditions is true, reading them in order and stopping at the first that is.

Spec: list of boolean, or an expression.

### `array_filter`

The elements of `array` for which `predicate` is true. Inside the predicate, `item` reads the element.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `array` | list of any | yes | yes | The elements to filter. |
| `predicate` | boolean | yes | yes | Computed for each element. |

### `array_group`

The elements of `array` in groups, either `into` groups of given sizes or `by` a computed value.

One of:

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `array` | list of any | yes | yes | The elements to group. |
| `into` | {counts, overflow?, remainder?} | yes | no | Groups of given sizes. |
| `into.counts` | list of integer ≥ 1, at least 1 | yes | yes | The sizes of the groups. |
| `into.overflow` | `trimmed` or `patterned` or `grouped` | no | yes | What to do with elements left after the counts: drop them, repeat the counts, or put them in one more group. |
| `into.remainder` | `trimmed` | no | yes | What to do with a last group too small for its count: drop it. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `array` | list of any | yes | yes | The elements to group. |
| `by` | {value, order?} | yes | no | Groups of elements with equal values. |
| `by.value` | any | yes | yes | Computed for each element; elements with equal values share a group. |
| `by.order` | `ascending` or `descending` | no | yes | The order of the groups by value; ascending if absent. |

### `array_map`

Each element of `over` with `copy` applied as `map` does, into the element or a new map.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `over` | list of any | yes | yes | The elements to map. |
| `copy` | list of {value, to} | no | yes | The values to copy, read from each element, and where to. |
| `copy[].value` | any | yes | yes | The value to copy. |
| `copy[].to` | key path | yes | yes | Where to put it; an empty path replaces the whole value. |
| `into_self` | boolean | no | yes | Copy into each element rather than into a new map. |
| `flattened` | boolean | no | yes | Flatten list results into one list. |
| `index_to` | string | no | yes | A key to put each element's index at, from 0, in each result that is a map, as when an element must say where it is. |

### `array_slice`

The elements of `of` from `from` up to but not including `to`, clamped to the list; fails on an empty list.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `of` | list of any, at least 1 | yes | yes | The list to slice. |
| `from` | integer | no | yes | The first index; 0 if absent. |
| `to` | integer | no | yes | The index to stop before; the end if absent. |
| `reversed` | boolean | no | yes | Reverse the list first. |

### `array_sort`

The elements of `array` sorted by each predicate in turn, keeping the order of ties.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `array` | list of any | yes | yes | The elements to sort. |
| `predicates` | list of {key_path?, value?, order} | no | no | What to sort by, most significant first. |
| `predicates[].key_path` | key path | no | no | Where to find the sort key in each element; the element itself if absent. |
| `predicates[].value` | any | no | yes | The sort key, computed for each element with it as `item`, instead of a key path. |
| `predicates[].order` | `ascending` or `descending` | yes | no | The direction. |

### `array_subscript`

The element of `of` at `index`.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `index` | integer ≥ 0 | yes | yes | The index. |
| `of` | list of any | yes | yes | The list. |
| `reversed` | boolean | no | yes | Count from the end. |

### `array_zip`

The lists in `together` interleaved, one element of each per group, up to the shortest list.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `together` | list of list of any | yes | yes | The lists to interleave. |
| `flattened` | boolean | no | yes | Return one flat list instead of groups. |

### `comparison`

Compares two operands: `equal`, `matching` (the second, a regular expression of at most 1,000 characters, matches part of the first, of at most 10,000), `containing`, `starting` or `ending` (the first contains, starts with or ends with the second, ignoring case), `greater` or `less`.

One of:

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `equal` | {first_operand, second_operand, not?} | yes | no | The operands to compare. |
| `equal.first_operand` | any | yes | yes | The first operand. |
| `equal.second_operand` | any | yes | yes | The second operand. |
| `equal.not` | boolean | no | yes | Negate the answer. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `matching` | {first_operand, second_operand, not?} | yes | no | The operands to compare. |
| `matching.first_operand` | any | yes | yes | The first operand. |
| `matching.second_operand` | any | yes | yes | The second operand. |
| `matching.not` | boolean | no | yes | Negate the answer. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `containing` | {first_operand, second_operand, not?} | yes | no | The operands to compare. |
| `containing.first_operand` | any | yes | yes | The first operand. |
| `containing.second_operand` | any | yes | yes | The second operand. |
| `containing.not` | boolean | no | yes | Negate the answer. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `starting` | {first_operand, second_operand, not?} | yes | no | The operands to compare. |
| `starting.first_operand` | any | yes | yes | The first operand. |
| `starting.second_operand` | any | yes | yes | The second operand. |
| `starting.not` | boolean | no | yes | Negate the answer. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `ending` | {first_operand, second_operand, not?} | yes | no | The operands to compare. |
| `ending.first_operand` | any | yes | yes | The first operand. |
| `ending.second_operand` | any | yes | yes | The second operand. |
| `ending.not` | boolean | no | yes | Negate the answer. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `greater` | {first_operand, second_operand, not?} | yes | no | The operands to compare. |
| `greater.first_operand` | any | yes | yes | The first operand. |
| `greater.second_operand` | any | yes | yes | The second operand. |
| `greater.not` | boolean | no | yes | Negate the answer. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `less` | {first_operand, second_operand, not?} | yes | no | The operands to compare. |
| `less.first_operand` | any | yes | yes | The first operand. |
| `less.second_operand` | any | yes | yes | The second operand. |
| `less.not` | boolean | no | yes | Negate the answer. |

### `count`

The number of elements in a list, entries in a map or characters in a string; 0 if it is missing or fails.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `of` | any | no | yes | What to count. |

### `date`

A date, from seconds `since` the Unix epoch, `from` an ISO 8601 string, a `date` as it is, or `now`, the time when the expression is computed; with days, hours, minutes or seconds added (`plus`) or taken away (`minus`).

One of:

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `since` | {epoch} | yes | yes | Seconds since the Unix epoch. |
| `since.epoch` | number | yes | yes | Seconds since 1970-01-01. |
| `plus` | {days?, hours?, minutes?, seconds?} | no | yes | A length of time to add. A day is 24 hours, whatever the time zone does. |
| `plus.days` | number | no | yes | How many days; may be negative or a fraction. |
| `plus.hours` | number | no | yes | How many hours; may be negative or a fraction. |
| `plus.minutes` | number | no | yes | How many minutes; may be negative or a fraction. |
| `plus.seconds` | number | no | yes | How many seconds; may be negative or a fraction. |
| `minus` | {days?, hours?, minutes?, seconds?} | no | yes | A length of time to take away. |
| `minus.days` | number | no | yes | How many days; may be negative or a fraction. |
| `minus.hours` | number | no | yes | How many hours; may be negative or a fraction. |
| `minus.minutes` | number | no | yes | How many minutes; may be negative or a fraction. |
| `minus.seconds` | number | no | yes | How many seconds; may be negative or a fraction. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `from` | {iso} | yes | yes | An ISO 8601 string. |
| `from.iso` | string | yes | yes | An ISO 8601 date, such as 2024-01-01T00:00:00Z. |
| `plus` | {days?, hours?, minutes?, seconds?} | no | yes | A length of time to add. A day is 24 hours, whatever the time zone does. |
| `plus.days` | number | no | yes | How many days; may be negative or a fraction. |
| `plus.hours` | number | no | yes | How many hours; may be negative or a fraction. |
| `plus.minutes` | number | no | yes | How many minutes; may be negative or a fraction. |
| `plus.seconds` | number | no | yes | How many seconds; may be negative or a fraction. |
| `minus` | {days?, hours?, minutes?, seconds?} | no | yes | A length of time to take away. |
| `minus.days` | number | no | yes | How many days; may be negative or a fraction. |
| `minus.hours` | number | no | yes | How many hours; may be negative or a fraction. |
| `minus.minutes` | number | no | yes | How many minutes; may be negative or a fraction. |
| `minus.seconds` | number | no | yes | How many seconds; may be negative or a fraction. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `date` | date | yes | yes | A date, such as one computed elsewhere. |
| `plus` | {days?, hours?, minutes?, seconds?} | no | yes | A length of time to add. A day is 24 hours, whatever the time zone does. |
| `plus.days` | number | no | yes | How many days; may be negative or a fraction. |
| `plus.hours` | number | no | yes | How many hours; may be negative or a fraction. |
| `plus.minutes` | number | no | yes | How many minutes; may be negative or a fraction. |
| `plus.seconds` | number | no | yes | How many seconds; may be negative or a fraction. |
| `minus` | {days?, hours?, minutes?, seconds?} | no | yes | A length of time to take away. |
| `minus.days` | number | no | yes | How many days; may be negative or a fraction. |
| `minus.hours` | number | no | yes | How many hours; may be negative or a fraction. |
| `minus.minutes` | number | no | yes | How many minutes; may be negative or a fraction. |
| `minus.seconds` | number | no | yes | How many seconds; may be negative or a fraction. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `now` | {} | yes | yes | The current time, read when the expression is computed; it doesn't compute again by itself as time passes. Its spec is an empty map. |
| `plus` | {days?, hours?, minutes?, seconds?} | no | yes | A length of time to add. A day is 24 hours, whatever the time zone does. |
| `plus.days` | number | no | yes | How many days; may be negative or a fraction. |
| `plus.hours` | number | no | yes | How many hours; may be negative or a fraction. |
| `plus.minutes` | number | no | yes | How many minutes; may be negative or a fraction. |
| `plus.seconds` | number | no | yes | How many seconds; may be negative or a fraction. |
| `minus` | {days?, hours?, minutes?, seconds?} | no | yes | A length of time to take away. |
| `minus.days` | number | no | yes | How many days; may be negative or a fraction. |
| `minus.hours` | number | no | yes | How many hours; may be negative or a fraction. |
| `minus.minutes` | number | no | yes | How many minutes; may be negative or a fraction. |
| `minus.seconds` | number | no | yes | How many seconds; may be negative or a fraction. |

### `either`

The value of the first `this` that succeeds, like a chain of if and else if.

Spec: list of {condition?, value}, at least 1, or an expression.

### `error`

Always fails with its `message`, to reach a `default` or the next branch of an `either`.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `message` | string | yes | yes | Why it failed. |

### `exists`

Whether its `value` computes without failing.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `value` | any | no | yes | The value to try. |

### `item`

The value at a key path in the current element, inside `array_filter`, `array_map`, `array_group` or `map`. A key may be an expression.

Spec: key path.

### `list`

A list with each of its elements computed, so that a list can hold expressions.

Spec: list of any.

### `literal`

Its spec as it is, not computed, so that an expression inside it is kept as data, to compute later.

Spec: any.

### `map`

`src` (or `dst`) with computed values copied in at key paths. Inside, `item` reads from `src`.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `src` | any | yes | yes | The source, which `item` reads from. |
| `dst` | any | no | yes | Where to copy into; `src` if absent. |
| `copy` | list of {value, to} | no | yes | The values to copy and where to. |
| `copy[].value` | any | yes | yes | The value to copy. |
| `copy[].to` | key path | yes | yes | Where to put it; an empty path replaces the whole value. |

### `math`

Arithmetic: `add`, `subtract`, `multiply`, `divide`, `modulo`, `power`, `negate`, `round`, `clamp` or `interpolate`; totals of a list with `sum`, `average`, `min` or `max`; or a `random` integer. Integers in give an integer out when the answer is whole.

One of:

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `add` | list of number | yes | yes | Numbers to add up; 0 if there are none. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `subtract` | list of number, at least 2 | yes | yes | Two numbers: the number, then the number to take from it. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `multiply` | list of number | yes | yes | Numbers to multiply together; 1 if there are none. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `divide` | list of number, at least 2 | yes | yes | Two numbers: the dividend, then the divisor, which may not be 0. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `modulo` | list of number, at least 2 | yes | yes | Two numbers: the dividend, then the divisor, which may not be 0; the answer has the divisor's sign, so -1 modulo 3 is 2. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `power` | list of number, at least 2 | yes | yes | Two numbers: the base, then the exponent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `negate` | number | yes | yes | The number to negate. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `round` | {value, places?, rounding?} | yes | yes | A number rounded to decimal places, as written in decimal, so 1.005 rounds to 1.01. |
| `round.value` | number | yes | yes | The number to round. |
| `round.places` | integer from -20 to 20 | no | yes | Digits to keep after the decimal point, or before it when negative, so -2 rounds to hundreds; 0 if absent, which gives an integer. |
| `round.rounding` | `ceiling` or `floor` or `down` or `up` or `half_even` or `half_down` or `half_up` | no | yes | How to round: ceiling, floor, down (towards zero), up (away from zero), half_even, half_down or half_up (halves away from zero); half_up if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `clamp` | {value, min, max} | yes | yes | A number kept between a least and a most value. |
| `clamp.value` | number | yes | yes | The number. |
| `clamp.min` | number | yes | yes | The least it may be. |
| `clamp.max` | number | yes | yes | The most it may be; not less than min. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `interpolate` | {from, to, amount} | yes | yes | The number an amount of the way between two others. |
| `interpolate.from` | number | yes | yes | The value at amount 0. |
| `interpolate.to` | number | yes | yes | The value at amount 1. |
| `interpolate.amount` | number | yes | yes | How far from `from` to `to`, usually from 0 to 1; outside that it extrapolates. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `sum` | list of number or {array, key_path} | yes | yes | Numbers, or elements to read a number from at a key path, to add up; 0 if there are none. |
| `sum.array` | list of any | yes | yes | The elements. |
| `sum.key_path` | key path | no | yes | Where to find the number in each element; the element itself if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `average` | list of number or {array, key_path} | yes | yes | Numbers, or elements to read a number from at a key path, to take the mean of; fails if there are none. |
| `average.array` | list of any | yes | yes | The elements. |
| `average.key_path` | key path | no | yes | Where to find the number in each element; the element itself if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `min` | list of number or {array, key_path} | yes | yes | Numbers, or elements to read a number from at a key path, to find the least of; fails if there are none. |
| `min.array` | list of any | yes | yes | The elements. |
| `min.key_path` | key path | no | yes | Where to find the number in each element; the element itself if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `max` | list of number or {array, key_path} | yes | yes | Numbers, or elements to read a number from at a key path, to find the greatest of; fails if there are none. |
| `max.array` | list of any | yes | yes | The elements. |
| `max.key_path` | key path | no | yes | Where to find the number in each element; the element itself if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `random` | {min, max} | yes | yes | A random integer from min to max, both included, drawn afresh each time the expression is computed. |
| `random.min` | integer | yes | yes | The least it may be. |
| `random.max` | integer | yes | yes | The most it may be; not less than min. |

### `number`

The `abs`, `ceil` or `floor` of a number. Integers stay integers.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `from` | {abs} or {ceil} or {floor} | yes | no | The operation and its number. |
| `from.abs` | number | yes | yes | The number. |
| `from.ceil` | number | yes | yes | The number. |
| `from.floor` | number | yes | yes | The number. |

### `object`

A map with each of its values computed, so that a map can hold expressions. Values are computed one level deep: nest `object` for more.

Spec: map of any.

### `seconds`

The number of seconds `from` one date `to` another.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `from` | date | yes | yes | The earlier date. |
| `to` | date | yes | yes | The later date. |

### `string`

Strings: `concat`, `template`, `uppercase`, `lowercase`, `capitalise`, `titlecase`, `trim`, `slice`, `split`, `replace`, `pad_start`, `pad_end`, `url_encode`, `url_decode`, `to_number`, `from_number` or a random `uuid`. Numbers, booleans, dates and null join in as plain text: 3 not 3.0, null as nothing.

One of:

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `concat` | list of any | yes | yes | Values joined end to end, each as plain text; a list or map fails. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `template` | string | yes | yes | Text with placeholders in braces, such as Hello {name}, each replaced by its value as plain text. A placeholder may be a key path with dots, such as {user.name}. Write {{ and }} for braces themselves. |
| `values` | map of any | no | yes | The values of the placeholders, each of which may be an expression. A placeholder without a value fails. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `uppercase` | string | yes | yes | A string in capitals. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `lowercase` | string | yes | yes | A string in small letters. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `capitalise` | string | yes | yes | A string with its first letter a capital, and the rest as it is. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `titlecase` | string | yes | yes | A string with the first letter of each word a capital, and the rest as it is. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `trim` | string | yes | yes | A string without white space at either end. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `slice` | {of, from?, to?} | yes | yes | The part of a string from one position up to but not including another, clamped to the string, as `array_slice` does. |
| `slice.of` | string | yes | yes | The string. |
| `slice.from` | integer | no | yes | The first position; 0 if absent. |
| `slice.to` | integer | no | yes | The position to stop before; the end if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `split` | {of, separator} | yes | yes | The parts of a string between separators, as a list. |
| `split.of` | string | yes | yes | The string. |
| `split.separator` | string | yes | yes | What separates the parts; an empty string splits into characters. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `replace` | {of, pattern, with?, regex?} | yes | yes | A string with every match of a pattern replaced. |
| `replace.of` | string | yes | yes | The string. |
| `replace.pattern` | string | yes | yes | What to replace: text as it is, or a regular expression when `regex` is true, of at most 1,000 characters, in a string of at most 10,000. |
| `replace.with` | string | no | yes | What to put in its place, in which $1 is a regular expression's first group; nothing if absent. |
| `replace.regex` | boolean | no | yes | Whether the pattern is a regular expression; false if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `pad_start` | {of, length, with?} | yes | yes | A string padded at the start to a length. |
| `pad_start.of` | string | yes | yes | The string. |
| `pad_start.length` | integer from 0 to 10000 | yes | yes | The length to pad to; a string already as long is left as it is. |
| `pad_start.with` | string | no | yes | What to pad with, repeated and cut to fit; a space if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `pad_end` | {of, length, with?} | yes | yes | A string padded at the end to a length. |
| `pad_end.of` | string | yes | yes | The string. |
| `pad_end.length` | integer from 0 to 10000 | yes | yes | The length to pad to; a string already as long is left as it is. |
| `pad_end.with` | string | no | yes | What to pad with, repeated and cut to fit; a space if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `url_encode` | string | yes | yes | A string percent-encoded as UTF-8 for a URL, leaving only letters, digits and - . _ ~ as they are. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `url_decode` | string | yes | yes | A percent-encoded string decoded; a malformed one fails. A + stays a +. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `to_number` | any | yes | yes | A number read from a string such as 42, -1.5 or 2e3, as an integer when it is one; a number is left as it is, and anything else fails. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `from_number` | {number, places?, rounding?} | yes | yes | A number as plain text, without grouping or an exponent, the same in every locale; `text` writes numbers for a locale. |
| `from_number.number` | number | yes | yes | The number. |
| `from_number.places` | integer from 0 to 20 | no | yes | Exactly how many digits to write after the decimal point, rounding the rest; as many as it has if absent. |
| `from_number.rounding` | `ceiling` or `floor` or `down` or `up` or `half_even` or `half_down` or `half_up` | no | yes | How to round digits that aren't kept, as `math.round` does; half_up if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `uuid` | {} | yes | yes | A random version 4 UUID, in lower case, made afresh each time the expression is computed. Its spec is an empty map. |

### `text`

Display text: a `price`, `date`, `interval`, `duration` or `number` written for a locale, or strings joined with `join`.

One of:

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `price` | {amount, currency, format?, trim_zero_cents?} | yes | no | A price in a currency. |
| `price.amount` | number | yes | yes | The amount, in the currency's main unit, such as pounds. |
| `price.currency` | string | yes | yes | An ISO 4217 currency code, such as GBP. |
| `price.format` | `standard` or `iso` or `plural` or `accounting` | no | yes | How to show the currency: standard, by its symbol (£100.50); iso, by its code (GBP 100.50); plural, by its name (100.50 British pounds); or accounting, by its symbol with a negative amount in brackets ((£100.50)). Standard if absent. |
| `price.trim_zero_cents` | boolean | no | yes | Leave out the fraction of a whole amount, so that £100.00 is £100. |
| `locale` | string | no | yes | A BCP 47 language tag, such as en-GB; the device's locale if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `date` | {date, date_style?, time_style?, pattern?, time_zone?} | yes | no | A date, its time, or both. |
| `date.date` | date | yes | yes | The date. |
| `date.date_style` | `none` or `short` or `medium` or `long` or `full` | no | yes | How much of the date to show; medium if neither style is given, otherwise none. |
| `date.time_style` | `none` or `short` or `medium` or `long` or `full` | no | yes | How much of the time to show; none if absent. |
| `date.pattern` | string | no | yes | A Unicode date pattern, such as d MMM yyyy, instead of styles. |
| `date.time_zone` | string | no | yes | An IANA time zone, such as Europe/London; the device's if absent. |
| `locale` | string | no | yes | A BCP 47 language tag, such as en-GB; the device's locale if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `interval` | {from, to, date_style?, time_style?, time_zone?} | yes | no | The span between two dates, with what they share written once, as in 12 – 14 Dec 2026. |
| `interval.from` | date | yes | yes | The first date. |
| `interval.to` | date | yes | yes | The last date. |
| `interval.date_style` | `none` or `short` or `medium` or `long` or `full` | no | yes | How much of each date to show; medium if neither style is given, otherwise none. |
| `interval.time_style` | `none` or `short` or `medium` or `long` or `full` | no | yes | How much of each time to show; none if absent. |
| `interval.time_zone` | string | no | yes | An IANA time zone, such as Europe/London; the device's if absent. |
| `locale` | string | no | yes | A BCP 47 language tag, such as en-GB; the device's locale if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `duration` | {seconds, style?, units?} | yes | no | A length of time. |
| `duration.seconds` | number | yes | yes | How long, in seconds; not negative, and no more than 10,000,000,000,000, about 317,000 years. |
| `duration.style` | `positional` or `abbreviated` or `short` or `full` | no | yes | positional (1:05:00), abbreviated (1h 5m), short (1 hr, 5 min) or full (1 hour, 5 minutes); abbreviated if absent. |
| `duration.units` | list of `days` or `hours` or `minutes` or `seconds`, at least 1 | no | yes | The units to use; days, hours, minutes and seconds if absent. |
| `locale` | string | no | yes | A BCP 47 language tag, such as en-GB; the device's locale if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `number` | {number, style?, significant_digits?, fraction_digits?, rounding?, increment?, grouping?} | yes | no | A number. |
| `number.number` | number | yes | yes | The number. |
| `number.style` | `decimal` or `percent` or `scientific` or `spell_out` or `ordinal` | no | yes | decimal (1,234.5), percent (25% for 0.25), scientific (1.2345E3), spell_out (one thousand two hundred thirty-four) or ordinal (1st); decimal if absent. |
| `number.significant_digits` | {minimum?, maximum?} | no | yes | How many significant digits to show, instead of fraction digits. |
| `number.significant_digits.minimum` | integer from 1 to 20 | no | yes | The fewest significant digits to show. |
| `number.significant_digits.maximum` | integer from 1 to 20 | no | yes | The most significant digits to show, rounding the rest. |
| `number.fraction_digits` | {minimum?, maximum?} | no | yes | How many digits to show after the decimal point. |
| `number.fraction_digits.minimum` | integer from 0 to 20 | no | yes | The fewest digits after the decimal point to show. |
| `number.fraction_digits.maximum` | integer from 0 to 20 | no | yes | The most digits after the decimal point to show, rounding the rest. |
| `number.rounding` | `ceiling` or `floor` or `down` or `up` or `half_even` or `half_down` or `half_up` | no | yes | How to round digits that aren't shown; half_even if absent. |
| `number.increment` | number | no | yes | Round to a multiple of this, such as 0.05. |
| `number.grouping` | boolean | no | yes | Whether to group thousands, as in 1,234; the locale's habit if absent. |
| `locale` | string | no | yes | A BCP 47 language tag, such as en-GB; the device's locale if absent. |

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `join` | {array, separator?, last_separator?} | yes | no | Strings joined, the same in every locale. |
| `join.array` | list of string | yes | yes | The strings to join. |
| `join.separator` | string | no | yes | What goes between them; ", " if absent. |
| `join.last_separator` | string | no | yes | What goes between the last two instead, such as " and "; the separator if absent. |
| `locale` | string | no | yes | A BCP 47 language tag, such as en-GB; the device's locale if absent. |

### `this`

Its `value`, or a failure if its `condition` is false, so that `either` moves on.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `condition` | boolean | no | yes | Whether to return the value; true if absent. |
| `value` | any | yes | yes | The value. |

### `yes`

True when every `if` is true and no `unless` is.

| Field | Type | Required | Expression | Description |
|---|---|---|---|---|
| `if` | list of boolean | no | yes | Conditions that must all be true. |
| `unless` | list of boolean | no | yes | Conditions that must all be false. |

<!-- /keywords -->

Add your own by passing more keywords:

```kotlin
val greet = Keyword { spec -> "Hello, ${string(spec, "name")}" }
Compute(Compute.standard + ("greet" to greet))
```

Read fields by name, as `string(spec, "name")` does, so that a failure says which field it came from. Fail with `fail("why")` and recover with `orElse({ … }, { … })`. Failures travel as an internal signal, not a `ComputeException`, and it isn't an `Exception`, so a `catch (e: Exception)` in your keyword won't swallow one; don't catch `Throwable` or use `runCatching` around readers. To cache a computed value, `capture { … }` returns the value or a `Failure`, and `fail(failure)` fails with it again later. Compute a sub-expression with `value(…)`, not `engine.compute(…)`, which starts a separate evaluation. `Signature` and `keyword(signature) { … }` add your keyword to the schema and the reference.

A keyword whose value hasn't arrived yet, such as data still on its way, calls `loading("what")`. A `default` applies, so content can show a placeholder, but `exists`, `count` and `either` don't decide anything on a value that is loading: they pass it on, and the caller sees `ComputeException.loading`, so it knows to compute again once the value arrives.

Evaluation is synchronous, and a `Compute` can be shared between threads. It is pure, except for `date`'s `now`, `math`'s `random` and `string`'s `uuid`, which read the clock or draw at random when the expression is computed. They don't compute again by themselves: `now` stays the time it was read until something computes the expression again. Reading a store, with `from`, and fetching, with `http`, are in [Reactive](#reactive). Keywords that fetch for each element (`each`), need a vocabulary (`language`, `dynamic`) or depend on the platform (`as`) are not here yet.

## Text

`text` turns values into what people read: a price, date, interval, duration or number, written for a locale by the platform's own formatters, or a list of strings joined. Each spec names one kind of text, with an optional `locale` (a BCP 47 tag such as `en-GB`; the device's if absent) beside it:

```json
{"{returns}": {"text": {"price": {"amount": 100, "currency": "GBP", "trim_zero_cents": true}, "locale": "en-GB"}}, "default": ""}
```

| Spec | Gives |
|---|---|
| `{"price": {"amount": 100.5, "currency": "GBP"}}` | £100.50 |
| `{"price": {"amount": 1234.5, "currency": "GBP", "format": "iso"}}` | GBP 1,234.50 |
| `{"price": {"amount": -5, "currency": "GBP", "format": "accounting"}}` | (£5.00) |
| `{"date": {"date": "2026-12-12T14:30:00Z", "date_style": "long"}}` | 12 December 2026 |
| `{"date": {"date": "2026-12-12T14:30:00Z", "pattern": "d MMM yyyy HH:mm", "time_zone": "Asia/Tokyo"}}` | 12 Dec 2026 23:30 |
| `{"interval": {"from": "2026-12-12T10:00:00Z", "to": "2026-12-14T10:00:00Z"}}` | 12 – 14 Dec 2026 |
| `{"duration": {"seconds": 3900}}` | 1h 5m |
| `{"duration": {"seconds": 3900, "style": "positional"}}` | 1:05:00 |
| `{"number": {"number": 0.256, "style": "percent", "fraction_digits": {"minimum": 1}}}` | 25.6% |
| `{"number": {"number": 3.14159, "significant_digits": {"maximum": 3}}}` | 3.14 |
| `{"number": {"number": 23, "style": "ordinal"}}` | 23rd |
| `{"join": {"array": ["Ada", "Grace", "Hedy"], "last_separator": " and "}}` | Ada, Grace and Hedy |

(The examples are in `en-GB`, in London.) Dates are written in a `time_zone`, an IANA name such as `Europe/London`, or the device's. A date has a `date_style` and a `time_style`, each `none`, `short`, `medium`, `long` or `full`, or a Unicode `pattern` instead. Numbers round `half_even` unless told otherwise, and `increment` rounds the number as shown to a multiple, such as 0.05, so a percentage's increment is of the percentage: 0.256 to an increment of 0.5 is 25.5%. A price, like a number, rounds the shortest decimal for its amount, so 1.015 is £1.02 though the double nearest 1.015 is a little less. `join` is plain joining, the same in every locale.

An unknown currency, time zone or style, a malformed locale, a negative duration or one of more than 10,000,000,000,000 seconds (about 317,000 years), a date more than 100,000,000,000,000 seconds (about 3.2 million years) from 1970, or an ordinal of a fraction fails, so the `default` applies. Formatters are made once for each set of settings and kept.

The JVM and Apple's platforms agree on most text, but not all of it, since each writes it as its own platform does:

- On Apple's platforms, `text` uses NSNumberFormatter, NSDateFormatter, NSDateIntervalFormatter and NSDateComponentsFormatter, in every language they know.
- On the JVM, it uses java.text and java.time. The JDK has no interval, duration, spelt-out or ordinal formatter, so Spellbook writes those itself: durations, spelt-out numbers and ordinals are in English whatever the locale, and intervals write what two dates share once only for styles with a month name (medium and long), joining the rest in full. A `plural` price uses the currency's display name, which the JDK doesn't make plural (100.50 British Pound).
- Small differences remain where the platforms' locale data differ, such as how a date is joined to its time (12 Dec 2026, 14:30 on the JVM, 12 Dec 2026 at 14:30 on Apple's platforms) or which yen sign Japanese uses. Patterns are Unicode date patterns, and letters beyond the common ones (`y`, `M`, `L`, `d`, `E`, `a`, `h`, `H`, `m`, `s`, `z`) may differ; the JVM fails on a letter it doesn't know, where Apple's platforms write it as they see fit.

## Maths

`math` does arithmetic. Each spec names one operation, and every number in it may be an expression:

```json
{"{returns}": {"math": {"sum": {"array": [{"price": 3.5}, {"price": 2.25}], "key_path": ["price"]}}}, "default": 0}
```

| Spec | Gives |
|---|---|
| `{"add": [1, 2, 3]}` | 6 |
| `{"subtract": [10, 3]}` | 7 |
| `{"multiply": [2, 3, 4]}` | 24 |
| `{"divide": [6, 3]}` | 2 |
| `{"divide": [7, 2]}` | 3.5 |
| `{"modulo": [-1, 3]}` | 2 |
| `{"power": [2, 10]}` | 1024 |
| `{"negate": 5}` | -5 |
| `{"round": {"value": 3.14159, "places": 2}}` | 3.14 |
| `{"round": {"value": 2.5, "rounding": "half_even"}}` | 2 |
| `{"round": {"value": 1234, "places": -2}}` | 1200 |
| `{"clamp": {"value": 15, "min": 0, "max": 10}}` | 10 |
| `{"interpolate": {"from": 0, "to": 10, "amount": 0.25}}` | 2.5 |
| `{"sum": {"array": [{"price": 3.5}, {"price": 2.25}], "key_path": ["price"]}}` | 5.75 |
| `{"average": [1, 2, 3, 4]}` | 2.5 |
| `{"max": [3, 3.5, 2]}` | 3.5 |
| `{"random": {"min": 1, "max": 6}}` | 1 to 6 |

`add` and `multiply` take any number of numbers. `subtract`, `divide`, `modulo` and `power` take two, in the order they are written in a formula. `sum`, `average`, `min` and `max` total a list of numbers, or a list of anything with a number at the same `key_path` in each, such as the prices in a basket, which may itself be computed by `array_map` or `array_filter`.

Integers in give an integer out when the answer is whole: 6 divided by 3 is 2, but 7 divided by 2 is 3.5. A number with a fraction gives a fraction, as `number` does, except that `round` to no places gives an integer. An integer too big for a `Long` becomes a `Double` rather than overflowing.

`round` rounds the number as written in decimal, so 1.005 to two places is 1.01, though the double nearest 1.005 is a little less. It rounds halves away from zero (`half_up`) unless given a `rounding`, as people round by hand; `text`, which follows the platforms' formatters, rounds `half_even`. `modulo`'s answer has the divisor's sign, so it counts round a cycle: -1 modulo 3 is 2, and is never the divisor itself, even for a tiny number of the other sign that would round to it.

Dividing by zero, a number that isn't one, an answer that isn't finite (such as 10 to the power 400), the `average`, `min` or `max` of nothing, and an element without a number at the key path all fail, so the `default` applies.

## Strings

`string` builds strings and takes them apart, the same in every locale:

```json
{"{returns}": {"string": {"template": "Hello {name}, you have {count} items", "values": {"name": "Ada", "count": 3}}}}
```

| Spec | Gives |
|---|---|
| `{"concat": ["Total: ", 12.5, " for ", 3, " items"]}` | Total: 12.5 for 3 items |
| `{"template": "Hello {user.name}", "values": {"user": {"name": "Ada"}}}` | Hello Ada |
| `{"uppercase": "hello"}` | HELLO |
| `{"lowercase": "HELLO"}` | hello |
| `{"capitalise": "hello world"}` | Hello world |
| `{"titlecase": "hello world"}` | Hello World |
| `{"trim": "  hello  "}` | hello |
| `{"slice": {"of": "hello", "from": 1, "to": 4}}` | ell |
| `{"split": {"of": "a,b,c", "separator": ","}}` | ["a", "b", "c"] |
| `{"replace": {"of": "a.b.c", "pattern": ".", "with": "-"}}` | a-b-c |
| `{"replace": {"of": "12-12-2026", "pattern": "(\\d+)-(\\d+)-(\\d+)", "with": "$3/$2/$1", "regex": true}}` | 2026/12/12 |
| `{"pad_start": {"of": "7", "length": 3, "with": "0"}}` | 007 |
| `{"pad_end": {"of": "ab", "length": 4, "with": "."}}` | ab.. |
| `{"url_encode": "café & cake"}` | caf%C3%A9%20%26%20cake |
| `{"url_decode": "caf%C3%A9"}` | café |
| `{"to_number": "42"}` | 42 |
| `{"from_number": {"number": 3.1, "places": 2}}` | 3.10 |
| `{"uuid": {}}` | a random UUID, such as 0f8e3a8c-… |

Numbers, booleans, dates and null join into a string as plain text, in `concat` and `template` alike: a whole number without a trailing .0, a fraction without an exponent, true or false, a date in ISO 8601, and null as nothing. A list or map has no plain text, so it fails. A placeholder in a `template` is a name in `values`, or a key path into one with dots, as in `{user.name}` or `{scores.0}`; a placeholder without a value fails, and `{{` and `}}` write braces. Each value may be an expression, and only those the template uses are computed.

`replace` replaces text as it is, unless `regex` is true; a regular expression may be at most 1,000 characters, in a string of at most 10,000. `to_number` reads a number written plainly, such as 42, -1.5 or 2e3, and fails on anything else, such as 1,000, so its `default` applies. `from_number` writes a number plainly with exactly `places` digits after the point, rounding `half_up` as `math.round` does; `text` writes numbers for a locale. Positions in `slice` and lengths in padding count UTF-16 code units, as `count` does, and padding makes at most 10,000 of them. Whether a string starts or ends with another is a `comparison`: `starting` and `ending`, which ignore case as `containing` does.

## Dates

`date` makes a date from seconds `since` the epoch, `from` an ISO 8601 string, a `date` as it is (such as one read from data), or `now`, and adds a length of time with `plus` or takes one away with `minus`, in days, hours, minutes and seconds:

```json
{"{returns}": {"date": {"now": {}, "plus": {"days": 7}}}}
{"{returns}": {"date": {"date": "2026-12-12T14:30:00Z", "minus": {"hours": 1, "minutes": 30}}}}
```

A day is 24 hours, whatever the clocks do in a time zone; months and years, which need a calendar, aren't here. `seconds` measures between two dates, and `comparison` orders them.

`now` is the time when the expression is computed. Computing is pure otherwise, so `now` doesn't move on by itself: content that counts down needs something to compute it again, and `Reactive`, which computes again only when a route changes, doesn't yet.

## Reactive

`spellbook-reactive` adds `from`, which reads a store, [`http`](#http), which fetches, and [`socket`](#socket), which listens, and streams what an expression computes to as the store changes:

```kotlin
implementation("com.github.ghosalmartin.Spellbook:spellbook-reactive:<tag>")
```

```kotlin
val reactive = Reactive(
    Source { route -> flow { emitAll(store.stream(Route(*route.toTypedArray()))) } },
    expressionsAt = { route -> route.firstOrNull() == "content" },
    scope = viewModelScope, // where the work runs; cancel it to stop everything
)

reactive.stream(mapOf("{returns}" to mapOf("yes" to mapOf("if" to listOf(
    mapOf("{returns}" to mapOf("comparison" to mapOf("equal" to mapOf(
        "first_operand" to mapOf("{returns}" to mapOf("from" to listOf("user", "tier"))),
        "second_operand" to "gold",
    )))),
))))).collect { computed -> /* Value(true), Value(false), Loading(…) or Failed(…) */ }
```

A `Source` is anything that streams the value at a route; the line above adapts an AnySubscripts `Store` or `Pond`. A value it has already is computed in the same turn, since its flow is collected at once, up to where it first waits, so keep heavy work before its first value on a dispatcher of its own, with `flowOn`.

- **Dependencies are found, not declared.** Each evaluation records the routes `from` read, and the stream listens to exactly those. When one changes it computes again; if it then reads different routes, because an `either` took another branch, it stops listening to the ones it left. Conditions that `yes` and `either` never reach aren't read, so aren't listened to.
- **Loading is not failing.** A route that hasn't had a value yet is loading: a `default` shows meanwhile, `exists`, `count` and `either` wait rather than decide, and with no `default` the stream says `Loading`. A route whose value is null has nothing there, which is a failure, so `exists` is false.
- **The store can define itself, where you allow it.** At routes for which `expressionsAt` is true, a value that is itself an expression is computed, and what it reads is followed too. A route inside one reads into its value: `from ["screens", "home", "rails"]` when `screens.home` holds the expression. A cycle among such values fails with the routes involved: `Cycle: [a] → [b] → [a]`. Elsewhere an expression in the store is only data, so that values from users or backends can't run as expressions.
- **Stored values are shared, and never glitch.** A stored expression is computed once for every stream that reads it, and each route of the store is subscribed to once. A change marks what depends on it, then everything marked is brought up to date in order, each value at most once, and what reads a value that came out the same isn't computed again. Streams emit only once the whole change has gone through, so none ever shows a mix of values from before and after it.
- **It finds everything it waits for at once.** When a list's elements wait on different routes, as `from` with each element's id does, one evaluation reads past the ones that are loading to find them all, and `yes` reads past a loading condition in case a later one decides the answer. New subscriptions get until `settle` (100 ms) passes with nothing delivered, and at most twenty times that, to deliver what the store already holds before a stream says `Loading`, so values that are there arrive without a moment of loading first, or of a `default` meant for while they load.
- **A source that fails fails its route.** If a route's stream throws or ends, `from` fails there, so a `default` or `either` takes over; the route isn't subscribed again while anything keeps reading it.
- **Each route counts once.** However often a route is read, as `from` inside `array_filter` does, it is listened to once and a stored expression there is computed once. Changes that arrive together are computed together, a result equal to the last one isn't streamed again, and a collector that falls behind gets the latest.

Cancelling the scope stops everything: every stream ends, and `send` returns false.

`Reactive.vocabulary` is the keywords with `from`, `http` and `socket`, for `Schema.json(reactive.vocabulary)` and `Reference.markdown(reactive.vocabulary)`.

### `http`

`http` is the response to a request, fetched through the app's own client, so that Spellbook depends on none:

```kotlin
val reactive = Reactive(
    source,
    http = Http { request -> /* send with any client */ HttpResponse(status, bodyText, headers) },
    scope = viewModelScope,
)
```

```json
{
  "{returns}": {
    "http": {
      "request": {
        "method": "POST",
        "url": "https://api.example.com/search/{query}",
        "headers": [{ "name": "Authorization", "value": { "{returns}": { "from": ["user", "token"] } } }],
        "body": { "{returns}": { "object": { "page": 1 } } },
        "timeout": 10,
        "cache": { "policy": "no_cache" }
      },
      "action": "search",
      "refresh": { "{returns}": { "from": ["search", "pulled"] } }
    }
  },
  "default": { "status": 0, "body": [] }
}
```

Only `request.url` is required, and every field may be an expression. The method is `GET` unless given. A `body` that is text is sent as it is; any other value is sent as JSON, with `Content-Type: application/json` unless a header says otherwise. `timeout` is in seconds. `cache.policy` is one of the Fetch standard's: `default`, `no_store`, `reload`, `no_cache`, `force_cache` or `only_if_cached`, for the client to map onto its own cache. `read` says how to read the response's body: `auto`, the default, as JSON when its Content-Type says so; `json`, whatever it says, for servers that don't say; or `text`.

The value is the response:

```json
{ "status": 200, "url": "https://…", "headers": [{ "name": "Content-Type", "value": "application/json" }], "body": { … }, "time": "<Instant>" }
```

- **The body is parsed when it is JSON.** A content type that mentions `json` is parsed into maps and lists; anything else stays text. `time` is when it was fetched, a `kotlin.time.Instant`. JSON nested more than 512 deep, longer than 16 MiB, or with a number too big for a double, such as `1e999`, doesn't parse, so that a hostile body fails rather than exhausting the stack or memory.
- **A bad status is still a response.** A status outside 2xx, or JSON that doesn't parse, adds an `error`, such as `"HTTP 404"`, so `exists` can test for it. Only no response at all, a lost connection or the `timeout` passing, fails, so a `default` applies.
- **Loading while in flight.** A `default` shows meanwhile, as it does for a route that hasn't arrived. Responses that come within `settle` arrive without a moment of loading first.
- **A request is a route.** Requests that are equal, with the same `action` and `refresh`, are sent once for everything that reads them, while anything does. When what an expression asks for changes, the new request is sent, and the old one is cancelled if nothing else reads it. Once nothing reads a request it is forgotten, so reading it again fetches it again. A response, or a failure, stays while anything reads it: change `refresh`, to any new value, to fetch again.
- **What is random is drawn once.** A request with a `uuid`, a `random` number or the time `now` in it, such as a request id in a header, would be a new request each time what reads it computes again, so every response would fetch another, for ever. Instead each expression keeps the request it asked for while nothing else the request reads changes, and draws its random parts afresh only when something does. The same goes for what a `socket` sends.
- **Placeholders fill in the current element.** `{name}` in the `url`, a header's value or a text `body` is filled from the current element, when it is a map: what `item` reads, in `array_map` or a remote route. In the URL it is percent-encoded. A name the element doesn't have fails rather than send a request nobody meant, and so does a line break in a header's name or value, which would let a value add headers of its own. Spellbook has no string concatenation, and a URL is where one is needed most; a JSON body can be built with `object` and `item` instead.
- **Without an `Http`**, `http` fails with `No Http was given to Reactive`, so a `default` applies.

### `socket`

`socket` is the latest message from a WebSocket, kept up to date, through the app's own client:

```kotlin
val sockets = Sockets { request ->
    val session = client.webSocketSession(request.url) { request.headers.forEach { header(it.name, it.value) } }
    object : SocketConnection {
        override val incoming = session.incoming.receiveAsFlow().filterIsInstance<Frame.Text>().map { it.readText() }
        override suspend fun send(text: String) = session.send(text)
        override fun close() { session.cancel() }
    }
}
Reactive(source, sockets = sockets, scope = viewModelScope)
```

```json
{
  "{returns}": {
    "socket": {
      "url": "wss://live.example.com/match/{id}",
      "headers": [{ "name": "Authorization", "value": { "{returns}": { "from": ["user", "token"] } } }],
      "protocols": ["v1"],
      "send": { "{returns}": { "object": { "subscribe": { "{returns}": { "item": ["id"] } } } } },
      "accumulate": 20,
      "action": "score"
    }
  },
  "default": "Connecting…"
}
```

Only `url` is required, and every field may be an expression. Placeholders fill in the URL and headers as they do for `http`.

- **The value is the latest message**, parsed if it is JSON, else the text, and every message computes again what reads it. With `accumulate`, it is the latest that many messages, oldest first, as a list. Messages that arrive faster than expressions compute are taken together, keeping only the latest 1,000, the most `accumulate` can ask for, so a socket that floods can't fill memory. A message longer than 1 MiB fails the connection, which opens again after a while.
- **Loading until the first message.** A `default` shows meanwhile.
- **`send` is sent on opening**, and again whenever it changes, and again on every reconnection, before anything sent from outside: a subscription, say. Text is sent as it is, a list as one message for each element, and any other value as JSON. When several expressions read the same socket, what each asks to send is sent.
- **A socket that closes or fails fails what reads it**, so a `default` applies, and opens again after one second, then two, four and so on up to thirty, each less up to half of it at random so that clients dropped together don't all come back together, for as long as anything reads it. The wait starts again from one second once a connection delivers a message or stays open for ten seconds, so a server that accepts and closes at once isn't asked every second. The value comes back with the next message.
- **A socket is a route.** Sockets with the same URL, headers, protocols and `action` are opened once for everything that reads them, while anything does, and closed once nothing does. `accumulate` and `send` don't make another socket.
- **Remote routes can be live.** A remote route whose `data` is a `socket` serves every message: `["api", "match", "{id}"]` with a socket to `wss://…/match/{id}` keeps `from ["api", "match", "m1", "home"]` up to date.
- **Actions send with `Reactive.send(url, message)`**, on every socket to that URL that expressions read, text as it is and anything else as JSON. A socket that is reconnecting sends it once open, after what its readers send; a message whose sending fails is sent again on the next connection. It returns false if nothing reads a socket to that URL.
- **`Reactive.connected = false` closes every socket**, as an app going into the background should, keeping each one's latest value and emitting `<action>.socket.paused`; `true` opens them again at once, without waiting out a backoff, even one that had begun before the pause, and the backoff starts again from one second.
- **Without `Sockets`**, `socket` fails with `No Sockets was given to Reactive`.

### Expression events

`events` hears what expressions do beyond computing a value:

```kotlin
Reactive(source, http = http, events = { name, context -> analytics.track(name, context) })
```

A request with an `action` emits `<action>.request.started` when it is sent, then `<action>.request.succeeded` for a 2xx response, `<action>.request.failed` for any other response or none, or `<action>.request.cancelled` if nothing reads it any more before it ends. The context has `url` and `method`, then `status` and `error` where there are any, and `duration` in milliseconds. A request without an `action` emits nothing, and a request that many expressions read emits once, as it is sent once.

A socket with an `action` emits `<action>.socket.opened` when it opens; `<action>.socket.message` for every message, with `count`, the messages so far on this connection, but not the message itself; `<action>.socket.closed` when the server closes it, with `count` and `duration`, or when nothing reads it any more; `<action>.socket.failed` with `error` when it can't open or fails; and `<action>.socket.reconnecting` with `attempt` and `delay` in milliseconds before it tries again. Every context has `url`. A busy socket emits a message event for each message: filter them in `events` if they are too many to forward.

Events are fire and forget: they never change what is computed, and an exception from `events` is ignored. It is called from Reactive's scope, so hand the event off rather than work on it there. Other asynchronous keywords will emit through the same callback too, as `<action>.<what>.<phase>`.

### Remote routes

A network API can be part of the store. `remotes` names a route of the store that holds definitions, so content delivers them like anything else:

```kotlin
Reactive(source, http = http, remotes = listOf("remotes"))
```

```json
[
  {
    "route": ["api", "programme", "{id}"],
    "data": { "{returns}": { "http": { "request": { "url": "https://api.example.com/programmes/{id}" } } } }
  }
]
```

Then `{"from": ["api", "programme", "abc", "body", "title"]}` fetches `https://api.example.com/programmes/abc` and reads into the response.

- **A pattern captures keys as `item`.** A key `{name}` in `route` matches any key and captures it, and other keys match only themselves. A route that matches is served by its `data`, an expression computed with what the pattern captured as the current element: `{"id": "abc"}`, which `item` and `http`'s placeholders read. A route beneath it reads into its value, and `Nothing at` a route its value doesn't have.
- **`data` can reshape.** It is any expression: `object` to build a value from `item` and the response, or `map` with `src` set to the `http` and a copy of `["body"]` to `[]` to serve just the body.
- **Remote routes come first.** A route that matches is the remote route's, whatever the store holds there; a route that no pattern matches is the store's, as are the definitions themselves. The shortest route that matches decides, as the outermost stored expression does, and among patterns of that length the first in the list. A store whose absent routes never deliver would make "use the store unless it has nothing" wait out the settle window on every read, and decide by timing; precedence decides by content.
- **Each matched route is computed once.** `["api", "programme", "abc"]` is computed once for everything that reads it or beneath it, while anything does, so its request is sent once; `["api", "programme", "xyz"]` is another. Once nothing reads it, it is forgotten.
- **Definitions are live.** When they change, routes whose definition changed compute again, and routes that no longer match are the store's again. Reads wait for the definitions to arrive, up to the settle window; a store that never delivers them has none. Entries that aren't `{"route": [keys…], "data": …}` are ignored. Definitions are read as data, never run themselves, and `data` may read other routes, remote or not; a cycle among them fails, as among stored expressions.

## Playground

[`playground/`](playground) is a fake streaming app on the whole stack: a catalogue of thousands of items, a user, config, and content that turns them into screens and analytics through a dozen chained expressions stored in an AnySubscripts store. It is a separate build, not part of CI, and needs AnySubscripts in the local Maven repository (`./gradlew publishToMavenLocal` in an AnySubscripts checkout).

- `./gradlew test` checks every screen against a plain-Kotlin oracle through hundreds of random changes, one at a time and in storms, and checks that no screen ever shows a mix of values from before and after a change.
- `./gradlew run --args="stress 5000"` measures cold start, latency, storms and subscriptions.
- `./gradlew :ui:run` opens a desktop window: the home screen as the content computes it, controls for the data and for storms, live metrics, every shared stored value as it updates, and the stored expressions to edit live.
- `./gradlew run --args="watch"` streams the screens and takes `set <route> <json>` from the keyboard; `dump <dir>` writes the data and content as JSON.

## Sample app

[`sample/`](sample) is a streaming app for Android, iOS and desktop that is all content: every component, screen, layout, colour and action is JSON in [`sample/content`](sample/content), with a different UX for each platform, and the code is a cut-down framework of a few primitives that draws whatever content describes. See [its README](sample/README.md).

Give `Reactive` a background scope, not the composition's, so expressions never compute on the main thread. Like the playground, it is a separate build, not part of CI.

## Performance

| | JVM | macOS native, release |
|---|---|---|
| A visibility rule (`yes` with comparisons) | 0.17 µs | 1.0 µs |
| A five-branch `either` | 0.11 µs | 0.5 µs |
| A failure replaced by its `default` | 0.09 µs | 0.4 µs |
| Filter, sort, slice and group 1000 items | 0.19 ms | 0.9 ms |
| Reshape 1000 items with `array_map`, 3 copies each | 0.25 ms | 1.1 ms |
| `exists` on a missing key, over 1000 items | 0.07 ms | 0.4 ms |

Failing is ordinary control flow (`either` tries branches, `default` replaces failures, `exists` asks whether something fails), so the built-in keywords pass a failure back as a value rather than throwing it: throwing costs microseconds on native targets. A custom keyword's `fail` does throw, but only as far as the keyword's own boundary.

Run `BENCHMARK=true ./gradlew jvmTest --tests '*ComputeBenchmark*'` to measure on the JVM. On a Mac, `./gradlew linkBenchReleaseTestMacosArm64`, then `BENCHMARK=true build/bin/macosArm64/benchReleaseTest/bench.kexe --ktest_filter='*Benchmark*'` measures an optimised native build; the debug build that `macosArm64Test` runs is several times slower.

Expressions nest at most 256 deep (`MAX_DEPTH`), a key path may index at most 10,000 past the end of a list, a regular expression (in `comparison`'s `matching` and `string`'s `replace`) may be at most 1,000 characters and match a string of at most 10,000, and `pad_start` and `pad_end` make strings of at most 10,000, so that bad content fails rather than exhausting the stack or memory. A keyword that overflows the stack anyway fails, so its `default` applies, on the JVM; native platforms can't catch it, which is what the limits are for. The limits don't stop a regular expression that backtracks badly, such as `(a+)+b`, from taking a long time, so content from untrusted hands shouldn't choose patterns.

## Errors

When an expression fails and has no `default`, the `ComputeException` says where, as a path of keyword and field names and list indices, and what went wrong:

```
yes.if[0].comparison.greater.first_operand.number.from.abs: Expected a number but got "ten"
```

The same path is available as a list in `ComputeException.path`, and the message without it in `reason`, so a tool, or a model writing expressions, can go straight to the part to fix. When every branch of an `either` fails, the path points into the last one. When a `default` fails too, its path starts with `default`.

An unknown keyword is a failure like any other, so its `default` applies.
