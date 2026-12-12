package spellbook.sample.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import spellbook.compose.LocalRenderers
import spellbook.compose.Render
import spellbook.compose.RenderScreen
import spellbook.compose.Renderer
import spellbook.compose.Spellbook
import spellbook.compose.SpellbookProvider
import spellbook.compose.component
import spellbook.compose.currentScreen
import spellbook.compose.parseJson
import spellbook.compose.rememberPerform
import spellbook.compose.route


val Ink = Color(0xFF0B0D12)
val Panel = Color(0xFF151922)
val Dim = Color(0xFF8A93A6)
val Accent = Color(0xFF8AB4FF)

/** A colour for any genre, from its name, so the components need no list of genres. */
private fun colourOf(genre: String): Color = Color.hsv(((genre.hashCode() % 360 + 360) % 360).toFloat(), 0.55f, 0.6f)

/**
 * How each type of component looks, by its `type`. Nothing here decides what is on a screen, in what order, or what
 * a tap does: content does, through each component's values and its `onTap` or `onItemTap`.
 */

private fun Map<*, *>.list(key: String) = (this[key] as? List<*>).orEmpty()
private fun Map<*, *>.items(key: String) = list(key).filterIsInstance<Map<*, *>>()
private fun Map<*, *>.text(key: String) = this[key]?.toString().orEmpty()

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
val streamingComponents: Map<String, Renderer> = mapOf(
    "tabs" to { node ->
        val perform = rememberPerform()
        NavigationBar(containerColor = Panel) {
            for (tab in node.items("items")) NavigationBarItem(
                selected = tab["selected"] == true,
                onClick = { perform(tab["onTap"], tab) },
                icon = { Text(tab.text("glyph"), fontSize = 20.sp) },
                label = { Text(tab.text("label")) },
            )
        }
    },
    "screen" to { node ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (node.text("title").isNotEmpty()) Text(
                node.text("title"), fontSize = 30.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 28.dp).component(node, action = null),
            )
            for (child in node.list("children")) Render(child)
        }
    },
    "stack" to { node ->
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) { for (child in node.list("children")) Render(child) }
    },
    "banner" to { node ->
        Box(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth()
                .background(Brush.horizontalGradient(listOf(Color(0xFF6D4AFF), Color(0xFFFF7A59))), RoundedCornerShape(16.dp))
                .component(node)
                .padding(20.dp),
        ) {
            Column {
                Text(node.text("title"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(node.text("subtitle"), color = Color.White.copy(alpha = 0.85f))
            }
        }
    },
    "rail" to { node ->
        val items = node.items("items")
        if (items.isNotEmpty()) Column {
            Text(node.text("title"), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp).component(node, action = null))
            Spacer(Modifier.height(8.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(items, key = { it["id"].toString() }) {
                    Poster(it, Modifier.size(width = 120.dp, height = 172.dp).component(node, element = it, action = node["onItemTap"]))
                }
            }
        }
    },
    "grid" to { node ->
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 3) {
            for (item in node.items("items")) {
                Poster(item, Modifier.weight(1f).aspectRatio(0.7f).component(node, element = item, action = node["onItemTap"]))
            }
        }
    },
    "hero" to { node ->
        val colour = colourOf(node.text("genre"))
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Brush.verticalGradient(listOf(colour, Ink))).component(node, action = null)) {
            Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                Text(node.text("genre").uppercase(), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, letterSpacing = 1.5.sp)
                Text(node.text("title"), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    },
    "facts" to { node ->
        FlowRow(Modifier.padding(horizontal = 16.dp).component(node, action = null), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (fact in node.items("items")) Text("${fact.text("value")} ${fact.text("label")}", color = Dim)
        }
    },
    "button" to { node ->
        val perform = rememberPerform()
        val progress = (node["progress"] as? Number)?.toFloat() ?: 0f
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { perform(node["onTap"], node) },
                colors = if (node["style"] == "warning") ButtonDefaults.buttonColors(containerColor = Color(0xFFFF7A59)) else ButtonDefaults.buttonColors(),
                modifier = Modifier.fillMaxWidth().component(node, action = null),
            ) {
                Text(node.text("label") + if (progress > 0) " · ${(progress * 100).toInt()}%" else if (node["detail"] != null) " · ${node.text("detail")}" else "")
            }
            if (progress > 0) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
    },
    "chips" to { node ->
        val perform = rememberPerform()
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(node.text("title").uppercase(), color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, modifier = Modifier.component(node, action = null))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in node.items("options")) FilterChip(
                    selected = option["selected"] == true,
                    onClick = { perform(node["onTap"], option) },
                    label = { Text(option.text("label")) },
                )
            }
        }
    },
    "searchField" to { node ->
        val perform = rememberPerform()
        var text by remember { mutableStateOf(node.text("text")) }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; perform(node["onChange"], it) },
            placeholder = { Text(node.text("placeholder")) },
            singleLine = true,
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        )
    },
    "text" to { node ->
        Text(node.text("text"), color = if (node["style"] == "dim") Dim else Color.White, modifier = Modifier.padding(horizontal = 16.dp).component(node, action = null))
    },
    "title" to { node ->
        Text(node.text("text"), fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp).component(node, action = null))
    },
)

@Composable
private fun Poster(item: Map<*, *>, modifier: Modifier) {
    val colour = colourOf(item.text("genre"))
    val progress = (item["progress"] as? Number)?.toFloat() ?: 0f
    Box(modifier.background(Brush.verticalGradient(listOf(colour, colour.copy(alpha = 0.2f))), RoundedCornerShape(10.dp)).padding(10.dp)) {
        Column(Modifier.fillMaxSize()) {
            Text(item.text("genre"), fontSize = 10.sp, color = Color.White.copy(alpha = 0.75f))
            Spacer(Modifier.weight(1f))
            Text(item.text("title"), fontWeight = FontWeight.Bold, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (progress > 0) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(3.dp), color = Color.White)
            }
        }
    }
}
