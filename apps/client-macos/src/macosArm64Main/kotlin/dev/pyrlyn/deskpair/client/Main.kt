package dev.pyrlyn.deskpair.client

import androidx.compose.ui.window.Window
import dev.pyrlyn.deskpair.desktop.acceptFileDrops
import kotlin.time.TimeSource
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.AppKit.NSApplication

private const val WINDOW_TITLE = "DeskPair Client"

public fun main() {
    val app = NSApplication.sharedApplication()
    val scope = MainScope()
    val started = TimeSource.Monotonic.markNow()
    val clock = { started.elapsedNow().inWholeMilliseconds }
    val runtime = startClient(scope, clock)
    scope.launch {
        // The Compose window appears a moment after Window() returns.
        while (!acceptFileDrops(WINDOW_TITLE) { runtime.deps.files.send(it) }) delay(100)
    }
    Window(title = WINDOW_TITLE) {
        App(runtime.controller, runtime.deps)
    }
    app.run()
}
