package dev.pyrlyn.deskpair.client

import androidx.compose.ui.window.Window
import dev.pyrlyn.deskpair.protocol.PeerId
import dev.pyrlyn.deskpair.session.InMemoryTrustStore
import dev.pyrlyn.deskpair.session.Peer
import kotlin.time.TimeSource
import kotlinx.coroutines.MainScope
import platform.AppKit.NSApplication
import platform.Foundation.NSHost

public fun main() {
    val app = NSApplication.sharedApplication()
    val scope = MainScope()
    val started = TimeSource.Monotonic.markNow()
    val clock = { started.elapsedNow().inWholeMilliseconds }
    // A placeholder key until the transport owns real device keys.
    val self = Peer(PeerId("c".repeat(64)), NSHost.currentHost().localizedName ?: "This Mac")
    val hosts = SimulatedHost(scope, clock, self.id).entries()
    val controller = ClientController(scope, self, InMemoryTrustStore(), clock, hosts)
    Window(title = "DeskPair Client") {
        App(controller)
    }
    app.run()
}
