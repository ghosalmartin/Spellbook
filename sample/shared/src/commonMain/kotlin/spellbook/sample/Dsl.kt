package spellbook.sample

import spellbook.compose.route

// Builders for the JSON a server would send. They only save typing: everything they make is plain maps and lists.

private object None

fun r(keyword: String, spec: Any?, default: Any? = None): Map<String, Any?> =
    if (default === None) mapOf("{returns}" to mapOf(keyword to spec))
    else mapOf("{returns}" to mapOf(keyword to spec), "default" to default)

fun from(path: String, default: Any? = None) = r("from", route(path), default)

/** `from` with some parts of the route computed, such as an id read from the current element. */
fun fromParts(vararg parts: Any?, default: Any? = None) = r("from", parts.toList(), default)

fun item(path: String = "") = r("item", route(path))
fun itemParts(vararg parts: Any?) = r("item", parts.toList())

fun eq(a: Any?, b: Any?) = r("comparison", mapOf("equal" to mapOf("first_operand" to a, "second_operand" to b)))
fun lt(a: Any?, b: Any?, default: Any? = None) = r("comparison", mapOf("less" to mapOf("first_operand" to a, "second_operand" to b)), default)
fun gt(a: Any?, b: Any?, default: Any? = None) = r("comparison", mapOf("greater" to mapOf("first_operand" to a, "second_operand" to b)), default)
fun matching(text: Any?, pattern: Any?) = r("comparison", mapOf("matching" to mapOf("first_operand" to text, "second_operand" to pattern)))

fun all(vararg conditions: Any?) = r("yes", mapOf("if" to conditions.toList()))
fun none(vararg conditions: Any?) = r("yes", mapOf("unless" to conditions.toList()))
fun any(vararg conditions: Any?) = r("any", conditions.toList())

fun exists(value: Any?) = r("exists", mapOf("value" to value))
fun count(of: Any?) = r("count", mapOf("of" to of))
fun filter(array: Any?, predicate: Any?) = r("array_filter", mapOf("array" to array, "predicate" to predicate))
fun sortBy(array: Any?, key: String, order: String = "descending") =
    r("array_sort", mapOf("array" to array, "predicates" to listOf(mapOf("key_path" to route(key), "order" to order))))
fun sortByValue(array: Any?, value: Any?, order: String = "descending") =
    r("array_sort", mapOf("array" to array, "predicates" to listOf(mapOf("value" to value, "order" to order))))
fun first(n: Int, of: Any?) = r("array_slice", mapOf("of" to of, "to" to n), default = emptyList<Any?>())
fun at(index: Int, of: Any?, default: Any? = None) = r("array_subscript", mapOf("index" to index, "of" to of), default)
fun choose(vararg branches: Pair<Any?, Any?>) = r("either", branches.map { (condition, value) -> mapOf("condition" to condition, "value" to value) })
fun obj(vararg fields: Pair<String, Any?>) = r("object", fields.toMap())
