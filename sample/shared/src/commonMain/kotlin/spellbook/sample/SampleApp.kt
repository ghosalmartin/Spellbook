package spellbook.sample

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import spellbook.compose.LocalRenderers
import spellbook.compose.RenderScreen
import spellbook.compose.Spellbook
import spellbook.compose.SpellbookProvider
import spellbook.compose.currentScreen
import spellbook.compose.parseJson
import spellbook.compose.rememberPerform
import spellbook.compose.route
import spellbook.sample.components.Accent
import spellbook.sample.components.Ink
import spellbook.sample.components.Panel
import spellbook.sample.components.streamingComponents
import spellbook.sample.server.startFakeServer

/**
 * Content pushed while the app runs, in debug builds: a JSON object of routes and what to put at each, as a server
 * would send new content. On Android, `adb shell am broadcast` delivers them.
 */
object DebugPushes {
    val pushes = MutableSharedFlow<String>(extraBufferCapacity = 64)
}

/**
 * The whole app. It knows no screen, rail, button or tab: it connects to the server, then draws whatever screen
 * `session.tab` and `session.stack` point to, with the tab bar from `screens.shell`, using the components library.
 * Everything else is content. [debug] turns on the inspector, on a long press, and content pushes.
 */
@Composable
fun SampleApp(debug: Boolean) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Ink, surface = Panel)) {
        Surface(Modifier.fillMaxSize(), color = Ink) {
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
                    SpellbookProvider(ready, debug) {
                        CompositionLocalProvider(LocalRenderers provides streamingComponents) { Shell() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Shell() {
    val (current, canGoBack) = currentScreen()
    val perform = rememberPerform()
    Scaffold(containerColor = Ink, bottomBar = { RenderScreen("screens.shell") }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            AnimatedContent(current, transitionSpec = { fadeIn() togetherWith fadeOut() }) { screen ->
                if (screen != null) RenderScreen("screens.$screen")
            }
            if (canGoBack) TextButton(onClick = { perform(mapOf("back" to true), null) }, modifier = Modifier.padding(4.dp)) {
                Text("‹ Back", color = Color.White, fontSize = 16.sp)
            }
        }
    }
}
