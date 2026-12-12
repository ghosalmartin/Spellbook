package spellbook.reactive

import spellbook.Context
import spellbook.Field
import spellbook.Shape
import spellbook.Signature
import spellbook.jsonEquals
import spellbook.jsonHash
import spellbook.optional
import spellbook.required
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * How `http` reaches the network: the app's own client, so that Spellbook depends on none. [send] returns whatever
 * response comes back, whatever its status, and throws only when there is none: no connection, a timeout, a
 * cancelled call. Reactive calls it once for each distinct request while anything reads it, in its scope, and cancels
 * it when nothing reads it any more.
 *
 * ```kotlin
 * val http = Http { request ->
 *     val response = client.request(request.url) {
 *         method = HttpMethod.parse(request.method)
 *         request.headers.forEach { header(it.name, it.value) }
 *         request.body?.let { setBody(it) }
 *     }
 *     HttpResponse(response.status.value, response.bodyAsText(), response.headers.flattenEntries().map { (n, v) -> HttpHeader(n, v) })
 * }
 * ```
 */
public fun interface Http {
    public suspend fun send(request: HttpRequest): HttpResponse
}

/** A header of a request or response. */
public data class HttpHeader(val name: String, val value: String)

/**
 * A request as content computed it. A [body] that content gave as JSON rather than text is written as JSON, with a
 * `Content-Type: application/json` header unless content gave one. [timeout] is for the client to apply; Reactive
 * gives up on its own once it passes too.
 */
public data class HttpRequest(
    val method: String,
    val url: String,
    val headers: List<HttpHeader> = emptyList(),
    val body: String? = null,
    val timeout: Duration? = null,
    val cache: HttpCache = HttpCache.Default,
    val read: HttpRead = HttpRead.Auto,
)

/** How to read a response's body: as JSON when its Content-Type says so, always as JSON, or always as text. */
public enum class HttpRead(public val json: String) {
    Auto("auto"),
    Json("json"),
    Text("text"),
    ;

    internal companion object {
        fun of(name: String): HttpRead? = entries.firstOrNull { it.json == name }
    }
}

/**
 * How the client may use its cache, named as the Fetch standard names them, for the client to map onto its own:
 * `default`, `no_store`, `reload`, `no_cache`, `force_cache` and `only_if_cached`.
 */
public enum class HttpCache(public val json: String) {
    /** Use the cache as HTTP says. */
    Default("default"),

    /** Neither read nor write the cache. */
    NoStore("no_store"),

    /** Fetch afresh, and cache what comes back. */
    Reload("reload"),

    /** Check with the server before using what is cached. */
    NoCache("no_cache"),

    /** Use what is cached, however old, or fetch. */
    ForceCache("force_cache"),

    /** Use only what is cached. */
    OnlyIfCached("only_if_cached");

    public companion object {
        public fun of(json: String): HttpCache? = entries.firstOrNull { it.json == json }
    }
}

/**
 * A response. [body] is its text: `http` parses it when the content type is JSON. [url] is where it came from, after
 * redirects, if not the request's. [time] is when it was fetched.
 */
public data class HttpResponse(
    val status: Int,
    val body: String,
    val headers: List<HttpHeader> = emptyList(),
    val url: String? = null,
    val time: Instant = Clock.System.now(),
)

/**
 * A request as `http` fetches it: requests that are equal, with the same `action` and `refresh`, are one fetch.
 * [refresh] compares as JSON.
 */
internal class Fetching(val request: HttpRequest, val action: String?, val refresh: Any?) {
    override fun equals(other: Any?): Boolean =
        other is Fetching && request == other.request && action == other.action && jsonEquals(refresh, other.refresh)

    override fun hashCode(): Int = (request.hashCode() * 31 + action.hashCode()) * 31 + jsonHash(refresh)

    override fun toString(): String = "${request.method} ${request.url}"
}

internal object HttpSpec {

    private val header = Shape.Fields(
        required("name", Shape.Text, "The header's name."),
        required("value", Shape.Text, "Its value. `{name}` placeholders are filled from the current element. A line break fails."),
    )

    private val fields: List<Field> = listOf(
        required(
            "request",
            Shape.Fields(
                optional("method", Shape.Text, "The method; GET if absent."),
                required("url", Shape.Text, "The URL. `{name}` placeholders are filled, percent-encoded, from the current element."),
                optional("headers", Shape.ListOf(header), "The headers."),
                optional("body", Shape.Anything, "The body: text as it is, with `{name}` placeholders filled from the current element, or any other value as JSON."),
                optional("timeout", Shape.Number, "Seconds to wait for a response before failing."),
                optional(
                    "cache",
                    Shape.Fields(required("policy", Shape.Choice(HttpCache.entries.map { it.json }), "How the client may use its cache, as the Fetch standard names it.")),
                    "How the client may use its cache.",
                ),
                optional("read", Shape.Choice(HttpRead.entries.map { it.json }), "How to read the response's body: `auto`, as JSON when its Content-Type says it is; `json`, as JSON whatever it says, for servers that don't say; or `text`, as it is. Auto if absent."),
            ),
            "What to send.",
        ),
        optional("action", Shape.Text, "A tag for the events the request emits: `<action>.request.started`, then `succeeded`, `failed` or `cancelled`."),
        optional("refresh", Shape.Anything, "Any value: when it changes, the request is fetched again."),
    )

    val signature = Signature(
        "The response to an HTTP request, as {status, url, headers, body, time, error?}: the body parsed when it is JSON, and error present when the status isn't 2xx. Loading while it is fetched; failing if no response comes. Fetched once while anything reads the same request, and again when it changes.",
        Shape.Fields(fields),
    )

    /** What [spec] asks to fetch, with placeholders filled from the current element. */
    fun Context.fetching(spec: Any?): Fetching {
        val request = field(spec, "request") { value ->
            val request = map(value)
            val method = if (request.has("method")) string(request, "method").uppercase() else "GET"
            val url = field(request, "url") { with(Placeholders) { fill(string(it), "url", encode = true) } }
            val headers = if (request.has("headers")) list(request, "headers") { header(it) } else emptyList()
            var body: String? = null
            var json = false
            if (request.has("body")) {
                field(request, "body") {
                    when (val content = value(it)) {
                        is String -> body = with(Placeholders) { fill(content, "body", encode = false) }
                        else -> {
                            body = try { Json.write(content) } catch (e: IllegalArgumentException) { fail("Can't send ${e.message}") }
                            json = true
                        }
                    }
                }
            }
            val timeout = if (request.has("timeout")) double(request, "timeout").also { if (it <= 0) fail("Expected a timeout above 0 but got $it") }.seconds else null
            val cache = if (request.has("cache")) {
                field(request, "cache") { cache ->
                    field(map(cache), "policy") { policy ->
                        string(policy).let { HttpCache.of(it) ?: fail("Expected one of ${HttpCache.entries.map { c -> c.json }} but got \"$it\"") }
                    }
                }
            } else HttpCache.Default
            val read = if (request.has("read")) field(request, "read") { string(it).let { name -> HttpRead.of(name) ?: fail("Expected one of ${HttpRead.entries.map { r -> r.json }} but got \"$name\"") } } else HttpRead.Auto
            val withType = if (json && headers.none { it.name.equals(CONTENT_TYPE, ignoreCase = true) }) headers + HttpHeader("Content-Type", "application/json") else headers
            HttpRequest(method, url, withType, body, timeout, cache, read)
        }
        val action = if (spec.has("action")) string(spec, "action") else null
        val refresh = if (spec.has("refresh")) value(spec, "refresh") else null
        return Fetching(request, action, refresh)
    }

    const val CONTENT_TYPE = "Content-Type"

    /**
     * A header of a request or socket, its value's placeholders filled from the current element. A line break in its
     * name or value fails: sent as it is, it would end the header and let content, or a value from the element, add
     * headers of its own.
     */
    fun Context.header(spec: Any?): HttpHeader {
        val fields = map(spec)
        val name = field(fields, "name") { string(it).also { name -> if (name.isEmpty() || name.any { c -> c == '\r' || c == '\n' || c == ':' }) fail { "Expected a header name without a line break or a colon but got ${name.take(40)}" } } }
        val value = field(fields, "value") {
            with(Placeholders) { fill(string(it), "value", encode = false) }.also { value -> if (value.any { c -> c == '\r' || c == '\n' }) fail("Expected a header value without a line break") }
        }
        return HttpHeader(name, value)
    }

    /** What `http` computes to for [response]: `error` is there only when something is wrong. */
    fun value(request: HttpRequest, response: HttpResponse): Map<String, Any?> {
        var error: String? = if (response.status in 200..299) null else "HTTP ${response.status}"
        val type = response.headers.firstOrNull { it.name.equals(CONTENT_TYPE, ignoreCase = true) }?.value
        val json = when (request.read) {
            HttpRead.Json -> true
            HttpRead.Text -> false
            HttpRead.Auto -> type != null && "json" in type.lowercase()
        }
        val body: Any? = if (json) {
            if (response.body.isBlank()) null
            else try {
                Json.read(response.body)
            } catch (e: IllegalArgumentException) {
                if (error == null) error = "Bad JSON: ${e.message}"
                response.body
            }
        } else response.body
        return buildMap {
            put("status", response.status)
            put("url", response.url ?: request.url)
            put("headers", response.headers.map { mapOf("name" to it.name, "value" to it.value) })
            put("body", body)
            put("time", response.time)
            if (error != null) put("error", error)
        }
    }
}

/** `{name}` in text that `http` and `socket` send, filled from the current element: Spellbook has no concatenation. */
internal object Placeholders {

    /**
     * [text] with each `{name}` filled from the current element, when it is a map; percent-encoded if [encode]. A
     * name the element doesn't have fails, rather than send a request nobody meant.
     */
    fun Context.fill(text: String, field: String, encode: Boolean): String {
        if (!hasElement || '{' !in text) return text
        val element = element as? Map<*, *> ?: return text
        return placeholder.replace(text) { match ->
            val name = match.groupValues[1]
            if (name !in element) fail("No $name in the current element for {$name} in $field")
            val value = when (val v = element[name]) {
                is Double -> if (v % 1.0 == 0.0 && v >= Long.MIN_VALUE.toDouble() && v < Long.MAX_VALUE.toDouble()) v.toLong().toString() else v.toString()
                is Float -> v.toDouble().let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }
                is String, is Number, is Boolean -> v.toString()
                else -> fail("Expected {$name} in $field to be text or a number but got ${if (v == null) "null" else v::class.simpleName}")
            }
            if (encode) percentEncoded(value) else value
        }
    }

    private val placeholder = Regex("""\{([A-Za-z_][A-Za-z0-9_]*)\}""")

    /** Everything but the characters a URL never needs to escape. */
    private fun percentEncoded(text: String): String = buildString {
        for (byte in text.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            if (c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code) append(c.toChar())
            else append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
        }
    }

    private const val HEX = "0123456789ABCDEF"
}
