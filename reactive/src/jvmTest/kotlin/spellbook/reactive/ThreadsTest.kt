package spellbook.reactive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import spellbook.Compute
import kotlin.test.Test
import kotlin.test.assertEquals

/** On real threads, where a source delivers from elsewhere. */
class ThreadsTest {

    @Test
    fun `values already in the store stream without a moment of loading first`() = runBlocking {
        val values: Map<Route, MutableStateFlow<Any?>> = mapOf(listOf("a") to MutableStateFlow(1), listOf("b") to MutableStateFlow(2), listOf("c") to MutableStateFlow(3))
        // Delivered from another thread, as a real store would.
        val source = Source { route -> flow { emitAll(values.getValue(route)) }.flowOn(Dispatchers.Default) }
        repeat(300) {
            val first = Reactive(source).stream(
                mapOf(Compute.RETURNS to mapOf("array_map" to mapOf(
                    "over" to listOf("a", "b", "c"),
                    "copy" to listOf(mapOf("value" to mapOf(Compute.RETURNS to mapOf("from" to listOf(mapOf(Compute.RETURNS to mapOf("item" to emptyList<Any>()))))), "to" to emptyList<Any>())),
                ))),
            ).flowOn(Dispatchers.Default).first()
            assertEquals(Computed.Value(listOf(1, 2, 3)), first)
        }
    }

    @Test
    fun `what each element asks a socket to send is sent once however many messages come`() = runBlocking {
        val sent = java.util.Collections.synchronizedList(ArrayList<String>())
        val messages = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val sockets = Sockets {
            object : SocketConnection {
                override val incoming = messages.receiveAsFlow()
                override suspend fun send(text: String) { sent += text }
                override fun close() { messages.close() }
            }
        }
        val watch = mapOf(Compute.RETURNS to mapOf("socket" to mapOf(
            "url" to "wss://live.test/m",
            "send" to mapOf(Compute.RETURNS to mapOf("object" to mapOf("watch" to mapOf(Compute.RETURNS to mapOf("item" to listOf("id"))))))),
        ))
        val expression = mapOf(Compute.RETURNS to mapOf("array_map" to mapOf(
            "over" to (1..50).map { mapOf("id" to it) },
            "copy" to listOf(mapOf("value" to watch, "to" to listOf("score"))),
        )))
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
        val reactive = Reactive(Source { flow { kotlinx.coroutines.awaitCancellation() } }, scope = scope, sockets = sockets)
        val job = scope.launch { reactive.stream(expression).collect {} }
        repeat(300) {
            messages.send("$it")
            kotlinx.coroutines.delay(1)
        }
        kotlinx.coroutines.delay(200)
        job.cancel()
        scope.cancel()

        assertEquals(50, sent.size, "sent ${sent.size}")
    }
}
