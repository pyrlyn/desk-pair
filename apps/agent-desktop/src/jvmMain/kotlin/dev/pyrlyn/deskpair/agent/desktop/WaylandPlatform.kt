package dev.pyrlyn.deskpair.agent.desktop

import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.MouseButton
import java.util.concurrent.Executors

private const val DISPLAY_ID = 1L
private const val BUTTON_LEFT = 0x110
private const val BUTTON_RIGHT = 0x111
private const val BUTTON_MIDDLE = 0x112

/** What libinput reports for one notch of a common wheel. */
private const val AXIS_PER_NOTCH = 15.0

/**
 * Screen and input through the desktop portals, the only way Wayland offers. The person at the
 * computer picks the screen in the desktop's own dialog each time viewing starts, so the Agent can
 * list just one display, whose size is known only after that.
 */
internal class WaylandPlatform : DesktopPlatform() {
    @Volatile
    private var session: PortalSession? = null

    @Volatile
    private var size = 1920 to 1080

    // Every event is a D-Bus round trip; a slow desktop must not freeze the Agent's window.
    private val sender = Executors.newSingleThreadExecutor { Thread(it, "deskpair-input").apply { isDaemon = true } }

    override val inputDenied: String?
        get() = session?.takeIf { !it.takesInput }?.let { "Only the picture is shared: this computer did not allow remote input" }

    override fun displays(): List<DisplayInfo> =
        listOf(DisplayInfo(DISPLAY_ID, "Shared screen", size.first, size.second, size.first, size.second))

    override fun open(displayId: Long): ScreenSource {
        val opened = PortalSession.open()
        try {
            val source = PipeWireSource(opened) {
                if (session === opened) session = null
                opened.close()
            }
            opened.size?.let { size = it }
            session = opened
            return source
        } catch (t: Throwable) {
            opened.close()
            throw t
        }
    }

    override fun move(displayId: Long, x: Double, y: Double) {
        val (width, height) = size
        send { move(x.coerceIn(0.0, width - 1.0), y.coerceIn(0.0, height - 1.0)) }
    }

    override fun button(button: MouseButton, pressed: Boolean) {
        val code = when (button) {
            MouseButton.LEFT -> BUTTON_LEFT
            MouseButton.RIGHT -> BUTTON_RIGHT
            MouseButton.MIDDLE -> BUTTON_MIDDLE
        }
        send { button(code, pressed) }
    }

    override fun scroll(right: Double, up: Double): Unit = send { scroll(right * AXIS_PER_NOTCH, -up * AXIS_PER_NOTCH) }

    override fun key(evdev: Int, pressed: Boolean): Unit = send { key(evdev, pressed) }

    private fun send(event: PortalSession.() -> Unit) {
        val to = session ?: return
        sender.execute {
            try {
                to.event()
            } catch (e: Exception) {
                // The session may close between the check and the call; the picture's status tells the user.
                if (!to.closedBySystem) System.err.println("DeskPair: input was not accepted: ${e.message}")
            }
        }
    }
}
