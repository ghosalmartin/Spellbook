package spellbook.compose

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/*
 * The primitives: everything the framework draws itself. They know how to lay out and paint, and nothing about any
 * app. Every value they take is generic: sizes in dp, colours as "#RRGGBB" or "#AARRGGBB", and actions as data.
 *
 * Every primitive takes:
 * - `width`, `height`, `fill` (true, "width" or "height"), `aspect`, `weight` in a row or column, `align` in a box;
 * - `margin` outside and `padding` inside, a number or {horizontal, vertical, start, top, end, bottom};
 * - `background` or `gradient` {colors, direction: "vertical" or "horizontal"}, `corners`, `border` {width, color}, `alpha`;
 * - `insets`: "all", "top", "bottom" or "horizontal", to keep clear of system bars;
 * - `onTap`, an action, and `inspect`, a route for long presses in debug builds to show;
 * - `onAppear`, an action performed once when it is first drawn and has stayed drawn `appearAfter` milliseconds.
 */
internal val primitives: Map<String, Renderer> = mapOf(
    "box" to { node ->
        Box(node.modifier(), contentAlignment = alignment(node["contentAlign"])) {
            Children(node, Slot.InBox(this))
        }
    },
    "column" to { node ->
        val modifier = node.modifier().let { if (node["scroll"] == true) it.verticalScroll(rememberScrollState()) else it }
        Column(modifier, verticalArrangement = arrangement(node, vertical = true), horizontalAlignment = horizontal(node["align"])) {
            Children(node, Slot.InColumn(this))
        }
    },
    "row" to { node ->
        val modifier = node.modifier().let { if (node["scroll"] == true) it.horizontalScroll(rememberScrollState()) else it }
        Row(modifier, horizontalArrangement = arrangement(node, vertical = false), verticalAlignment = vertical(node["align"])) {
            Children(node, Slot.InRow(this))
        }
    },
    "text" to { node ->
        val text = text(node["text"]).let { if (node["uppercase"] == true) it.uppercase() else it }
        Text(
            text,
            modifier = node.modifier(),
            color = colour(node["color"]) ?: Color.White,
            fontSize = (node.number("size") ?: 14.0).sp,
            fontWeight = weight(node["weight"]),
            letterSpacing = (node.number("spacing") ?: 0.0).sp,
            maxLines = node.number("maxLines")?.toInt() ?: Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
            textAlign = when (node["textAlign"]) { "center" -> TextAlign.Center; "end" -> TextAlign.End; else -> null },
        )
    },
    "spacer" to { node ->
        val size = node.number("size")?.dp
        Spacer(node.modifier().let { if (size != null) it.width(size).height(size) else it })
    },
    "progress" to { node ->
        val value = node.number("value")?.toFloat()?.coerceIn(0f, 1f) ?: 0f
        Box(node.modifier().background(colour(node["track"]) ?: Color.White.copy(alpha = 0.25f), RoundedCornerShape(50))) {
            Box(Modifier.fillMaxWidth(value).fillMaxHeight().background(colour(node["color"]) ?: Color.White, RoundedCornerShape(50)))
        }
    },
    "field" to { node ->
        val perform = rememberPerform()
        var text by remember { mutableStateOf(node["text"]?.toString().orEmpty()) }
        val colour = colour(node["color"]) ?: Color.White
        BasicTextField(
            value = text,
            onValueChange = { text = it; perform(node["onChange"], it) },
            singleLine = true,
            textStyle = TextStyle(color = colour, fontSize = (node.number("size") ?: 16.0).sp),
            cursorBrush = SolidColor(colour),
            modifier = node.modifier(),
            decorationBox = { inner ->
                Box {
                    if (text.isEmpty()) Text(node["placeholder"]?.toString().orEmpty(), color = colour(node["placeholderColor"]) ?: colour.copy(alpha = 0.5f), fontSize = (node.number("size") ?: 16.0).sp)
                    inner()
                }
            },
        )
    },
    "list" to { node -> LazyList(node) },
    "crossfade" to { node ->
        // What is drawn for each key, so the one going out keeps drawing what it drew.
        val drawn = remember { HashMap<Any?, Any?>() }
        drawn[node["key"]] = node["child"]
        Box(node.modifier()) {
            CompositionLocalProvider(LocalSlot provides Slot.InBox(this)) {
                AnimatedContent(node["key"], transitionSpec = { fadeIn() togetherWith fadeOut() }) { key ->
                    Box(Modifier.fillMaxSize()) { CompositionLocalProvider(LocalSlot provides Slot.InBox(this), LocalPending provides null) { Render(drawn[key]) } }
                }
            }
        }
    },
)

/**
 * A long list, drawing only what is on screen: `items`, each a component, or data drawn as the component named by
 * `each`. `direction` is "column", "row" or "grid", with `columns` or a `minWidth` for each. `spacing` between them and
 * `contentPadding` around. `itemWidth`, `itemHeight` and `itemAspect` size each cell, for its component to fill. A tap
 * on one performs `onItemTap` with the element as `item`, and one scrolling into view performs `onItemAppear`, once
 * it has stayed `itemAppearAfter` milliseconds, at most once for each element. With a `context`, the element is given
 * it as `context`, so its actions can say which list it was in. Nested lists are flattened and nulls dropped, so a list can
 * be put together from parts.
 */
@Composable
private fun LazyList(node: Map<*, *>) {
    val each = node["each"]?.toString()
    val items = remember(node["items"]) { flatten(node["items"]) }
    val nodes = remember(items, each) {
        items.map { element ->
            when {
                each == null -> element
                element is Map<*, *> -> element + ("type" to each)
                else -> mapOf("type" to each, "value" to element)
            }
        }
    }
    val ids = remember(items) { items.map { (it as? Map<*, *>)?.get("id") } }
    val unique = remember(ids) { ids.none { it == null } && ids.toSet().size == ids.size }
    val key: (Int, Any?) -> Any = { i, _ -> if (unique) ids[i]!! else i }
    val contentType: (Int, Any?) -> Any? = { _, n -> (n as? Map<*, *>)?.get("type") }
    val spacing = (node.number("spacing") ?: 0.0).dp
    val padding = padding(node["contentPadding"])
    val action = node["onItemTap"]
    val appear = node["onItemAppear"]
    val after = node.number("itemAppearAfter")?.toLong() ?: 0L
    val context = node["context"]

    val cellWidth = node.number("itemWidth")
    val cellHeight = node.number("itemHeight")
    val cellAspect = node.number("itemAspect")
    val sized = cellWidth != null || cellHeight != null || cellAspect != null

    @Composable
    fun Item(index: Int, child: Any?) {
        val pending = if (action != null || appear != null) {
            val element = items[index].let { e ->
                if (context == null) e else if (e is Map<*, *>) e + ("context" to context) else mapOf("value" to e, "context" to context)
            }
            Pending(null, action, element, appear, after)
        } else null
        if (!sized) CompositionLocalProvider(LocalSlot provides Slot.None, LocalPending provides pending) { Render(child) }
        else {
            var cell: Modifier = Modifier
            cellWidth?.let { cell = cell.width(it.dp) }
            cellHeight?.let { cell = cell.height(it.dp) }
            cellAspect?.let { cell = cell.fillMaxWidth().aspectRatio(it.toFloat()) }
            Box(cell) { CompositionLocalProvider(LocalSlot provides Slot.InBox(this), LocalPending provides pending) { Render(child) } }
        }
    }

    when (node["direction"]) {
        "row" -> LazyRow(node.modifier(), contentPadding = padding, horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = vertical(node["align"])) {
            itemsIndexed(nodes, key = key, contentType = contentType) { i, child -> Item(i, child) }
        }
        "grid" -> {
            val cells = node.number("columns")?.let { GridCells.Fixed(it.toInt().coerceAtLeast(1)) } ?: GridCells.Adaptive((node.number("minWidth") ?: 120.0).dp)
            LazyVerticalGrid(cells, node.modifier(), contentPadding = padding, horizontalArrangement = Arrangement.spacedBy(spacing), verticalArrangement = Arrangement.spacedBy(spacing)) {
                itemsIndexed(nodes, key = key, contentType = contentType) { i, child -> Item(i, child) }
            }
        }
        else -> LazyColumn(node.modifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(spacing), horizontalAlignment = horizontal(node["align"])) {
            itemsIndexed(nodes, key = key, contentType = contentType) { i, child -> Item(i, child) }
        }
    }
}

private fun flatten(value: Any?): List<Any?> = when (value) {
    null -> emptyList()
    is List<*> -> value.flatMap { if (it is List<*>) flatten(it) else if (it == null) emptyList() else listOf(it) }
    else -> listOf(value)
}

@Composable
private fun Children(node: Map<*, *>, slot: Slot) {
    CompositionLocalProvider(LocalSlot provides slot, LocalPending provides null) {
        for (child in flatten(node["children"])) Render(child)
    }
}

/** Where a primitive is being drawn, for the modifiers only a parent's scope can give: `weight` and `align`. */
internal sealed interface Slot {
    fun Modifier.place(node: Map<*, *>): Modifier

    object None : Slot {
        override fun Modifier.place(node: Map<*, *>) = this
    }

    class InBox(private val scope: BoxScope) : Slot {
        override fun Modifier.place(node: Map<*, *>) = if (node["align"] == null) this else with(scope) { align(alignment(node["align"])) }
    }

    class InColumn(private val scope: ColumnScope) : Slot {
        override fun Modifier.place(node: Map<*, *>) = with(scope) {
            val weight = node.number("weight")?.toFloat()
            if (weight != null && weight > 0) weight(weight) else this@place
        }
    }

    class InRow(private val scope: RowScope) : Slot {
        override fun Modifier.place(node: Map<*, *>) = with(scope) {
            val weight = node.number("weight")?.toFloat()
            if (weight != null && weight > 0) weight(weight) else this@place
        }
    }
}

internal val LocalSlot = staticCompositionLocalOf<Slot> { Slot.None }

/** Every primitive's own modifiers, from its node, taking on the tap and the inspection its component or list gave it. */
@Composable
private fun Map<*, *>.modifier(): Modifier {
    val node = this
    val slot = LocalSlot.current
    val pending = LocalPending.current
    var m: Modifier = with(slot) { Modifier.place(node) }
    m = m.padding(padding(node["margin"]))
    when (node["fill"]) {
        true -> m = m.fillMaxSize()
        "width" -> m = m.fillMaxWidth()
        "height" -> m = m.fillMaxHeight()
    }
    node.number("width")?.let { m = m.width(it.dp) }
    node.number("height")?.let { m = m.height(it.dp) }
    node.number("aspect")?.let { m = m.aspectRatio(it.toFloat()) }
    insets(node["insets"])?.let { m = m.windowInsetsPadding(it) }
    node.number("alpha")?.let { m = m.alpha(it.toFloat()) }
    val shape = RoundedCornerShape((node.number("corners") ?: 0.0).dp)
    if (node["corners"] != null) m = m.clip(shape)
    gradient(node["gradient"])?.let { m = m.background(it, shape) } ?: colour(node["background"])?.let { m = m.background(it, shape) }
    (node["border"] as? Map<*, *>)?.let { border ->
        m = m.border((border.number("width") ?: 1.0).dp, colour(border["color"]) ?: Color.White, shape)
    }
    val action = node["onTap"] ?: pending?.action
    val element = if (node["onTap"] != null) node else pending?.element
    val appear = node["onAppear"] ?: pending?.appear
    if (appear != null) Appear(appear, if (node["onAppear"] != null) node else pending?.element, node.number("appearAfter")?.toLong() ?: pending?.after ?: 0L)
    m = m.then(Modifier.component(node, pending?.target, element, action))
    return m.padding(padding(node["padding"]))
}

/**
 * Performs [action] once [after] milliseconds drawn: not if it goes before then, as on a fast scroll, and not again
 * when it comes back, in a lazy list, which keeps what is saved here for each element.
 */
@Composable
private fun Appear(action: Any, element: Any?, after: Long) {
    val perform = rememberPerform()
    var done by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (done) return@LaunchedEffect
        if (after > 0) delay(after)
        done = true
        perform(action, element)
    }
}

private fun Map<*, *>.number(key: String): Double? = (this[key] as? Number)?.toDouble()

private fun text(value: Any?): String = when (value) {
    null -> ""
    is List<*> -> value.joinToString("") { text(it) }
    is Map<*, *> -> (value["percent"] as? Number)?.let { "${(it.toDouble() * 100).toInt()}%" } ?: ""
    is Double -> if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
    else -> value.toString()
}

internal fun colour(value: Any?): Color? {
    val hex = (value as? String)?.removePrefix("#") ?: return null
    val argb = when (hex.length) {
        6 -> "FF$hex"
        8 -> hex
        else -> return null
    }.toLongOrNull(16) ?: return null
    return Color(argb.toInt())
}

private fun gradient(value: Any?): Brush? {
    val spec = value as? Map<*, *> ?: return null
    val colours = (spec["colors"] as? List<*>).orEmpty().mapNotNull { colour(it) }
    if (colours.size < 2) return null
    return if (spec["direction"] == "horizontal") Brush.horizontalGradient(colours) else Brush.verticalGradient(colours)
}

private fun padding(value: Any?): PaddingValues = when (value) {
    is Number -> PaddingValues(value.toDouble().dp)
    is Map<*, *> -> {
        fun side(key: String, axis: String) = ((value[key] ?: value[axis]) as? Number)?.toDouble()?.dp ?: 0.dp
        PaddingValues(side("start", "horizontal"), side("top", "vertical"), side("end", "horizontal"), side("bottom", "vertical"))
    }
    else -> PaddingValues(0.dp)
}

@Composable
private fun insets(value: Any?): WindowInsets? = when (value) {
    "all", true -> WindowInsets.safeDrawing
    "top" -> WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    "bottom" -> WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    "horizontal" -> WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    else -> null
}

private fun weight(value: Any?): FontWeight = when (value) {
    "bold" -> FontWeight.Bold
    "semibold" -> FontWeight.SemiBold
    "medium" -> FontWeight.Medium
    "light" -> FontWeight.Light
    else -> FontWeight.Normal
}

private fun alignment(value: Any?): Alignment = when (value) {
    "top", "topCenter" -> Alignment.TopCenter
    "topEnd" -> Alignment.TopEnd
    "start", "centerStart" -> Alignment.CenterStart
    "center" -> Alignment.Center
    "end", "centerEnd" -> Alignment.CenterEnd
    "bottomStart" -> Alignment.BottomStart
    "bottom", "bottomCenter" -> Alignment.BottomCenter
    "bottomEnd" -> Alignment.BottomEnd
    else -> Alignment.TopStart
}

private fun horizontal(value: Any?): Alignment.Horizontal = when (value) {
    "center" -> Alignment.CenterHorizontally
    "end" -> Alignment.End
    else -> Alignment.Start
}

private fun vertical(value: Any?): Alignment.Vertical = when (value) {
    "center" -> Alignment.CenterVertically
    "bottom" -> Alignment.Bottom
    else -> Alignment.Top
}

private fun arrangement(node: Map<*, *>, vertical: Boolean): Arrangement.HorizontalOrVertical = when (node["arrange"]) {
    "center" -> Arrangement.Center
    "spaceBetween" -> Arrangement.SpaceBetween
    "spaceAround" -> Arrangement.SpaceAround
    "spaceEvenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy((node.number("spacing") ?: 0.0).dp)
}

/**
 * Makes a drawn component respond as content says: a tap performs [action] with [element] as `item`, and in debug
 * builds a long press shows what is behind it: [target]'s route, the component, and what its template computes to.
 */
private fun Modifier.component(node: Map<*, *>, target: Target?, element: Any?, action: Any?): Modifier = composed {
    val perform = rememberPerform()
    val inspector = LocalInspector.current
    val own = when (val inspect = node["inspect"]) {
        is String -> route(inspect)
        is List<*> -> inspect.map { it as Any }
        else -> null
    }
    val inspectable = inspector != null && (own != null || target != null)
    if (action == null && !inspectable) this
    else clickable(
        onClick = { if (action != null) perform(action, element) },
        onLongClick = if (inspectable) {
            { if (own != null) inspector!!.show(own, node, null) else inspector!!.show(target!!.route, target.value, target.element) }
        } else null,
    )
}
