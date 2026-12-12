package spellbook

import kotlin.test.assertTrue

internal val engine = Compute()

/** `{ "{returns}": { keyword: spec } }`, plus `"default"` when one is given. */
internal fun returns(keyword: String, spec: Any?): Map<String, Any?> = mapOf(Compute.RETURNS to mapOf(keyword to spec))

internal fun returns(keyword: String, spec: Any?, default: Any?): Map<String, Any?> =
    mapOf(Compute.RETURNS to mapOf(keyword to spec), Compute.DEFAULT to default)

/** Computes [value] with an optional current [element]. */
internal fun compute(value: Any?): Any? = engine.compute(value)

internal fun compute(value: Any?, element: Any?): Any? = engine.compute(value, element)

/** Asserts JSON equality, so `1` equals `1.0` and lists and maps compare by contents. */
internal fun assertJson(expected: Any?, actual: Any?) {
    assertTrue(jsonEquals(expected, actual), "Expected <$expected> but was <$actual>")
}
