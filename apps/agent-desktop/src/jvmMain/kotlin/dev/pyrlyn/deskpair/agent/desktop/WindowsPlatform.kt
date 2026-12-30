package dev.pyrlyn.deskpair.agent.desktop

import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.MouseButton
import dev.pyrlyn.deskpair.protocol.StreamPause
import kotlin.math.roundToInt

private const val MOVE = 0x0001
private const val LEFT_DOWN = 0x0002
private const val LEFT_UP = 0x0004
private const val RIGHT_DOWN = 0x0008
private const val RIGHT_UP = 0x0010
private const val MIDDLE_DOWN = 0x0020
private const val MIDDLE_UP = 0x0040
private const val WHEEL = 0x0800
private const val HORIZONTAL_WHEEL = 0x1000
private const val VIRTUAL_DESKTOP = 0x4000
private const val ABSOLUTE = 0x8000

/** SendInput measures the whole desktop as 0..65535 in both directions. */
private const val ABSOLUTE_RANGE = 65535L
private const val WHEEL_DELTA = 120

/** Screen through GDI, input through SendInput. The Java launcher is DPI aware, so all pixels are physical. */
internal class WindowsPlatform : DesktopPlatform() {
    private val user32 = User32.INSTANCE
    private val horizontal = StepCounter()
    private val vertical = StepCounter()

    private fun monitors(): List<Monitor> {
        val found = mutableListOf<Monitor>()
        user32.EnumDisplayMonitors(null, null, { handle, _, _, _ ->
            val info = WinUser.MONITORINFOEX()
            if (user32.GetMonitorInfo(handle, info).booleanValue()) {
                // `\\.\DISPLAY2` keeps its number while the handle changes with every new layout.
                val device = String(info.szDevice).trimEnd('\u0000')
                val number = device.takeLastWhile(Char::isDigit).toLongOrNull() ?: (found.size + 1L)
                val r = info.rcMonitor
                found += Monitor(number, "Display $number", r.left, r.top, r.right - r.left, r.bottom - r.top)
            }
            1
        }, WinDef.LPARAM(0))
        return found
    }

    override fun displays(): List<DisplayInfo> = monitors().map(Monitor::info)

    override fun open(displayId: Long): ScreenSource {
        fun find() = monitors().find { it.id == displayId }
        val area = find() ?: throw CaptureStopped(StreamPause.DISPLAY_REMOVED, retry = true, "the display is gone")
        return GrabSource("gdigrab", "desktop", area, mapOf("offset_x" to "${area.x}", "offset_y" to "${area.y}"), ::find)
    }

    override fun move(displayId: Long, x: Double, y: Double) {
        val (px, py) = monitors().find { it.id == displayId }?.toDesktop(x, y) ?: return
        fun scaled(at: Int, startMetric: Int, sizeMetric: Int): Int {
            val size = user32.GetSystemMetrics(sizeMetric).coerceAtLeast(2)
            return absoluteCoordinate(at - user32.GetSystemMetrics(startMetric), size)
        }
        mouse(
            MOVE or ABSOLUTE or VIRTUAL_DESKTOP,
            scaled(px, WinUser.SM_XVIRTUALSCREEN, WinUser.SM_CXVIRTUALSCREEN),
            scaled(py, WinUser.SM_YVIRTUALSCREEN, WinUser.SM_CYVIRTUALSCREEN),
        )
    }

    override fun button(button: MouseButton, pressed: Boolean): Unit = mouse(
        when (button) {
            MouseButton.LEFT -> if (pressed) LEFT_DOWN else LEFT_UP
            MouseButton.RIGHT -> if (pressed) RIGHT_DOWN else RIGHT_UP
            MouseButton.MIDDLE -> if (pressed) MIDDLE_DOWN else MIDDLE_UP
        },
    )

    override fun scroll(right: Double, up: Double) {
        val h = horizontal.add(right * WHEEL_DELTA)
        val v = vertical.add(up * WHEEL_DELTA)
        if (h != 0) mouse(HORIZONTAL_WHEEL, data = h)
        if (v != 0) mouse(WHEEL, data = v)
    }

    override fun key(evdev: Int, pressed: Boolean) {
        val scan = windowsScanCode(evdev) ?: return
        send(WinUser.INPUT.INPUT_KEYBOARD) {
            setType("ki")
            ki.wScan = WinDef.WORD(scan.code.toLong())
            ki.dwFlags = WinDef.DWORD(
                (
                    WinUser.KEYBDINPUT.KEYEVENTF_SCANCODE or
                        (if (scan.extended) WinUser.KEYBDINPUT.KEYEVENTF_EXTENDEDKEY else 0) or
                        (if (pressed) 0 else WinUser.KEYBDINPUT.KEYEVENTF_KEYUP)
                    ).toLong(),
            )
        }
    }

    private fun mouse(flags: Int, x: Int = 0, y: Int = 0, data: Int = 0) = send(WinUser.INPUT.INPUT_MOUSE) {
        setType("mi")
        mi.dx = WinDef.LONG(x.toLong())
        mi.dy = WinDef.LONG(y.toLong())
        mi.mouseData = WinDef.DWORD(data.toLong())
        mi.dwFlags = WinDef.DWORD(flags.toLong())
    }

    private fun send(type: Int, fill: WinUser.INPUT.INPUT_UNION.() -> Unit) {
        val input = WinUser.INPUT()
        input.type = WinDef.DWORD(type.toLong())
        input.input.fill()
        @Suppress("UNCHECKED_CAST")
        user32.SendInput(WinDef.DWORD(1), arrayOf(input), input.size())
    }
}

/** Where pixel [offset] of a desktop [size] pixels wide lies in SendInput's own units. */
internal fun absoluteCoordinate(offset: Int, size: Int): Int =
    (offset.toDouble() * ABSOLUTE_RANGE / (size - 1)).roundToInt()
