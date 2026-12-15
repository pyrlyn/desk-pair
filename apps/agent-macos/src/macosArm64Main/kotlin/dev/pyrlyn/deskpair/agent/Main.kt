@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package dev.pyrlyn.deskpair.agent

import androidx.compose.ui.window.Window
import deskpair.agent.media.DPDisplay
import deskpair.agent.media.DPInput
import deskpair.agent.media.DPMedia
import deskpair.agent.media.DPScreenStreamer
import dev.pyrlyn.deskpair.desktop.FileActions
import dev.pyrlyn.deskpair.desktop.acceptFileDrops
import dev.pyrlyn.deskpair.desktop.diskTransfers
import dev.pyrlyn.deskpair.desktop.offerPaths
import dev.pyrlyn.deskpair.desktop.receiveDirectory
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.KeyEvent
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.Modifier
import dev.pyrlyn.deskpair.protocol.MouseButton
import dev.pyrlyn.deskpair.protocol.PointerButton
import dev.pyrlyn.deskpair.protocol.PointerMove
import dev.pyrlyn.deskpair.protocol.Scroll
import dev.pyrlyn.deskpair.protocol.StreamPause
import dev.pyrlyn.deskpair.transport.HostEndpoint
import dev.pyrlyn.deskpair.transport.TransportIdentity
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.AppKit.NSApplication
import platform.Foundation.NSData
import platform.Foundation.NSHost
import platform.posix.getenv
import platform.posix.memcpy
import kotlin.time.TimeSource

private const val WINDOW_TITLE = "DeskPair Agent"

/** Longest side of the encoded image; bounds bandwidth on Retina displays. */
private const val MAX_STREAM_PIXELS = 1920

public fun main() {
    val app = NSApplication.sharedApplication()
    val scope = MainScope()
    val started = TimeSource.Monotonic.markNow()
    val clock = { started.elapsedNow().inWholeMilliseconds }
    val support = "${getenv("HOME")?.toKString() ?: "/tmp"}/Library/Application Support/DeskPair Agent"
    val name = NSHost.currentHost().localizedName ?: "This Mac"
    val identity = TransportIdentity.loadOrCreate("$support/identity", name)
    val platform = MacAgentPlatform()
    val controller = AgentController(scope, identity.peer, clock, platform, { send -> diskTransfers(isClient = false, send) })
    val endpoint = HostEndpoint(identity)

    var accepting = false
    fun share(enabled: Boolean) {
        controller.setSharing(enabled)
        endpoint.setAdvertising(enabled)
        if (enabled && !accepting) {
            accepting = true
            scope.launch(Dispatchers.Default) {
                while (isActive && endpoint.localPort() != null) {
                    // A failed handshake (a stranger, a wrong key) only drops that connection.
                    val link = try { endpoint.acceptHandshake() } catch (e: Exception) { null }
                    if (link != null) withContext(Dispatchers.Main) { controller.attach(link.connection) }
                }
                withContext(Dispatchers.Main) { accepting = false }
            }
        }
    }

    val files = object : FileActions {
        override fun send(paths: List<String>) = controller.sendFiles { offerPaths(it, paths) }
        override fun accept(id: Long) = controller.acceptFile(id)
        override fun decline(id: Long) = controller.declineFile(id)
        override fun cancel(id: Long) = controller.cancelFile(id)
    }
    val permissions = object : Permissions {
        override fun screenRecording() = DPMedia.screenRecordingAllowed()
        override fun accessibility() = DPMedia.accessibilityAllowedPrompting(false)
        override fun requestScreenRecording() = DPMedia.requestScreenRecording()
        override fun requestAccessibility() {
            DPMedia.accessibilityAllowedPrompting(true)
        }
    }
    scope.launch {
        // The Compose window appears a moment after Window() returns.
        while (!acceptFileDrops(WINDOW_TITLE) { files.send(it) }) delay(100)
    }
    Window(title = WINDOW_TITLE) {
        AgentApp(
            controller,
            identity.peer,
            permissions,
            files,
            receiveDirectory(),
            onSharing = ::share,
        )
    }
    app.run()
}

/** ScreenCaptureKit, VideoToolbox and CGEvent through the first-party wrapper. */
private class MacAgentPlatform : AgentPlatform {
    private val input = DPInput()
    private var streamer: DPScreenStreamer? = null

    override fun displays(): List<DisplayInfo> = DPMedia.displays().orEmpty().filterIsInstance<DPDisplay>().map {
        DisplayInfo(it.displayID.toLong(), it.name, it.widthPoints, it.heightPoints, it.pixelWidth, it.pixelHeight)
    }

    override fun screenRecordingAllowed() = DPMedia.screenRecordingAllowed()
    override fun accessibilityAllowed() = DPMedia.accessibilityAllowedPrompting(false)

    override fun startStream(displayId: Long, onFrame: (EncodedFrame) -> Unit, onStatus: (StreamPause?) -> Unit) {
        stopStream()
        val s = DPScreenStreamer(
            displayID = displayId.toUInt(),
            maxPixels = MAX_STREAM_PIXELS,
            onFrame = { data, key, w, h, micros -> data?.let { onFrame(EncodedFrame(it.toByteArray(), key, w, h, micros)) } },
            onStatus = { state ->
                onStatus(
                    when (state) {
                        0 -> null
                        1 -> StreamPause.PERMISSION_DENIED
                        3 -> StreamPause.DISPLAY_REMOVED
                        else -> StreamPause.INTERRUPTED
                    },
                )
            },
        )
        streamer = s
        s.start()
    }

    override fun stopStream() {
        streamer?.stop()
        streamer = null
    }

    override fun requestKeyframe() {
        streamer?.requestKeyframe()
    }

    override fun inject(message: Message) {
        when (message) {
            is PointerMove -> input.moveToX(message.x, message.y, message.displayId.toUInt())
            is PointerButton -> input.button(
                when (message.button) {
                    MouseButton.LEFT -> 0
                    MouseButton.RIGHT -> 1
                    MouseButton.MIDDLE -> 2
                },
                message.pressed, message.clickCount, message.x, message.y, message.displayId.toUInt(),
            )
            is Scroll -> input.scrollX(message.deltaX, message.deltaY, message.precise)
            is KeyEvent -> input.key(message.keyCode.toUShort(), message.pressed, cgFlags(message.modifiers))
            else -> Unit
        }
    }

    override fun releaseInput() {
        input.releaseAll()
    }
}

private fun cgFlags(modifiers: Set<Modifier>): ULong = modifiers.fold(0uL) { acc, m ->
    acc or when (m) {
        Modifier.CAPS_LOCK -> 0x10000uL
        Modifier.SHIFT -> 0x20000uL
        Modifier.CONTROL -> 0x40000uL
        Modifier.OPTION -> 0x80000uL
        Modifier.COMMAND -> 0x100000uL
        Modifier.FUNCTION -> 0x800000uL
    }
}

private fun NSData.toByteArray(): ByteArray {
    val n = length.toInt()
    val out = ByteArray(n)
    if (n > 0) out.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    return out
}
