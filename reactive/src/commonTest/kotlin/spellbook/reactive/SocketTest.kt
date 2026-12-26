package spellbook.reactive

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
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

@OptIn(ExperimentalCoroutinesApi::class)
class SocketTest {

    /** A client whose sockets deliver what the test says, and which keeps every connection it opened. */
    private class FakeSockets : Sockets {
        val connections = ArrayList<FakeConnection>()
        var refusing: String? = null
        var attempts = 0

        val open: List<FakeConnection> get() = connections.filter { !it.closed }

        override suspend fun connect(request: SocketRequest): SocketConnection {
            attempts++
            refusing?.let { throw IllegalStateException(it) }
            return FakeConnection(request).also { connections += it }
        }
    }

    private class FakeConnection(val request: SocketRequest) : SocketConnection {
        private val messages = Channel<String>(Channel.UNLIMITED)
        val sent = ArrayList<String>()
        var closed = false
        var failing: String? = null

        override val incoming: Flow<String> = messages.receiveAsFlow()

        override suspend fun send(text: String) {
            if (text == failing) throw IllegalStateException("Can't send $text")
            sent += text
        }

        override fun close() {
            closed = true
            messages.close()
        }

        fun receive(text: String) {
            messages.trySend(text)
        }

        /** The server closes it. */
        fun end() {
            closed = true
            messages.close()
        }

        fun fail(message: String) {
            closed = true
            messages.close(IllegalStateException(message))
        }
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

    private fun socket(url: Any?, vararg more: Pair<String, Any?>, default: Any? = null) =
        returns("socket", mapOf("url" to url) + more, default)

    private val sockets = FakeSockets()
    private val store = FakeStore()
    private val events = ArrayList<Pair<String, Map<String, Any?>>>()

    private fun TestScope.reactive(remotes: Route? = null, client: Sockets? = sockets) =
        Reactive(store, scope = backgroundScope, sockets = client, remotes = remotes, events = { name, context -> events += name to context })

    private fun TestScope.collecting(expression: Any?, reactive: Reactive = reactive()): MutableList<Computed> {
        val out = mutableListOf<Computed>()
        backgroundScope.launch { reactive.stream(expression).toList(out) }
        settle()
        return out
    }

    private fun TestScope.watching(expression: Any?, reactive: Reactive = reactive()): Job =
        backgroundScope.launch { reactive.stream(expression).collect {} }.also { settle() }

    // Long enough for any settle window to pass, in virtual time, but not for a socket to reconnect.
    private fun TestScope.settle() {
        advanceTimeBy(500)
        runCurrent()
    }

    private fun TestScope.then(block: () -> Unit) {
        block()
        settle()
    }

    private val connection get() = sockets.open.single()

    @Test
    fun `a socket is loading until its first message then is the latest`() = runTest {
        val out = collecting(socket("wss://live.test/score"))
        assertIs<Computed.Loading>(out.single())
        then { connection.receive("""{"home": 1, "away": 0}""") }
        assertEquals(Computed.Value(mapOf("home" to 1, "away" to 0)), out.last())
        then { connection.receive("goal!") }
        assertEquals(Computed.Value("goal!"), out.last())
    }

    @Test
    fun `every message computes again what reads it`() = runTest {
        val out = collecting(returns("comparison", mapOf("greater" to mapOf("first_operand" to socket("wss://live.test/n"), "second_operand" to 2))))
        then { connection.receive("1") }
        then { connection.receive("3") }
        then { connection.receive("2") }
        assertEquals<List<Computed>>(listOf(Computed.Value(false), Computed.Value(true), Computed.Value(false)), out.filterIsInstance<Computed.Value>())
    }

    @Test
    fun `accumulate keeps the latest messages oldest first`() = runTest {
        val out = collecting(socket("wss://live.test/chat", "accumulate" to 2))
        then { connection.receive("a") }
        assertEquals(Computed.Value(listOf("a")), out.last())
        then { connection.receive("b"); connection.receive("c") }
        assertEquals(Computed.Value(listOf("b", "c")), out.last())
    }

    @Test
    fun `a socket read by many expressions is opened once`() = runTest {
        val reactive = reactive()
        val first = collecting(socket("wss://live.test/x"), reactive)
        val second = collecting(returns("list", listOf(socket("wss://live.test/x"), socket("wss://live.test/x"))), reactive)
        then { connection.receive("1") }
        assertEquals(1, sockets.connections.size)
        assertEquals(Computed.Value(1), first.last())
        assertEquals(Computed.Value(listOf(1, 1)), second.last())
    }

    @Test
    fun `what readers send is sent on opening and again when it changes`() = runTest {
        store["team"] = "red"
        val reactive = reactive()
        watching(socket("wss://live.test/feed", "send" to returns("object", mapOf("subscribe" to from("team")))), reactive)
        assertEquals(listOf("""{"subscribe":"red"}"""), connection.sent)
        then { store["team"] = "blue" }
        assertEquals(listOf("""{"subscribe":"red"}""", """{"subscribe":"blue"}"""), connection.sent)
        // Another reader's messages are sent too, on the same socket; a list is a message for each element.
        watching(socket("wss://live.test/feed", "send" to listOf("hello", mapOf("subscribe" to "blue"))), reactive)
        assertEquals(listOf("""{"subscribe":"red"}""", """{"subscribe":"blue"}""", "hello"), connection.sent)
        assertEquals(1, sockets.connections.size)
    }

    @Test
    fun `a socket that fails fails what reads it and reconnects with backoff`() = runTest {
        val out = collecting(socket("wss://live.test/s", "send" to "subscribe", "action" to "live", default = "offline"))
        then { connection.receive("1") }
        assertEquals(Computed.Value(1), out.last())
        then { connection.fail("reset") }
        assertEquals(Computed.Value("offline"), out.last())
        assertTrue(sockets.open.isEmpty())
        advanceTimeBy(1_000)
        runCurrent()
        // Open again, and subscribed again.
        assertEquals(listOf("subscribe"), connection.sent)
        then { connection.receive("2") }
        assertEquals(Computed.Value(2), out.last())
        assertEquals(
            listOf("live.socket.opened", "live.socket.message", "live.socket.failed", "live.socket.reconnecting", "live.socket.opened", "live.socket.message"),
            events.map { it.first },
        )
        assertEquals("reset", events[2].second["error"])
        // A second, less up to half of it at random, so that clients dropped together don't all come back together.
        assertTrue(events[3].second["delay"] as Long in 500L..1000L, "${events[3].second["delay"]}")
    }

    @Test
    fun `a socket that can't open tries again later and later`() = runTest {
        sockets.refusing = "refused"
        val out = collecting(socket("wss://live.test/down", default = "offline"))
        assertEquals(Computed.Value("offline"), out.last())
        advanceTimeBy(1_000 + 2_000 + 4_000)
        runCurrent()
        assertEquals(4, sockets.attempts)
        sockets.refusing = null
        advanceTimeBy(8_000)
        runCurrent()
        then { connection.receive("up") }
        assertEquals(Computed.Value("up"), out.last())
    }

    @Test
    fun `a socket the server closes fails and opens again`() = runTest {
        val out = collecting(socket("wss://live.test/c", "action" to "c"))
        then { connection.receive("1") }
        then { connection.end() }
        assertTrue("closed" in assertIs<Computed.Failed>(out.last()).exception.message)
        assertEquals("c.socket.closed", events.first { it.first.endsWith("closed") }.first)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, sockets.open.size)
    }

    @Test
    fun `not connected closes sockets keeping their value and connected opens them again at once`() = runTest {
        val reactive = reactive()
        val out = collecting(socket("wss://live.test/away", "action" to "away"), reactive)
        then { connection.receive("1") }
        val first = connection
        then { reactive.connected = false }
        assertTrue(first.closed)
        assertEquals(0, sockets.open.size)
        assertEquals(Computed.Value(1), out.last(), "the latest value stays while paused")
        assertTrue("away.socket.paused" in events.map { it.first })
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, sockets.attempts, "nor does it try again while not connected")
        then { reactive.connected = true }
        assertEquals(2, sockets.attempts, "it opens again at once, without waiting out a backoff")
        then { connection.receive("2") }
        assertEquals(Computed.Value(2), out.last())
    }

    @Test
    fun `a socket is closed once nothing reads it`() = runTest {
        val job = watching(socket("wss://live.test/bye", "action" to "bye"))
        val opened = connection
        job.cancel()
        settle()
        assertTrue(opened.closed)
        assertEquals(listOf("bye.socket.opened", "bye.socket.closed"), events.map { it.first })
        // Nor does it reconnect.
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, sockets.attempts)
    }

    @Test
    fun `send sends on the sockets to a url that expressions read`() = runTest {
        val reactive = reactive()
        watching(socket("wss://live.test/room"), reactive)
        val sent = backgroundScope.async { reactive.send("wss://live.test/room", mapOf("say" to "hi")) }
        runCurrent()
        assertTrue(sent.await())
        assertEquals(listOf("""{"say":"hi"}"""), connection.sent)
        val nowhere = backgroundScope.async { reactive.send("wss://live.test/nowhere", "hi") }
        runCurrent()
        assertFalse(nowhere.await())
    }

    @Test
    fun `the socket is computed from its spec with placeholders from the current element`() = runTest {
        store["token"] = "secret"
        val reactive = reactive()
        backgroundScope.launch {
            reactive.stream(
                socket(
                    "wss://live.test/match/{id}",
                    "headers" to listOf(mapOf("name" to "Authorization", "value" to from("token"))),
                    "protocols" to listOf("v1"),
                ),
                mapOf("id" to "a b"),
            ).collect {}
        }
        settle()
        assertEquals(SocketRequest("wss://live.test/match/a%20b", listOf(HttpHeader("Authorization", "secret")), listOf("v1")), connection.request)
    }

    @Test
    fun `without Sockets socket fails and says why`() = runTest {
        val failed = assertIs<Computed.Failed>(collecting(socket("wss://live.test/x"), reactive(client = null)).last())
        assertTrue("No Sockets was given" in failed.exception.message, failed.exception.message)
    }

    @Test
    fun `a remote route can be live`() = runTest {
        store["remotes"] = listOf(mapOf(
            "route" to listOf("api", "match", "{id}"),
            "data" to socket("wss://live.test/match/{id}", "send" to returns("object", mapOf("watch" to returns("item", listOf("id"))))),
        ))
        val reactive = reactive(remotes = listOf("remotes"))
        val home = collecting(from("api", "match", "m1", "home"), reactive)
        val away = collecting(from("api", "match", "m1", "away"), reactive)
        assertEquals(listOf("""{"watch":"m1"}"""), connection.sent)
        then { connection.receive("""{"home": 0, "away": 0}""") }
        then { connection.receive("""{"home": 1, "away": 0}""") }
        assertEquals(listOf(0, 1), home.filterIsInstance<Computed.Value>().map { it.value })
        assertEquals(listOf(0), away.filterIsInstance<Computed.Value>().map { it.value })
        assertEquals(1, sockets.connections.size)
    }

    @Test
    fun `the vocabulary's schema includes socket`() {
        val schema = Schema.of(Reactive(store).vocabulary).toString()
        assertTrue("socket" in schema && "accumulate" in schema)
    }

    @Test
    fun `connected opens a socket at once even while it waits out a backoff`() = runTest {
        sockets.refusing = "refused"
        val reactive = reactive()
        watching(socket("wss://live.test/later", default = "offline"), reactive)
        // Refused again and again, until it waits several seconds between tries.
        advanceTimeBy(1_000 + 2_000 + 4_000)
        runCurrent()
        val attempts = sockets.attempts
        sockets.refusing = null
        then { reactive.connected = false }
        then { reactive.connected = true }
        assertEquals(attempts + 1, sockets.attempts, "it opens at once, without waiting out the backoff")
        assertEquals(1, sockets.open.size)
    }

    @Test
    fun `a socket the server closes at once without a message backs off rather than reopening every second`() = runTest {
        val out = collecting(socket("wss://live.test/flaky", "action" to "flaky", default = "offline"))
        repeat(4) {
            connection.end()
            // Long enough for any backoff up to eight seconds.
            advanceTimeBy(8_000)
            runCurrent()
        }
        assertEquals(Computed.Value("offline"), out.last())
        val attempts = events.filter { it.first == "flaky.socket.reconnecting" }.map { it.second["attempt"] }
        assertEquals(listOf(1, 2, 3, 4), attempts)
        // Closed a fifth time, the next try is at least eight seconds off, half of sixteen.
        then { connection.end() }
        val tries = sockets.attempts
        advanceTimeBy(7_000)
        runCurrent()
        assertEquals(tries, sockets.attempts)
    }

    @Test
    fun `backoff starts again once a connection delivers a message`() = runTest {
        watching(socket("wss://live.test/b", "action" to "b", default = "offline"))
        repeat(3) {
            connection.end()
            advanceTimeBy(8_000)
            runCurrent()
        }
        then { connection.receive("hello") }
        then { connection.end() }
        val last = events.last { it.first == "b.socket.reconnecting" }.second
        assertEquals(1, last["attempt"])
        assertTrue(last["delay"] as Long <= 1000L)
    }

    @Test
    fun `on opening again what readers send goes before what was sent from outside`() = runTest {
        val reactive = reactive()
        watching(socket("wss://live.test/order", "send" to "subscribe", default = "offline"), reactive)
        then { connection.end() }
        // Sent while it waits to open again.
        val sent = backgroundScope.async { reactive.send("wss://live.test/order", "hello") }
        runCurrent()
        assertTrue(sent.await())
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("subscribe", "hello"), connection.sent)
    }

    @Test
    fun `a message whose sending fails is sent on the next connection`() = runTest {
        val reactive = reactive()
        watching(socket("wss://live.test/retry", default = "offline"), reactive)
        connection.failing = "hello"
        backgroundScope.launch { reactive.send("wss://live.test/retry", "hello") }
        settle()
        assertTrue(sockets.open.isEmpty(), "a failed send fails the connection")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("hello"), connection.sent)
    }

    @Test
    fun `a socket that floods keeps only the latest messages it can need`() = runTest {
        val out = collecting(socket("wss://live.test/flood", "accumulate" to 3))
        then { repeat(10_000) { connection.receive("$it") } }
        assertEquals(Computed.Value(listOf(9_997, 9_998, 9_999)), out.last())
    }

    @Test
    fun `a message longer than the most fails the connection`() = runTest {
        val out = collecting(socket("wss://live.test/huge", "action" to "huge", default = "offline"))
        then { connection.receive("x".repeat(1024 * 1024 + 1)) }
        assertEquals(Computed.Value("offline"), out.last())
        assertTrue("longer than the most" in events.first { it.first == "huge.socket.failed" }.second["error"] as String)
    }

    @Test
    fun `a socket that sends something random sends it once rather than again with every message`() = runTest {
        val out = collecting(socket("wss://live.test/r", "send" to returns("object", mapOf("id" to returns("string", mapOf("uuid" to emptyMap<String, Any?>()))))))
        then { connection.receive("1") }
        then { connection.receive("2") }
        assertEquals(Computed.Value(2), out.last())
        assertEquals(1, connection.sent.size)
        assertEquals(1, sockets.connections.size)
    }

    @Test
    fun `many readers of one socket each send once however many messages compute them again`() = runTest {
        val reactive = reactive()
        val outs = (0 until 50).map { collecting(socket("wss://live.test/score", "send" to "subscribe $it"), reactive) }
        assertEquals((0 until 50).map { "subscribe $it" }.toSet(), connection.sent.toSet())
        repeat(3) { n -> then { connection.receive("$n") } }
        assertEquals(50, connection.sent.size)
        assertTrue(outs.all { it.last() == Computed.Value(2) })
        // A reader that stops is no longer sent for when the socket opens again.
        val extra = backgroundScope.launch { reactive.stream(socket("wss://live.test/score", "send" to "extra")).collect {} }
        settle()
        assertEquals("extra", connection.sent.last())
        extra.cancel()
        settle()
        connection.end()
        advanceTimeBy(60_000)
        runCurrent()
        assertFalse("extra" in connection.sent)
        assertEquals(50, connection.sent.size)
    }
}
