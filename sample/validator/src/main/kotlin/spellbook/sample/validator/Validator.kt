package spellbook.sample.validator

import com.fasterxml.jackson.databind.ObjectMapper
import com.networknt.schema.InputFormat
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SchemaValidatorsConfig
import com.networknt.schema.SpecVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import spellbook.Compute
import spellbook.Schema
import spellbook.reactive.Reactive
import spellbook.reactive.Source

/** A problem, at a JSON [path] in a [file]. */
data class Problem(val file: String, val path: String, val message: String) {
    override fun toString() = "$file $path: $message"
}

/**
 * Checks content, a set of files each holding the value for a route, against the [lexicon] and Spellbook's schema:
 *
 * - each file's route is one the lexicon's `store` knows;
 * - every expression names a known keyword with a spec of the right shape;
 * - every route read with `from` or written with `set` is one the store knows, as far as its keys are written out;
 * - every component's type is a primitive or has a template, for some platform; a primitive takes only the values
 *   the lexicon gives it, of the kinds it says.
 *
 * Templates' own values aren't checked: they are whatever the template reads.
 */
class Validator(private val lexicon: Lexicon) {

    private val store = lexicon.find("sample.store") ?: error("The lexicon has no sample.store")
    private val primitives = lexicon.find("sample.primitive")?.let { lexicon.children(it) - "common" } ?: emptyMap()
    private fun kind(name: String) = lexicon.find("sample.type.$name") ?: error("The lexicon has no sample.type.$name")
    private val list = kind("list")
    private val keyed = kind("keyed")
    private val templates = kind("templates")
    private val choice = kind("choice")
    private val schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
        .getSchema(Schema.json(vocabulary()), InputFormat.JSON, SchemaValidatorsConfig.builder().build())

    /** Checks [files], route to JSON text, with the templates in [alongside] counted as there too, as pushes are applied over content. */
    fun check(files: Map<String, String>, alongside: Map<String, String> = emptyMap()): List<Problem> {
        val values = files.mapValues { (name, text) -> runCatching { mapper.readValue(text, Any::class.java) }.getOrElse { return listOf(Problem(name, "$", "Not JSON: ${it.message}")) } }
        val defined = (alongside.keys + files.filter { values[it.key] != null }.keys)
            .filter { it.startsWith("ux.") && it.count { c -> c == '.' } == 2 }.map { it.substringAfterLast('.') }.toSet()
        val problems = ArrayList<Problem>()
        for ((route, text) in files) {
            val file = "$route.json"
            fun report(path: String, message: String) { problems += Problem(file, path, message) }
            if (!knows(route.split('.').map { it.toIntOrNull() ?: it })) report("$", "No route $route in the lexicon's store")
            for (message in schema.validate(text, InputFormat.JSON)) report(message.instanceLocation.toString(), message.message)
            Walk(defined, ::report).value(values[route], "$")
        }
        return problems
    }

    private inner class Walk(val defined: Set<String>, val report: (String, String) -> Unit) {
        fun value(v: Any?, path: String) {
            when (v) {
                is List<*> -> v.forEachIndexed { i, e -> value(e, "$path[$i]") }
                is Map<*, *> -> map(v, path)
            }
        }

        private fun map(m: Map<*, *>, path: String) {
            val returns = m[Compute.RETURNS] as? Map<*, *>
            if (returns != null) {
                (returns["from"] as? List<*>)?.let { route(it, "$path.{returns}.from", "read") }
                // A component built by copying "type" into a map.
                for (keyword in listOf("array_map", "map")) {
                    val copies = ((returns[keyword] as? Map<*, *>)?.get("copy") as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
                    copies.forEachIndexed { i, copy ->
                        val type = copy["value"]
                        if (copy["to"] == listOf("type") && type is String) type(type, "$path.{returns}.$keyword.copy[$i].value")
                    }
                }
            } else {
                if ("set" in m && "to" in m) when (val target = m["set"]) {
                    is String -> route(target.split('.').map { it.toIntOrNull() ?: it }, "$path.set", "written")
                    is List<*> -> route(target, "$path.set", "written")
                    is Map<*, *> -> ((target[Compute.RETURNS] as? Map<*, *>)?.get("list") as? List<*>)?.let { route(it, "$path.set", "written") }
                }
                (m["type"] as? String)?.let { component(it, m, path) }
            }
            for ((k, child) in m) value(child, "$path.$k")
        }

        private fun route(keys: List<*>, path: String, how: String) {
            if (!knows(keys)) report(path, "No route ${keys.joinToString(".") { if (it is Map<*, *>) "*" else it.toString() }} in the lexicon's store, $how here")
        }

        private fun type(type: String, path: String): Boolean {
            if (type in primitives || type in defined) return true
            report(path, "No component \"$type\": neither a primitive nor a template at ux.<platform>.$type")
            return false
        }

        private fun component(type: String, node: Map<*, *>, path: String) {
            if (!type(type, "$path.type")) return
            val primitive = primitives[type] ?: return
            val allowed = lexicon.children(primitive)
            for ((key, v) in node) {
                val lemma = allowed[key] ?: run { report("$path.$key", "\"$type\" takes no \"$key\"; it takes ${allowed.keys.sorted().joinToString()}"); null } ?: continue
                if (!accepts(lemma, v)) report("$path.$key", "Not a ${lexicon.types(lemma).joinToString(" or ") { it.name }}: ${short(v)}")
            }
            (node["each"] as? String)?.let { type(it, "$path.each") }
        }
    }

    /** Whether the store knows [keys], an expression among them standing for any key. */
    private fun knows(keys: List<*>): Boolean {
        var lemma = store
        var indexed = false
        for (key in keys) {
            val any = key is Map<*, *>
            when {
                lexicon.isA(lemma, templates) -> return true
                (lexicon.isA(lemma, list) || lexicon.isA(lemma, keyed)) && !indexed -> {
                    if (lexicon.isA(lemma, list) && !(any || key is Int)) return false
                    indexed = true
                }
                any -> return true
                else -> {
                    lemma = lexicon.children(lemma)[key.toString()] ?: return false
                    indexed = false
                }
            }
        }
        return true
    }

    /** Whether literal [v] fits [lemma]: expressions and nulls always do, being known only when computed. */
    private fun accepts(lemma: Lexicon.Lemma, v: Any?, skipList: Boolean = false): Boolean {
        if (v == null || (v is Map<*, *> && Compute.RETURNS in v)) return true
        val types = lexicon.types(lemma)
        if (!skipList && types.any { lexicon.isA(it, list) }) return v is List<*> && v.all { accepts(lemma, it, skipList = true) }
        val options = ArrayList<Boolean>()
        for (type in types) {
            if (type == list) continue
            if (type == choice) { options += v is String && v in lemma.own.keys; continue }
            options += basic(type.name, v) ?: accepts(type, v)
        }
        val own = lemma.own
        if (own.isNotEmpty() && types.none { it == choice }) options += v is Map<*, *> && v.all { (k, e) -> own[k]?.let { accepts(it, e) } == true }
        return options.isEmpty() || options.any { it }
    }

    private fun basic(kind: String, v: Any?): Boolean? = when (kind) {
        "anything" -> true
        "boolean" -> v is Boolean
        "number" -> v is Number
        "text" -> v is String
        "colour" -> v is String && v.matches(Regex("#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})"))
        "route" -> v is String || v is List<*>
        "component" -> v is Map<*, *> && "type" in v
        "components" -> v is Map<*, *> || v is List<*>
        "action" -> action(v)
        else -> null
    }

    private fun action(v: Any?): Boolean = when (v) {
        is List<*> -> v.all { action(it) }
        is Map<*, *> -> (v["do"] as? List<*>)?.let { action(it) } ?: listOf("set", "push", "back", "tab", "track").any { it in v }
        else -> false
    }

    private fun short(v: Any?) = v.toString().let { if (it.length > 60) it.take(60) + "…" else it }

    companion object {
        private val mapper = ObjectMapper()

        /** The keywords content may use: Spellbook's, and the store's `from`, as [Reactive] gives them. */
        private fun vocabulary(): Map<String, spellbook.Keyword> {
            val scope = CoroutineScope(Job())
            try {
                return Reactive(Source { emptyFlow() }, scope = scope).vocabulary
            } finally {
                scope.cancel()
            }
        }
    }
}
