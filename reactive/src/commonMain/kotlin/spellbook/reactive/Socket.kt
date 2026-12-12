package spellbook.reactive

import kotlinx.coroutines.flow.Flow
import spellbook.Context
import spellbook.Shape
import spellbook.Signature
import spellbook.optional
import spellbook.required

/**
 * How `socket` reaches the network: the app's own WebSocket client, so that Spellbook depends on none. [connect]
 * returns once the socket is open, and throws if it can't be opened. Reactive connects once for each distinct socket
 * while anything reads it, in its scope, connects again after a while if it closes or fails, and closes it when
 * nothing reads it any more.
 */
public fun interface Sockets {
    public suspend fun connect(request: SocketRequest): SocketConnection
}

/** An open socket. */
public interface SocketConnection {
    /** The text messages that arrive, until the socket closes, when it ends, or fails, when it throws. */
    public val incoming: Flow<String>

    /** Sends a text message. */
    public suspend fun send(text: String)

    /** Closes the socket, ending [incoming]. */
    public fun close()
}

/** A socket as content computed it: where, with which headers, and the subprotocols to offer. */
public data class SocketRequest(
    val url: String,
    val headers: List<HttpHeader> = emptyList(),
    val protocols: List<String> = emptyList(),
)

/** A socket as `socket` opens it: sockets that are equal, with the same `action`, are one connection. */
internal data class Connecting(val request: SocketRequest, val action: String?) {
    override fun toString(): String = "the socket to ${request.url}"
}

/** What one read of `socket` asks for: the socket, what it sends on it, and how many messages it keeps. */
internal class Listening(val connecting: Connecting, val sends: List<String>, val accumulate: Int?)

internal object SocketSpec {

    /** The most messages a socket keeps, however many `accumulate` asks for. */
    const val MAX_ACCUMULATE = 1000

    private val header = Shape.Fields(
        required("name", Shape.Text, "The header's name."),
        required("value", Shape.Text, "Its value. `{name}` placeholders are filled from the current element."),
    )

    val signature = Signature(
        "The latest message from a WebSocket, parsed when it is JSON, or with `accumulate` the latest few as a list, kept up to date. Loading until the first message; failing while the socket is closed, until it reconnects and a message arrives. Opened once while anything reads the same socket.",
        Shape.Fields(
            required("url", Shape.Text, "The URL. `{name}` placeholders are filled, percent-encoded, from the current element."),
            optional("headers", Shape.ListOf(header), "The headers of the opening request."),
            optional("protocols", Shape.ListOf(Shape.Text), "The subprotocols to offer."),
            optional("send", Shape.Anything, "A message to send once open, again whenever it changes, and again on reconnecting, such as a subscription: text as it is, a list as one message for each element, or any other value as JSON."),
            optional("accumulate", Shape.Integer(minimum = 1, maximum = MAX_ACCUMULATE.toLong()), "Keep the latest this many messages, as a list, oldest first."),
            optional("action", Shape.Text, "A tag for the events the socket emits: `<action>.socket.opened`, `message`, `closed`, `failed` and `reconnecting`."),
        ),
    )

    /** What [spec] asks for, with placeholders filled from the current element. */
    fun Context.listening(spec: Any?): Listening {
        val url = field(spec, "url") { with(Placeholders) { fill(string(it), "url", encode = true) } }
        val headers = if (spec.has("headers")) {
            list(spec, "headers") { header ->
                val fields = map(header)
                HttpHeader(string(fields, "name"), field(fields, "value") { with(Placeholders) { fill(string(it), "value", encode = false) } })
            }
        } else emptyList()
        val protocols = if (spec.has("protocols")) list(spec, "protocols") { string(it) } else emptyList()
        val sends = if (spec.has("send")) {
            field(spec, "send") {
                when (val send = value(it)) {
                    is List<*> -> send.map { message -> message(message) }
                    else -> listOf(message(send))
                }
            }
        } else emptyList()
        val accumulate = if (spec.has("accumulate")) int(spec, "accumulate").also {
            if (it !in 1..MAX_ACCUMULATE) fail("Expected accumulate from 1 to $MAX_ACCUMULATE but got $it")
        } else null
        val action = if (spec.has("action")) string(spec, "action") else null
        return Listening(Connecting(SocketRequest(url, headers, protocols), action), sends, accumulate)
    }

    private fun Context.message(value: Any?): String = value as? String
        ?: try { Json.write(value) } catch (e: IllegalArgumentException) { fail("Can't send ${e.message}") }

    /** A message as `socket` gives it: parsed if it is JSON, else the text. */
    fun parsed(text: String): Any? = try {
        Json.read(text)
    } catch (e: IllegalArgumentException) {
        text
    }
}
