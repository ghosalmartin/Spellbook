package spellbook.compose

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import spellbook.Compute
import spellbook.reactive.Computed
import spellbook.reactive.Reactive
import spellbook.reactive.Route

/**
 * What the hooks need: [reactive] to compute with, the store's own values at a route, before anything is computed,
 * for the inspector, and a way to write to the store.
 */
public class Spellbook(
    public val reactive: Reactive,
    private val stored: (Route) -> Flow<Any?>,
    private val write: suspend (Route, Any?) -> Unit,
) {
    /** Writes [value] at [route]; everything computed from it follows. */
    public suspend fun set(route: Route, value: Any?): Unit = write(route, value)

    /** What the store holds at [route], expressions uncomputed. */
    public fun stored(route: Route): Flow<Any?> = stored.invoke(route)
}

/** A route written with dots, as `user.history.i0042.progress`; numeric parts are list indices. */
public fun route(path: String): Route = if (path.isEmpty()) emptyList() else path.split('.').map { it.toIntOrNull() ?: it }

/** The expression that reads [route]. */
public fun reading(route: Route): Map<String, Any?> = mapOf(Compute.RETURNS to mapOf("from" to route))

public val LocalSpellbook = staticCompositionLocalOf<Spellbook> { error("No Spellbook here: wrap the app in SpellbookProvider") }

/** Where long-pressed components are shown; there is one only in debug builds. */
internal class Inspector {
    var route by mutableStateOf<Route?>(null)
    var value by mutableStateOf<Any?>(null)
    var open by mutableStateOf(false)

    fun show(route: Route?, value: Any?) {
        this.route = route
        this.value = value
        open = true
    }

    fun close() {
        open = false
    }
}

internal val LocalInspector = staticCompositionLocalOf<Inspector?> { null }

/**
 * Makes [spellbook] available to the hooks below. With [debug], a long press on anything marked [inspectable] shows
 * what the store holds behind it and what that computes to; without it, nothing of the inspector is installed.
 */
@Composable
public fun SpellbookProvider(spellbook: Spellbook, debug: Boolean, content: @Composable () -> Unit) {
    val inspector = remember(debug) { if (debug) Inspector() else null }
    CompositionLocalProvider(LocalSpellbook provides spellbook, LocalInspector provides inspector) {
        Box(Modifier.fillMaxSize()) {
            content()
            if (inspector != null) InspectorSheet(inspector)
        }
    }
}

/** What [expression] computes to, kept up to date; null until the first result. */
@Composable
public fun computed(expression: Any?): Computed? {
    val spellbook = LocalSpellbook.current
    val state by produceState<Computed?>(null, spellbook, expression) {
        spellbook.reactive.stream(expression).collect { value = it }
    }
    return state
}

/** What the route at [path] computes to: its value, or what its stored expression computes to. */
@Composable
public fun computedAt(path: String): Computed? = computed(reading(route(path)))

/** The value [computedAt] [path] gives, or null while it loads or if it fails. */
@Composable
public fun valueAt(path: String): Any? = (computedAt(path) as? Computed.Value)?.value

/** A function that writes to the store, for event handlers. */
@Composable
public fun rememberWrite(): (path: String, value: Any?) -> Unit {
    val spellbook = LocalSpellbook.current
    val scope = rememberCoroutineScope()
    return remember(spellbook, scope) { { path, value -> scope.launch { spellbook.set(route(path), value) } } }
}

/** In debug builds, a long press shows what the store holds at [path]. Elsewhere it does nothing. */
public fun Modifier.inspectable(path: String): Modifier = composed {
    val inspector = LocalInspector.current
    if (inspector == null) this else pointerInput(path) { detectTapGestures(onLongPress = { inspector.show(route(path), null) }) }
}

/** Clickable, and in debug builds, inspectable with a long press, which a separate [inspectable] can't be. */
public fun Modifier.clickable(path: String, onClick: () -> Unit): Modifier = composed {
    val inspector = LocalInspector.current
    clickable(onClick = onClick, onLongClick = inspector?.let { { it.show(route(path), null) } })
}

@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.clickable(onClick: () -> Unit, onLongClick: (() -> Unit)?): Modifier =
    combinedClickable(onClick = onClick, onLongClick = onLongClick)
