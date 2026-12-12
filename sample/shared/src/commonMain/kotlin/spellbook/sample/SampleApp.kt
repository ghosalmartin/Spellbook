package spellbook.sample

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import spellbook.compose.Back
import spellbook.compose.PerformanceOverlay
import spellbook.compose.Render
import spellbook.compose.Spellbook
import spellbook.compose.SpellbookProvider
import spellbook.compose.parseJson
import spellbook.compose.rememberBack
import spellbook.compose.route
import spellbook.compose.valueAt
import spellbook.sample.server.startFakeServer

/**
 * Content pushed while the app runs, in debug builds: a JSON object of routes and what to put at each, as a server
 * would send new content. On Android, `adb shell am broadcast` delivers them.
 */
object DebugPushes {
    val pushes = MutableSharedFlow<String>(extraBufferCapacity = 64)
}

/**
 * The whole app: it connects to the server and draws the component `app`, as content defines it for [platform]. It
 * knows no screen, layout, colour or action. [debug] turns on the inspector, the performance overlay and pushes.
 * [back] is given the way to go back, for the platform to connect to its own back gesture, button or key.
 */
/** The latest event tracked, and how many so far, in debug builds. */
@Composable
private fun LatestEvent() {
    val analytics = valueAt("analytics") as? Map<*, *> ?: return
    val latest = (analytics["events"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: return
    Text(
        "#${analytics["count"]} ${latest["event"]} ${latest.filterKeys { it != "event" }.values.joinToString(" ")}",
        color = Color(0xFFFFD27C), fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 1,
        modifier = Modifier.padding(horizontal = 6.dp).widthIn(max = 260.dp).background(Color(0xCC000000), RoundedCornerShape(6.dp)).padding(6.dp),
    )
}

@Composable
fun SampleApp(platform: String, debug: Boolean, back: @Composable (Back) -> Unit = {}) {
    MaterialTheme(colorScheme = darkColorScheme()) {
        // The computing runs off the main thread, for as long as the app is showing.
        val work = remember { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
        DisposableEffect(work) { onDispose { work.cancel() } }
        val spellbook by produceState<Spellbook?>(null, work) { value = startFakeServer(work) }
        when (val ready = spellbook) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> {
                if (debug) LaunchedEffect(ready) {
                    DebugPushes.pushes.collect { text ->
                        runCatching { parseJson(text) as Map<*, *> }.getOrNull()?.forEach { (path, value) -> ready.set(route(path.toString()), value) }
                    }
                }
                SpellbookProvider(ready, platform, debug) {
                    back(rememberBack())
                    Render(mapOf("type" to "app"))
                    if (debug) Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopEnd) {
                        Column(horizontalAlignment = Alignment.End) {
                            PerformanceOverlay()
                            LatestEvent()
                        }
                    }
                }
            }
        }
    }
}
