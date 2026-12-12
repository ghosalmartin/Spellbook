package spellbook.sample

import anysubscripts.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import spellbook.compose.Spellbook
import spellbook.compose.route
import spellbook.reactive.Reactive
import spellbook.reactive.Source

/**
 * A fake backend: an AnySubscripts store filled with the catalogue, the user and the content, as a server would
 * send them. Only the content's routes may hold expressions; data from users and backends is only ever data.
 */
suspend fun startSpellbook(scope: CoroutineScope): Spellbook {
    val store = Store(Dispatchers.Default)
    for ((key, value) in Catalog.data()) store.set(anysubscripts.Route(key), value)
    for ((path, expression) in Catalog.content) store.set(anysubscripts.Route(*route(path).toTypedArray()), expression)
    val source = Source { route -> flow { emitAll(store.stream(anysubscripts.Route(*route.toTypedArray()))) } }
    val reactive = Reactive(source, expressionsAt = { it.firstOrNull() in setOf("derived", "screens", "analytics") }, scope = scope)
    return Spellbook(reactive, source::stream) { route, value -> store.set(anysubscripts.Route(*route.toTypedArray()), value) }
}
