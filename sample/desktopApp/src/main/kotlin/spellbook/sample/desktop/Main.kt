package spellbook.sample.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import spellbook.sample.SampleApp

/** The app in a phone-sized window, with the inspector unless run with -Dspellbook.debug=false. */
fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Spellbook TV", state = rememberWindowState(width = 430.dp, height = 900.dp)) {
        SampleApp(debug = System.getProperty("spellbook.debug") != "false")
    }
}
