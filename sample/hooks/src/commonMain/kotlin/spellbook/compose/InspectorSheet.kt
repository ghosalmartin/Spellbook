package spellbook.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import spellbook.Compute
import spellbook.reactive.Computed

private object Unread

/** What the store holds behind a long-pressed component, and what it computes to, live. */
@Composable
internal fun InspectorSheet(inspector: Inspector) {
    val route = inspector.route ?: return
    val spellbook = LocalSpellbook.current
    val stored by produceState<Any?>(Unread, route) { spellbook.stored(route).collect { value = it } }
    val computed = computed(reading(route))
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable { inspector.route = null }, contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.7f)
                .background(Color(0xFF12151C), RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .clickable(enabled = false) {}
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("INSPECTOR · DEBUG BUILDS ONLY", color = Color(0xFF8A93A6), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    Text(route.joinToString("."), color = Color(0xFF8AB4FF), fontFamily = FontFamily.Monospace, fontSize = 15.sp)
                }
                TextButton(onClick = { inspector.route = null }) { Text("Close") }
            }
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val expression = stored is Map<*, *> && Compute.RETURNS in (stored as Map<*, *>)
                Label(if (expression) "In the store: an expression" else "In the store")
                Code(if (stored === Unread) "…" else stored?.pretty() ?: "nothing")
                if (expression) {
                    Label("Computes to, live")
                    Code(
                        when (computed) {
                            is Computed.Value -> computed.value.pretty().let { if (it.length > 4_000) it.take(4_000) + "\n…" else it }
                            is Computed.Loading -> "loading: ${computed.exception.message}"
                            is Computed.Failed -> "failed: ${computed.exception.message}"
                            null -> "…"
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text.uppercase(), color = Color(0xFF8A93A6), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 10.dp))
}

@Composable
private fun Code(text: String) {
    Text(
        text, color = Color(0xFFCFD6E4), fontFamily = FontFamily.Monospace, fontSize = 11.sp,
        modifier = Modifier.fillMaxWidth().background(Color(0xFF0B0D12), RoundedCornerShape(8.dp)).padding(10.dp),
    )
}

@OptIn(ExperimentalSerializationApi::class)
private val json = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

private fun Any?.toJson(): JsonElement = when (this) {
    null -> JsonNull
    is Map<*, *> -> JsonObject(entries.associate { (k, v) -> k.toString() to v.toJson() })
    is List<*> -> JsonArray(map { it.toJson() })
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    else -> JsonPrimitive(toString())
}

internal fun Any?.pretty(): String = json.encodeToString(JsonElement.serializer(), toJson())
