package spellbook.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import spellbook.Compute
import spellbook.reactive.Computed
import spellbook.reactive.Route

/**
 * Does what [action] says, as data: `{"do": [steps]}`, a list of steps, or one step. Values and routes are computed
 * first, all against the same moment and with [element] as `item`: the component the action belongs to.
 *
 * - `{"set": route, "to": value}` writes `value` at `route`, a dotted string or a list whose keys may be expressions.
 * - `{"push": "detail"}` shows the screen at `screens.detail` over the current one; `{"back": true}` goes back.
 * - `{"tab": "home"}` switches to a tab's screen.
 */
public suspend fun Spellbook.perform(action: Any?, element: Any? = null) {
    val steps = when (action) {
        null -> return
        is List<*> -> action
        is Map<*, *> -> (action["do"] as? List<*>) ?: listOf(action)
        else -> return
    }.filterIsInstance<Map<*, *>>()

    // Every write's route and value, computed together.
    val sets = steps.filter { "set" in it }
    if (sets.isNotEmpty()) {
        val expression = returns("list", sets.map { step ->
            val target = step["set"]
            returns("list", listOf(returns("list", if (target is String) route(target) else target as? List<*> ?: emptyList<Any?>()), step["to"]))
        })
        val computed = reactive.stream(expression, element).first { it !is Computed.Loading }
        val writes = (computed as? Computed.Value)?.value as? List<*> ?: return
        for (write in writes) {
            val (target, value) = write as List<*>
            set((target as List<*>).map { it as Any }, value)
        }
    }
    for (step in steps) {
        when {
            "push" in step -> set(STACK, stack() + step["push"].toString())
            "back" in step -> set(STACK, stack().dropLast(1))
            "tab" in step -> {
                set(TAB, step["tab"].toString())
                set(STACK, emptyList<String>())
            }
        }
    }
}

private val STACK: Route = listOf("session", "stack")
private val TAB: Route = listOf("session", "tab")

private suspend fun Spellbook.stack(): List<String> =
    ((reactive.stream(reading(STACK)).first { it !is Computed.Loading } as? Computed.Value)?.value as? List<*>).orEmpty().map { it.toString() }

private fun returns(keyword: String, spec: Any?) = mapOf(Compute.RETURNS to mapOf(keyword to spec))

/** A function that performs actions, for event handlers. */
@Composable
public fun rememberPerform(): (action: Any?, element: Any?) -> Unit {
    val spellbook = LocalSpellbook.current
    val scope = rememberCoroutineScope()
    return remember(spellbook, scope) { { action, element -> scope.launch { spellbook.perform(action, element) } } }
}

/** The screen showing now: the top of `session.stack`, or else the tab in `session.tab`; and whether there is one to go back to. */
@Composable
public fun currentScreen(): Pair<String?, Boolean> {
    val stack = (valueAt("session.stack") as? List<*>).orEmpty()
    val tab = valueAt("session.tab")?.toString()
    return (stack.lastOrNull()?.toString() ?: tab) to stack.isNotEmpty()
}
