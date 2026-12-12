package spellbook.reactive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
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
}
