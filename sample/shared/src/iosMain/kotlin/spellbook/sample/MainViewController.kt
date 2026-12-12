package spellbook.sample

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController
import kotlin.experimental.ExperimentalNativeApi

/** The app for iOS, with the inspector in debug builds only. */
@OptIn(ExperimentalNativeApi::class)
fun MainViewController(): UIViewController = ComposeUIViewController { SampleApp("ios", debug = Platform.isDebugBinary) }
