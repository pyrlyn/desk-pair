package dev.pyrlyn.deskpair.client

import androidx.compose.ui.window.Window
import kotlin.time.TimeSource
import kotlinx.coroutines.MainScope
import platform.AppKit.NSApplication

public fun main() {
    val app = NSApplication.sharedApplication()
    val scope = MainScope()
    val started = TimeSource.Monotonic.markNow()
    val clock = { started.elapsedNow().inWholeMilliseconds }
    val controller = startClient(scope, clock)
    Window(title = "DeskPair Client") {
        App(controller)
    }
    app.run()
}
