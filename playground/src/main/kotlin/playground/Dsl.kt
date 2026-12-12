package playground

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

// Builders for the JSON a server would send. They only save typing: everything they make is plain maps and lists,
// written out by `dump` and read back by `load` exactly as content would arrive.

private object None

/** A route written with dots, as `user.history.i0042.progress`; numeric parts are list indices. */
fun route(path: String): List<Any> = if (path.isEmpty()) emptyList() else path.split('.').map { it.toIntOrNull() ?: it }

fun r(keyword: String, spec: Any?, default: Any? = None): Map<String, Any?> =
    if (default === None) mapOf("{returns}" to mapOf(keyword to spec))
    else mapOf("{returns}" to mapOf(keyword to spec), "default" to default)

fun from(path: String, default: Any? = None) = r("from", route(path), default)

/** `from` with some parts of the route computed, such as an id read from the current element. */
fun fromParts(vararg parts: Any?, default: Any? = None) = r("from", parts.toList(), default)

fun item(path: String = "") = r("item", route(path))

fun eq(a: Any?, b: Any?) = r("comparison", mapOf("equal" to mapOf("first_operand" to a, "second_operand" to b)))
fun lt(a: Any?, b: Any?, default: Any? = None) = r("comparison", mapOf("less" to mapOf("first_operand" to a, "second_operand" to b)), default)
fun gt(a: Any?, b: Any?, default: Any? = None) = r("comparison", mapOf("greater" to mapOf("first_operand" to a, "second_operand" to b)), default)

fun all(vararg conditions: Any?) = r("yes", mapOf("if" to conditions.toList()))
fun none(vararg conditions: Any?) = r("yes", mapOf("unless" to conditions.toList()))

/** Either of the conditions: there is no `or` keyword, so it is not (not a and not b). */
fun any(vararg conditions: Any?) = none(none(*conditions))

fun exists(value: Any?) = r("exists", mapOf("value" to value))
fun count(of: Any?) = r("count", mapOf("of" to of))
fun filter(array: Any?, predicate: Any?) = r("array_filter", mapOf("array" to array, "predicate" to predicate))
fun sortBy(array: Any?, key: String, order: String = "descending") =
    r("array_sort", mapOf("array" to array, "predicates" to listOf(mapOf("key_path" to route(key), "order" to order))))
fun first(n: Int, of: Any?) = r("array_slice", mapOf("of" to of, "to" to n), default = emptyList<Any?>())
fun at(index: Int, of: Any?, default: Any? = None) = r("array_subscript", mapOf("index" to index, "of" to of), default)
fun choose(vararg branches: Pair<Any?, Any?>) = r("either", branches.map { (condition, value) -> mapOf("condition" to condition, "value" to value) })

/** A map built from computed fields: there is no object literal that computes its values, so it is a `map` into `{}`. */
fun obj(vararg fields: Pair<String, Any?>) = r("map", mapOf(
    "src" to emptyMap<String, Any?>(),
    "copy" to fields.map { (path, value) -> mapOf("value" to value, "to" to route(path)) },
))

/** The value at [path] inside a computed [value]. */
fun pluck(value: Any?, path: String, default: Any? = None) =
    r("map", mapOf("src" to value, "copy" to listOf(mapOf("value" to item(path), "to" to emptyList<Any?>()))), default)

/** Each element of [over] with [fields] added, computed with the element as `item`. */
fun annotate(over: Any?, vararg fields: Pair<String, Any?>) = r("array_map", mapOf(
    "over" to over,
    "into_self" to true,
    "copy" to fields.map { (path, value) -> mapOf("value" to value, "to" to route(path)) },
))

// JSON in and out.

private val json = Json { prettyPrint = true }

fun JsonElement.toTree(): Any? = when (this) {
    JsonNull -> null
    is JsonObject -> mapValues { it.value.toTree() }
    is JsonArray -> map { it.toTree() }
    is JsonPrimitive -> when {
        isString -> content
        booleanOrNull != null -> booleanOrNull
        longOrNull != null -> longOrNull!!.let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else it }
        else -> doubleOrNull
    }
}

fun Any?.toJson(): JsonElement = when (this) {
    null -> JsonNull
    is Map<*, *> -> JsonObject(entries.associate { (k, v) -> k.toString() to v.toJson() })
    is List<*> -> JsonArray(map { it.toJson() })
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    else -> JsonPrimitive(toString())
}

fun parse(text: String): Any? = json.parseToJsonElement(text).toTree()

fun Any?.pretty(): String = json.encodeToString(JsonElement.serializer(), toJson())
