# Spellbook

Logic carried in data. Spellbook evaluates `{returns}` expressions in untyped trees (maps, lists, strings, numbers, booleans, dates), so a server can ship rules, choices and reshaping without an app release.

It is Kotlin Multiplatform, for JVM, iOS and macOS.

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

Anything that isn't an expression is a literal and comes back as it is.

## Keywords

| Keyword | Computes |
|---|---|
| `yes` | Whether every `if` is true and no `unless` is |
| `this` | Its `value`, failing if its `condition` is false |
| `either` | The first of a list of `this` that succeeds |
| `exists` | Whether its `value` computes without failing |
| `comparison` | `equal`, `matching` (a regular expression), `greater` or `less` between two operands, optionally `not` |
| `error` | Always fails with its `message`, to reach a `default` or the next `either` |
| `count` | The size of a list, map or string, or 0 if it is missing or fails |
| `number` | The `abs`, `ceil` or `floor` of a number |
| `date` | A date since the Unix `epoch` or from an `iso` 8601 string |
| `seconds` | The seconds `from` one date `to` another |
| `item` | The value at a key path in the current element |
| `map` | `src` with computed values copied in at key paths |
| `array_filter` | The elements for which a `predicate` is true |
| `array_map` | Each element with `map`'s copies applied, optionally flattened |
| `array_sort` | The elements sorted by key paths, ascending or descending |
| `array_slice` | The elements `from` one index `to` another, optionally reversed |
| `array_subscript` | The element at an `index`, optionally from the end |
| `array_zip` | Several arrays interleaved |
| `array_group` | The elements in groups `into` sizes, or `by` a computed value |

Add your own by passing more keywords:

```kotlin
val greet = Keyword { spec -> "Hello, ${string(spec.field("name"))}" }
Compute(Compute.standard + ("greet" to greet))
```

Evaluation is synchronous and pure. Keywords that wait on data (`from`, `each`, `http`), need a vocabulary (`language`, `dynamic`) or depend on the platform (`as`, `text`) are not here yet.

## Performance

Failing is ordinary control flow (`either` tries branches, `default` replaces failures), so on the JVM failures skip recording a stack trace. A typical visibility rule computes in about 0.2 µs, and filtering, sorting and grouping 1000 items in about 0.2 ms. Run `BENCHMARK=true ./gradlew jvmTest --tests '*ComputeBenchmark*'` to measure on your machine.

## Errors

When an expression fails and has no `default`, the `ComputeException` says where, as a path of keyword and field names and list indices, and what went wrong:

```
either[1].condition.comparison.less.first_operand: Expected a number but got "abc"
```

The same path is available as a list in `ComputeException.path`, so a tool, or a model writing expressions, can go straight to the part to fix.

An unknown keyword is a failure like any other, so its `default` applies.
