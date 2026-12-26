package spellbook.reactive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import spellbook.Compute
import spellbook.Schema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class HttpTest {

    /** A client whose requests wait until the test answers them, and which counts what it was sent. */
    private class FakeHttp : Http {
        private val waiting = ArrayList<Pair<HttpRequest, CompletableDeferred<HttpResponse>>>()
        val sent = ArrayList<HttpRequest>()
        var cancelled = 0

        val inFlight: Int get() = waiting.size

        fun sent(url: String): Int = sent.count { it.url == url }

        override suspend fun send(request: HttpRequest): HttpResponse {
            sent += request
            val answer = CompletableDeferred<HttpResponse>()
            val entry = request to answer
            waiting += entry
            try {
                return answer.await()
            } catch (e: CancellationException) {
                if (!answer.isCompleted) cancelled++
                throw e
            } finally {
                waiting -= entry
            }
        }

        /** Answers the oldest request waiting for [url]. */
        fun respond(url: String, body: String = "{}", status: Int = 200, type: String? = "application/json") {
            answer(url).complete(HttpResponse(status, body, listOfNotNull(type?.let { HttpHeader("Content-Type", it) }), time = TIME))
        }

        fun fail(url: String, message: String) {
            answer(url).completeExceptionally(IllegalStateException(message))
        }

        private fun answer(url: String) = waiting.first { it.first.url == url }.second
    }

    /** A store of values at routes; a route that isn't set stays loading. */
    private class FakeStore : Source {
        private val values = MutableStateFlow<Map<Route, Any?>>(emptyMap())

        operator fun set(vararg route: Any, value: Any?) {
            values.value = values.value + (route.toList() to value)
        }

        override fun stream(route: Route): Flow<Any?> =
            values.filter { route in it }.map { it[route] }.distinctUntilChanged()
    }

    private fun returns(keyword: String, spec: Any?, default: Any? = null) =
        if (default == null) mapOf(Compute.RETURNS to mapOf(keyword to spec))
        else mapOf(Compute.RETURNS to mapOf(keyword to spec), Compute.DEFAULT to default)

    private fun from(vararg route: Any) = returns("from", route.toList())

    private fun get(url: Any?, vararg more: Pair<String, Any?>, default: Any? = null) =
        returns("http", mapOf("request" to mapOf("url" to url)) + more, default)

    private val http = FakeHttp()
    private val store = FakeStore()
    private val events = ArrayList<Pair<String, Map<String, Any?>>>()

    private fun TestScope.reactive(remotes: Route? = null, client: Http? = http) =
        Reactive(store, scope = backgroundScope, http = client, remotes = remotes, events = { name, context -> events += name to context })

    private fun TestScope.collecting(expression: Any?, reactive: Reactive = reactive()): MutableList<Computed> {
        val out = mutableListOf<Computed>()
        backgroundScope.launch { reactive.stream(expression).toList(out) }
        settle()
        return out
    }

    private fun TestScope.watching(expression: Any?, reactive: Reactive = reactive()): Job =
        backgroundScope.launch { reactive.stream(expression).collect {} }.also { settle() }

    // Long enough for any settle window to pass, in virtual time.
    private fun TestScope.settle() {
        advanceTimeBy(5_000)
        runCurrent()
    }

    private fun TestScope.then(block: () -> Unit) {
        block()
        settle()
    }

    private fun Computed.value(): Map<*, *> = assertIs<Map<*, *>>(assertIs<Computed.Value>(this).value)

    @Test
    fun `a request is loading until its response comes then is the response`() = runTest {
        val out = collecting(get("https://api.test/user"))
        assertIs<Computed.Loading>(out.single())
        then { http.respond("https://api.test/user", """{"name": "Ada", "tags": [1, 2.5, true, null]}""") }
        assertEquals(
            mapOf(
                "status" to 200,
                "url" to "https://api.test/user",
                "headers" to listOf(mapOf("name" to "Content-Type", "value" to "application/json")),
                "body" to mapOf("name" to "Ada", "tags" to listOf(1, 2.5, true, null)),
                "time" to TIME,
            ),
            out.last().value(),
        )
    }

    @Test
    fun `a body nested too deep is a bad JSON response rather than a crash`() = runTest {
        val out = collecting(get("https://api.test/deep"))
        then { http.respond("https://api.test/deep", "[".repeat(200_000)) }
        val error = assertIs<String>(out.last().value()["error"])
        assertTrue(error.startsWith("Bad JSON"), error)
        // Reactive carries on.
        val next = collecting(get("https://api.test/next"))
        then { http.respond("https://api.test/next", "[1]") }
        assertEquals(listOf(1), next.last().value()["body"])
    }

    @Test
    fun `a default shows while a request is in flight and when it fails`() = runTest {
        val out = collecting(get("https://api.test/a", default = "placeholder"))
        then { http.fail("https://api.test/a", "offline") }
        assertEquals<List<Computed>>(listOf(Computed.Value("placeholder")), out)
        val failed = assertIs<Computed.Failed>(collecting(get("https://api.test/b")).also { then { http.fail("https://api.test/b", "offline") } }.last())
        assertTrue("GET https://api.test/b failed: offline" in failed.exception.message, failed.exception.message)
    }

    @Test
    fun `a request read by many expressions is sent once`() = runTest {
        val reactive = reactive()
        val first = collecting(get("https://api.test/n"), reactive)
        val second = collecting(returns("array_filter", mapOf(
            "array" to (0 until 10).toList(),
            "predicate" to returns("exists", mapOf("value" to get("https://api.test/n"))),
        )), reactive)
        then { http.respond("https://api.test/n") }
        assertEquals(1, http.sent("https://api.test/n"))
        assertEquals(200, first.last().value()["status"])
        assertEquals(Computed.Value((0 until 10).toList()), second.last())
    }

    @Test
    fun `a request is sent again when it changes and the old one is dropped`() = runTest {
        store["id"] = "1"
        val out = collecting(returns("http", mapOf("request" to mapOf("url" to returns("either", listOf(
            mapOf("condition" to returns("comparison", mapOf("equal" to mapOf("first_operand" to from("id"), "second_operand" to "1"))), "value" to "https://api.test/1"),
            mapOf("value" to "https://api.test/2"),
        ))))))
        assertEquals(1, http.inFlight)
        then { store["id"] = "2" }
        assertEquals(listOf("https://api.test/1", "https://api.test/2"), http.sent.map { it.url })
        assertEquals(1, http.cancelled)
        then { http.respond("https://api.test/2", """{"id": 2}""") }
        assertEquals(mapOf("id" to 2), out.last().value()["body"])
    }

    @Test
    fun `a request is fetched again when its refresh value changes`() = runTest {
        store["pulled"] = 0
        val out = collecting(get("https://api.test/feed", "refresh" to from("pulled")))
        then { http.respond("https://api.test/feed", """{"n": 1}""") }
        assertEquals(mapOf("n" to 1), out.last().value()["body"])
        then { store["pulled"] = 1 }
        then { http.respond("https://api.test/feed", """{"n": 2}""") }
        assertEquals(2, http.sent("https://api.test/feed"))
        assertEquals(mapOf("n" to 2), out.last().value()["body"])
    }

    @Test
    fun `nothing is fetched or kept once no stream reads a request`() = runTest {
        val reactive = reactive()
        val job = watching(get("https://api.test/x"), reactive)
        assertEquals(1, http.inFlight)
        job.cancel()
        settle()
        assertEquals(0, http.inFlight)
        assertEquals(1, http.cancelled)
        // Read again, it is fetched again rather than remembered.
        watching(get("https://api.test/x"), reactive)
        assertEquals(2, http.sent("https://api.test/x"))
    }

    @Test
    fun `a status that isn't 2xx is still a response with an error`() = runTest {
        val out = collecting(get("https://api.test/missing"))
        then { http.respond("https://api.test/missing", """{"reason": "gone"}""", status = 404) }
        val response = out.last().value()
        assertEquals(404, response["status"])
        assertEquals("HTTP 404", response["error"])
        assertEquals(mapOf("reason" to "gone"), response["body"])
    }

    @Test
    fun `a body is parsed only when its content type is JSON`() = runTest {
        val text = collecting(get("https://api.test/text"))
        then { http.respond("https://api.test/text", """{"not": "parsed"}""", type = "text/plain") }
        assertEquals("""{"not": "parsed"}""", text.last().value()["body"])
        assertFalse("error" in text.last().value())

        val bad = collecting(get("https://api.test/bad"))
        then { http.respond("https://api.test/bad", "{oops", type = "application/problem+json; charset=utf-8") }
        assertEquals("{oops", bad.last().value()["body"])
        assertTrue((bad.last().value()["error"] as String).startsWith("Bad JSON"))
    }

    @Test
    fun `read json parses a body whatever its type says and read text never does`() = runTest {
        fun read(url: String, how: String) = returns("http", mapOf("request" to mapOf("url" to url, "read" to how)), null)
        val untyped = collecting(read("https://api.test/untyped", "json"))
        then { http.respond("https://api.test/untyped", """{"parsed": true}""", type = null) }
        assertEquals(mapOf("parsed" to true), untyped.last().value()["body"])

        val text = collecting(read("https://api.test/typed", "text"))
        then { http.respond("https://api.test/typed", """{"parsed": false}""") }
        assertEquals("""{"parsed": false}""", text.last().value()["body"])

        val plain = collecting(get("https://api.test/plain"))
        then { http.respond("https://api.test/plain", """{"a": 1}""", type = null) }
        assertEquals("""{"a": 1}""", plain.last().value()["body"], "auto reads a body without a type as text")
    }

    @Test
    fun `without an Http http fails and says why`() = runTest {
        val failed = assertIs<Computed.Failed>(collecting(get("https://api.test/x"), reactive(client = null)).last())
        assertTrue("No Http was given" in failed.exception.message, failed.exception.message)
        assertEquals(Computed.Value("offline"), collecting(get("https://api.test/x", default = "offline"), reactive(client = null)).last())
    }

    @Test
    fun `every field of the request is computed`() = runTest {
        store["token"] = "secret"
        collecting(returns("http", mapOf(
            "request" to returns("object", mapOf(
                "method" to "post",
                "url" to "https://api.test/items",
                "headers" to returns("list", listOf(returns("object", mapOf("name" to "Authorization", "value" to from("token"))))),
                "body" to returns("object", mapOf("name" to "Ada", "n" to 2.0)),
                "timeout" to 30,
                "cache" to mapOf("policy" to "no_store"),
            )),
        )))
        assertEquals(
            HttpRequest(
                "POST",
                "https://api.test/items",
                listOf(HttpHeader("Authorization", "secret"), HttpHeader("Content-Type", "application/json")),
                """{"name":"Ada","n":2}""",
                30.seconds,
                HttpCache.NoStore,
            ),
            http.sent.single(),
        )
    }

    @Test
    fun `placeholders in the url and headers and a text body are filled from the current element`() = runTest {
        val reactive = reactive()
        backgroundScope.launch {
            reactive.stream(
                returns("http", mapOf("request" to mapOf(
                    "url" to "https://api.test/search/{q}?page={page}",
                    "headers" to listOf(mapOf("name" to "X-Query", "value" to "{q}")),
                    "body" to "q={q}",
                ))),
                mapOf("q" to "a b/ü", "page" to 2.0),
            ).collect {}
        }
        settle()
        val sent = http.sent.single()
        assertEquals("https://api.test/search/a%20b%2F%C3%BC?page=2", sent.url)
        assertEquals(listOf(HttpHeader("X-Query", "a b/ü")), sent.headers)
        assertEquals("q=a b/ü", sent.body)

        val missing = mutableListOf<Computed>()
        backgroundScope.launch { reactive.stream(get("https://api.test/{nope}"), mapOf("q" to 1)).toList(missing) }
        settle()
        assertTrue("No nope in the current element" in assertIs<Computed.Failed>(missing.last()).exception.message)
    }

    @Test
    fun `a request with no response in its timeout fails`() = runTest {
        val out = collecting(returns("http", mapOf("request" to mapOf("url" to "https://api.test/slow", "timeout" to 2), "action" to "slow"), default = "late"))
        assertEquals(Computed.Value("late"), out.last())
        assertEquals(listOf("slow.request.started", "slow.request.failed"), events.map { it.first })
        assertTrue("No response within 2s" in events.last().second["error"].toString())
    }

    @Test
    fun `a request with an action emits when it starts and how it ends`() = runTest {
        val out = collecting(get("https://api.test/ok", "action" to "profile"))
        assertEquals(listOf("profile.request.started" to mapOf<String, Any?>("url" to "https://api.test/ok", "method" to "GET")), events)
        then { http.respond("https://api.test/ok") }
        val (name, context) = events.last()
        assertEquals("profile.request.succeeded", name)
        assertEquals(200, context["status"])
        assertTrue((context["duration"] as Long) >= 0)
        assertFalse("error" in context)
        // An event never changes what is computed.
        assertEquals(listOf(200), out.filterIsInstance<Computed.Value>().map { it.value()["status"] })
    }

    @Test
    fun `a failed request and a bad status and a dropped request each emit how they ended`() = runTest {
        watching(get("https://api.test/down", "action" to "a"))
        then { http.fail("https://api.test/down", "offline") }
        watching(get("https://api.test/404", "action" to "b"))
        then { http.respond("https://api.test/404", status = 404) }
        watching(get("https://api.test/dropped", "action" to "c")).cancel()
        settle()
        assertEquals(
            listOf("a.request.started", "a.request.failed", "b.request.started", "b.request.failed", "c.request.started", "c.request.cancelled"),
            events.map { it.first },
        )
        assertEquals("offline", events[1].second["error"])
        assertEquals(404, events[3].second["status"])
        assertEquals("HTTP 404", events[3].second["error"])
    }

    @Test
    fun `a request without an action emits nothing and a failing listener changes nothing`() = runTest {
        watching(get("https://api.test/quiet"))
        then { http.respond("https://api.test/quiet") }
        assertTrue(events.isEmpty())
        val throwing = Reactive(store, scope = backgroundScope, http = http, events = { _, _ -> throw IllegalStateException("listener") })
        val out = collecting(get("https://api.test/loud", "action" to "loud"), throwing)
        then { http.respond("https://api.test/loud") }
        assertEquals(200, out.last().value()["status"])
    }

    @Test
    fun `the vocabulary's schema includes http`() {
        val schema = Schema.of(Reactive(store).vocabulary).toString()
        assertTrue("http" in schema && "refresh" in schema && "only_if_cached" in schema)
    }

    @Test
    fun `a keyword named http is refused`() {
        kotlin.test.assertFailsWith<IllegalArgumentException> { Reactive(store, Compute.standard + ("http" to spellbook.Keyword { null })) }
    }

    // Remote routes.

    private val programme = mapOf(
        "route" to listOf("api", "programme", "{id}"),
        "data" to get("https://api.test/programmes/{id}"),
    )

    @Test
    fun `a remote route serves routes beneath it with what its pattern captured as item`() = runTest {
        store["remotes"] = listOf(programme)
        val out = collecting(from("api", "programme", "abc", "body", "title"), reactive(remotes = listOf("remotes")))
        assertIs<Computed.Loading>(out.single())
        then { http.respond("https://api.test/programmes/abc", """{"title": "Planet", "id": "abc"}""") }
        assertEquals(Computed.Value("Planet"), out.last())

        // The whole response, at the route that matched.
        val whole = collecting(from("api", "programme", "abc"), reactive(remotes = listOf("remotes")))
        then { http.respond("https://api.test/programmes/abc", """{"title": "Planet"}""") }
        assertEquals(200, whole.last().value()["status"])

        val missing = collecting(from("api", "programme", "abc", "body", "nope"), reactive(remotes = listOf("remotes")))
        then { http.respond("https://api.test/programmes/abc", """{"title": "Planet"}""") }
        assertTrue("Nothing at" in assertIs<Computed.Failed>(missing.last()).exception.message)
    }

    @Test
    fun `item reads the captured parameters and a remote route may reshape its response`() = runTest {
        store["remotes"] = listOf(mapOf(
            "route" to listOf("api", "{kind}", "{id}"),
            // The body of the response, with the kind it was asked for.
            "data" to returns("object", mapOf(
                "kind" to returns("item", listOf("kind")),
                "title" to returns("map", mapOf(
                    "src" to get("https://api.test/{kind}/{id}"),
                    "copy" to listOf(mapOf("value" to returns("item", listOf("body", "title")), "to" to emptyList<Any>())),
                )),
            )),
        ))
        val out = collecting(from("api", "episode", 7), reactive(remotes = listOf("remotes")))
        then { http.respond("https://api.test/episode/7", """{"title": "Pilot"}""") }
        assertEquals(Computed.Value(mapOf("kind" to "episode", "title" to "Pilot")), out.last())
    }

    @Test
    fun `a remote route is computed and fetched once for everything that reads it`() = runTest {
        store["remotes"] = listOf(programme)
        val reactive = reactive(remotes = listOf("remotes"))
        val title = collecting(from("api", "programme", "abc", "body", "title"), reactive)
        val both = collecting(returns("list", listOf(from("api", "programme", "abc", "status"), from("api", "programme", "xyz", "status"))), reactive)
        then {
            http.respond("https://api.test/programmes/abc", """{"title": "A"}""")
            http.respond("https://api.test/programmes/xyz", """{"title": "X"}""")
        }
        assertEquals(1, http.sent("https://api.test/programmes/abc"))
        assertEquals(1, http.sent("https://api.test/programmes/xyz"))
        assertEquals(Computed.Value("A"), title.last())
        assertEquals(Computed.Value(listOf(200, 200)), both.last())
    }

    @Test
    fun `a remote route computes again when its definition changes`() = runTest {
        store["remotes"] = listOf(programme)
        val out = collecting(from("api", "programme", "abc", "body"), reactive(remotes = listOf("remotes")))
        then { http.respond("https://api.test/programmes/abc", """{"v": 1}""") }
        assertEquals(Computed.Value(mapOf("v" to 1)), out.last())
        then { store["remotes"] = listOf(mapOf("route" to listOf("api", "programme", "{id}"), "data" to get("https://api.test/v2/programmes/{id}"))) }
        then { http.respond("https://api.test/v2/programmes/abc", """{"v": 2}""") }
        assertEquals(Computed.Value(mapOf("v" to 2)), out.last())
        // Without a definition, the route is the store's again.
        then { store["remotes"] = emptyList<Any>() }
        then { store["api", "programme", "abc", "body"] = "stored" }
        assertEquals(Computed.Value("stored"), out.last())
    }

    @Test
    fun `nothing is fetched or kept once no stream reads a remote route`() = runTest {
        store["remotes"] = listOf(programme)
        val reactive = reactive(remotes = listOf("remotes"))
        val job = watching(from("api", "programme", "abc", "body"), reactive)
        assertEquals(1, http.inFlight)
        job.cancel()
        settle()
        assertEquals(0, http.inFlight)
        assertEquals(1, http.cancelled)
        watching(from("api", "programme", "abc", "body"), reactive)
        assertEquals(2, http.sent("https://api.test/programmes/abc"))
    }

    @Test
    fun `routes no pattern matches read the store even when there are no definitions`() = runTest {
        store["remotes"] = listOf(programme)
        store["api", "programme"] = "the list"
        store["user"] = "Ada"
        assertEquals(Computed.Value("the list"), collecting(from("api", "programme"), reactive(remotes = listOf("remotes"))).last())
        assertEquals(Computed.Value("Ada"), collecting(from("user"), reactive(remotes = listOf("remotes"))).last())
        // A store that never delivers definitions has none, once the settle window passes.
        assertEquals(Computed.Value("Ada"), collecting(from("user"), reactive(remotes = listOf("nowhere"))).last())
        assertTrue(http.sent.isEmpty())
    }

    @Test
    fun `reads wait for the definitions before deciding where a route comes from`() = runTest {
        store["api", "programme", "abc"] = "stored"
        val out = mutableListOf<Computed>()
        backgroundScope.launch { reactive(remotes = listOf("remotes")).stream(from("api", "programme", "abc")).toList(out) }
        runCurrent()
        store["remotes"] = listOf(programme)
        settle()
        assertTrue(out.none { it == Computed.Value("stored") }, out.toString())
        assertEquals(1, http.sent("https://api.test/programmes/abc"))
    }

    @Test
    fun `the shortest matching route decides and then the first pattern`() = runTest {
        store["remotes"] = listOf(
            mapOf("route" to listOf("a", "{x}", "c"), "data" to "deep"),
            mapOf("route" to listOf("a", "b"), "data" to mapOf("c" to "shallow")),
            mapOf("route" to listOf("q", "{y}"), "data" to returns("item", listOf("y"))),
            mapOf("route" to listOf("q", "1"), "data" to "never"),
        )
        val reactive = reactive(remotes = listOf("remotes"))
        assertEquals(Computed.Value("shallow"), collecting(from("a", "b", "c"), reactive).last())
        assertEquals(Computed.Value("deep"), collecting(from("a", "z", "c"), reactive).last())
        assertEquals(Computed.Value("1"), collecting(from("q", "1"), reactive).last())
    }

    @Test
    fun `a cycle through remote routes fails and says where`() = runTest {
        store["remotes"] = listOf(
            mapOf("route" to listOf("x"), "data" to from("y")),
            mapOf("route" to listOf("y"), "data" to from("x")),
        )
        val failed = assertIs<Computed.Failed>(collecting(from("x"), reactive(remotes = listOf("remotes"))).last())
        assertTrue("Cycle: [x] → [y] → [x]" in failed.exception.message, failed.exception.message)
    }

    private companion object {
        val TIME = Instant.parse("2026-01-01T00:00:00Z")
    }

    @Test
    fun `a request with a random part is fetched once rather than again with every response`() = runTest {
        store["token"] = "a"
        val uuid = returns("string", mapOf("uuid" to emptyMap<String, Any?>()))
        val request = returns("http", mapOf("request" to mapOf(
            "url" to "https://api.test/id",
            "headers" to listOf(mapOf("name" to "X-Request-Id", "value" to uuid), mapOf("name" to "Authorization", "value" to from("token"))),
            "body" to returns("object", mapOf("at" to returns("date", mapOf("now" to emptyMap<String, Any?>())), "roll" to returns("math", mapOf("random" to mapOf("min" to 1, "max" to 1_000_000))))),
        )))
        val out = collecting(request)
        then { http.respond("https://api.test/id", "[1]") }
        assertEquals(listOf(1), out.last().value()["body"])
        assertEquals(1, http.sent("https://api.test/id"))
        assertEquals(0, http.inFlight)
        // Something else it reads changing sends it again, once, with its random parts drawn afresh.
        then { store["token"] = "b" }
        assertEquals(2, http.sent("https://api.test/id"))
        then { http.respond("https://api.test/id", "[2]") }
        assertEquals(listOf(2), out.last().value()["body"])
        assertEquals(2, http.sent("https://api.test/id"))
        val ids = http.sent.map { request -> request.headers.first { it.name == "X-Request-Id" }.value }
        assertTrue(ids[0] != ids[1])
    }

    @Test
    fun `random requests for different elements stay apart`() = runTest {
        val uuid = returns("string", mapOf("uuid" to emptyMap<String, Any?>()))
        val each = returns("http", mapOf("request" to mapOf("url" to "https://api.test/{id}", "headers" to listOf(mapOf("name" to "X-Request-Id", "value" to uuid)))))
        val out = collecting(returns("array_map", mapOf("over" to listOf(mapOf("id" to "a"), mapOf("id" to "b")), "copy" to listOf(mapOf("value" to each, "to" to emptyList<Any?>())))))
        then { http.respond("https://api.test/a", "1") }
        then { http.respond("https://api.test/b", "2") }
        assertEquals(listOf(1, 2), assertIs<List<*>>(assertIs<Computed.Value>(out.last()).value).map { (it as Map<*, *>)["body"] })
        assertEquals(1, http.sent("https://api.test/a"))
        assertEquals(1, http.sent("https://api.test/b"))
    }

    @Test
    fun `a line break in a header fails rather than adding headers`() = runTest {
        val reactive = reactive()
        val out = mutableListOf<Computed>()
        backgroundScope.launch {
            reactive.stream(
                get("https://api.test/h", "request" to mapOf("url" to "https://api.test/h", "headers" to listOf(mapOf("name" to "X-Name", "value" to "{name}"))), default = "refused"),
                mapOf("name" to "Ada\r\nX-Admin: true"),
            ).toList(out)
        }
        settle()
        assertEquals(Computed.Value("refused"), out.last())
        assertEquals(Computed.Value("refused"), collecting(get("https://api.test/h", "request" to mapOf("url" to "https://api.test/h", "headers" to listOf(mapOf("name" to "X-Name\nX-Admin", "value" to "1"))), default = "refused")).last())
        assertEquals(0, http.sent.size)
    }

    @Test
    fun `responses that come together compute what reads them once when coalesced`() = runTest {
        fun computes(name: String, coalesce: kotlin.time.Duration): Int {
            var computed = 0
            val counting = Compute.standard + ("tick" to spellbook.Keyword { computed++; 1 })
            val reactive = Reactive(store, keywords = counting, scope = backgroundScope, http = http, coalesce = coalesce)
            // Answered while they are still awaited, before any is given up as loading.
            val out = mutableListOf<Computed>()
            backgroundScope.launch { reactive.stream(returns("list", listOf(returns("tick", null)) + (0 until 20).map { get("https://api.test/$name/$it") })).toList(out) }
            runCurrent()
            val before = computed
            repeat(20) {
                http.respond("https://api.test/$name/$it")
                advanceTimeBy(1)
                runCurrent()
            }
            settle()
            assertEquals(21, assertIs<List<*>>(assertIs<Computed.Value>(out.last()).value).size)
            return computed - before
        }
        // As each comes, unless told to gather them: once for each response.
        assertEquals(20, computes("apart", kotlin.time.Duration.ZERO))
        assertEquals(1, computes("together", 50.seconds / 1000))
    }

    /** A stream of three requests and a route, read with coalescing, and how many times it has computed. */
    private class Coalescing(val computes: () -> Int, val out: List<Computed>)

    private fun TestScope.coalescing(name: String): Coalescing {
        var computed = 0
        val counting = Compute.standard + ("tick" to spellbook.Keyword { computed++; 1 })
        val reactive = Reactive(store, keywords = counting, scope = backgroundScope, http = http, coalesce = 50.seconds / 1000)
        store.set("x", value = 0)
        val out = mutableListOf<Computed>()
        val expression = returns("list", listOf(returns("tick", null), from("x")) + listOf("a", "b", "never").map { get("https://api.test/$name/$it", default = it) })
        backgroundScope.launch { reactive.stream(expression).toList(out) }
        runCurrent()
        return Coalescing({ computed }, out)
    }

    @Test
    fun `coalescing waits no longer than it is told to for responses that don't come`() = runTest {
        val stream = coalescing("wait")
        val before = stream.computes()
        http.respond("https://api.test/wait/a")
        advanceTimeBy(10)
        runCurrent()
        http.respond("https://api.test/wait/b")
        advanceTimeBy(39)
        runCurrent()
        assertEquals(before, stream.computes())
        advanceTimeBy(2)
        runCurrent()
        assertEquals(before + 1, stream.computes())
    }

    @Test
    fun `coalescing never holds up a change in the store`() = runTest {
        val stream = coalescing("store")
        val before = stream.computes()
        http.respond("https://api.test/store/a")
        advanceTimeBy(1)
        runCurrent()
        assertEquals(before, stream.computes())
        store.set("x", value = 1)
        runCurrent()
        // Computed at once, with the response that had come.
        assertEquals(before + 1, stream.computes())
        settle()
        val value = assertIs<List<*>>(assertIs<Computed.Value>(stream.out.last()).value)
        assertEquals(1, value[1])
        assertEquals(200, assertIs<Map<*, *>>(value[2])["status"])
    }

    @Test
    fun `coalescing doesn't wait for a request given up as loading`() = runTest {
        val stream = coalescing("hung")
        settle()
        val before = stream.computes()
        http.respond("https://api.test/hung/a")
        runCurrent()
        assertEquals(before + 1, stream.computes())
        http.respond("https://api.test/hung/b")
        runCurrent()
        assertEquals(before + 2, stream.computes())
        assertEquals(200, assertIs<Map<*, *>>(assertIs<List<*>>(assertIs<Computed.Value>(stream.out.last()).value)[3])["status"])
    }
}
