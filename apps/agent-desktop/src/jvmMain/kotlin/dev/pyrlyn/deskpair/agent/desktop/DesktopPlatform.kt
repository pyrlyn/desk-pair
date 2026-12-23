package dev.pyrlyn.deskpair.agent.desktop

import dev.pyrlyn.deskpair.agent.AgentPlatform
import dev.pyrlyn.deskpair.agent.EncodedFrame
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.StreamPause

/** The part of the Agent platform that Windows, X11 and Wayland share. */
internal abstract class DesktopPlatform : AgentPlatform, InputSink {
    private val input by lazy { RemoteInput(this) }
    private var streamer: ScreenStreamer? = null

    protected abstract fun open(displayId: Long): ScreenSource

    override val captureDenied: String get() = "This computer did not allow DeskPair Agent to share the screen"

    // Neither system has a switch to read; a refusal shows up when capture starts.
    override fun screenRecordingAllowed(): Boolean = true
    override fun accessibilityAllowed(): Boolean = true

    override fun startStream(displayId: Long, onFrame: (EncodedFrame) -> Unit, onStatus: (StreamPause?) -> Unit) {
        stopStream()
        streamer = ScreenStreamer({ open(displayId) }, onFrame, onStatus)
    }

    override fun stopStream() {
        streamer?.stop()
        streamer = null
    }

    override fun requestKeyframe() {
        streamer?.requestKeyframe()
    }

    override fun inject(message: Message): Unit = input.inject(message)

    override fun releaseInput(): Unit = input.releaseAll()
}

internal fun Monitor.info(): DisplayInfo = DisplayInfo(id, name, width, height, width, height)

/** The desktop pixel under a point of this monitor. Points outside it land on its edge. */
internal fun Monitor.toDesktop(px: Double, py: Double): Pair<Int, Int> =
    x + px.toInt().coerceIn(0, width - 1) to y + py.toInt().coerceIn(0, height - 1)

internal fun currentPlatform(): DesktopPlatform {
    val os = System.getProperty("os.name")
    return when {
        os.startsWith("Windows") -> WindowsPlatform()
        !os.startsWith("Linux") -> error("DeskPair Agent for $os is another program; this one is for Windows and Linux")
        // Under Wayland DISPLAY is set too, but X11 capture there sees only X11 windows.
        System.getenv("XDG_SESSION_TYPE") == "wayland" || !System.getenv("WAYLAND_DISPLAY").isNullOrEmpty() -> WaylandPlatform()
        !System.getenv("DISPLAY").isNullOrEmpty() -> X11Platform()
        else -> error("DeskPair Agent needs a graphical session: neither WAYLAND_DISPLAY nor DISPLAY is set")
    }
}
