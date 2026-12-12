package spellbook.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Draws a component, a map with a `type`, as content describes it. The app's renderers decide only how each type
 * looks; what is on a screen, in what order, and what tapping does all come from the content.
 */
public typealias Renderer = @Composable (node: Map<*, *>) -> Unit

public val LocalRenderers: androidx.compose.runtime.ProvidableCompositionLocal<Map<String, Renderer>> = staticCompositionLocalOf { emptyMap() }

/** The route of the screen being drawn, for the inspector to show behind components that name no route of their own. */
public val LocalScreenRoute: androidx.compose.runtime.ProvidableCompositionLocal<String?> = staticCompositionLocalOf { null }

/** Draws [node]: a component, a list of them, or nothing for null. A type with no renderer says so, rather than vanishing. */
@Composable
public fun Render(node: Any?) {
    when (node) {
        null -> Unit
        is List<*> -> for (child in node) Render(child)
        is Map<*, *> -> {
            val type = node["type"]?.toString()
            val renderer = LocalRenderers.current[type]
            if (renderer != null) renderer(node)
            else Text(
                "No component for type \"$type\"", color = Color(0xFFFFC857), fontSize = 12.sp,
                modifier = Modifier.padding(16.dp).fillMaxWidth().background(Color(0x22FFC857), RoundedCornerShape(8.dp)).padding(12.dp).component(node),
            )
        }
        else -> Text(node.toString())
    }
}

/** Draws the screen stored at [path], under that route for the inspector. */
@Composable
public fun RenderScreen(path: String) {
    val node = valueAt(path)
    CompositionLocalProvider(LocalScreenRoute provides path) { Render(node) }
}

/**
 * Makes [node] respond as content says: a tap performs [action] (its `onTap` unless given) with [element] as `item`,
 * and in debug builds a long press shows what is behind it: the route in its `inspect`, or else its screen's, and the
 * component itself.
 */
public fun Modifier.component(node: Map<*, *>, element: Any? = node, action: Any? = node["onTap"]): Modifier = composed {
    val perform = rememberPerform()
    val inspector = LocalInspector.current
    val screen = LocalScreenRoute.current
    val route = when (val inspect = node["inspect"]) {
        is String -> route(inspect)
        is List<*> -> inspect.map { it as Any }
        else -> screen?.let { route(it) }
    }
    if (action == null && inspector == null) this
    else clickable(
        onClick = { if (action != null) perform(action, element) },
        onLongClick = inspector?.let { { it.show(route, element) } },
    )
}
