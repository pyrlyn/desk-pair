package dev.pyrlyn.deskpair.agent.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.unix.X11
import com.sun.jna.ptr.IntByReference
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.MouseButton
import dev.pyrlyn.deskpair.protocol.StreamPause
import kotlin.math.abs

/** X keycodes are evdev codes shifted by the eight that the protocol reserves. */
private const val X_KEYCODE_OFFSET = 8
private const val WHEEL_UP = 4
private const val WHEEL_DOWN = 5
private const val WHEEL_LEFT = 6
private const val WHEEL_RIGHT = 7

/** JNA's own X11 binding stops short of RandR. */
@Suppress("FunctionName")
internal interface Xrandr : Library {
    fun XRRGetMonitors(display: X11.Display, window: X11.Window, active: Boolean, count: IntByReference): Pointer?
    fun XRRFreeMonitors(monitors: Pointer)
}

@Structure.FieldOrder("name", "primary", "automatic", "outputCount", "x", "y", "width", "height", "mmWidth", "mmHeight", "outputs")
internal class XrrMonitorInfo() : Structure() {
    @JvmField var name = NativeLong(0)
    @JvmField var primary = 0
    @JvmField var automatic = 0
    @JvmField var outputCount = 0
    @JvmField var x = 0
    @JvmField var y = 0
    @JvmField var width = 0
    @JvmField var height = 0
    @JvmField var mmWidth = 0
    @JvmField var mmHeight = 0
    @JvmField var outputs: Pointer? = null

    constructor(at: Pointer) : this() {
        useMemory(at)
        read()
    }
}

/** Screen through XCB, input through XTest. */
internal class X11Platform : DesktopPlatform() {
    private val x11 = X11.INSTANCE
    private val xtest = X11.XTest.INSTANCE
    private val xrandr = Native.load("Xrandr", Xrandr::class.java)
    private val display = x11.XOpenDisplay(null) ?: error("cannot open the X display")
    private val now = NativeLong(0)
    private val horizontal = StepCounter()
    private val vertical = StepCounter()

    // The capture thread checks the layout while the UI thread sends input over the same connection.
    private val lock = Any()

    private fun monitors(): List<Monitor> = synchronized(lock) {
        val count = IntByReference()
        val list = xrandr.XRRGetMonitors(display, x11.XDefaultRootWindow(display), true, count) ?: return emptyList()
        try {
            val size = XrrMonitorInfo().size().toLong()
            (0 until count.value).map { i ->
                val m = XrrMonitorInfo(list.share(i * size))
                val name = x11.XGetAtomName(display, X11.Atom(m.name.toLong())) ?: "Display ${i + 1}"
                Monitor(m.name.toLong(), name, m.x, m.y, m.width, m.height)
            }
        } finally {
            xrandr.XRRFreeMonitors(list)
        }
    }

    override fun displays(): List<DisplayInfo> = monitors().map(Monitor::info)

    override fun open(displayId: Long): ScreenSource {
        fun find() = monitors().find { it.id == displayId }
        val area = find() ?: throw CaptureStopped(StreamPause.DISPLAY_REMOVED, retry = true, "the display is gone")
        return GrabSource("x11grab", "${System.getenv("DISPLAY")}+${area.x},${area.y}", area, emptyMap(), ::find)
    }

    override fun move(displayId: Long, x: Double, y: Double) {
        val (px, py) = monitors().find { it.id == displayId }?.toDesktop(x, y) ?: return
        send { xtest.XTestFakeMotionEvent(display, -1, px, py, now) }
    }

    override fun button(button: MouseButton, pressed: Boolean): Unit = send {
        val number = when (button) {
            MouseButton.LEFT -> 1
            MouseButton.MIDDLE -> 2
            MouseButton.RIGHT -> 3
        }
        xtest.XTestFakeButtonEvent(display, number, pressed, now)
    }

    override fun scroll(right: Double, up: Double) {
        click(horizontal.add(right), WHEEL_RIGHT, WHEEL_LEFT)
        click(vertical.add(up), WHEEL_UP, WHEEL_DOWN)
    }

    override fun key(evdev: Int, pressed: Boolean): Unit = send {
        xtest.XTestFakeKeyEvent(display, evdev + X_KEYCODE_OFFSET, pressed, now)
    }

    /** X has no wheel events: each notch is a click of a button of its own. */
    private fun click(steps: Int, positive: Int, negative: Int) = send {
        repeat(abs(steps)) {
            for (pressed in listOf(true, false)) {
                xtest.XTestFakeButtonEvent(display, if (steps > 0) positive else negative, pressed, now)
            }
        }
    }

    private fun send(events: () -> Unit): Unit = synchronized(lock) {
        events()
        x11.XFlush(display)
    }
}
