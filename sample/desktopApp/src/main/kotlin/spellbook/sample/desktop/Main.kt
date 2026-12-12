package spellbook.sample.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import spellbook.sample.SampleApp

/** The app in a desktop window, laid out as content says desktops are, with the inspector unless run with -Dspellbook.debug=false. */
fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Spellbook TV", state = rememberWindowState(width = 1200.dp, height = 800.dp)) {
        SampleApp("desktop", debug = System.getProperty("spellbook.debug") != "false")
    }
}
