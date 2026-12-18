package dev.pyrlyn.deskpair.client

import dev.pyrlyn.deskpair.protocol.Bounds
import dev.pyrlyn.deskpair.protocol.KeyEvent
import dev.pyrlyn.deskpair.protocol.Modifier
import dev.pyrlyn.deskpair.protocol.MouseButton
import dev.pyrlyn.deskpair.protocol.PointerButton
import dev.pyrlyn.deskpair.protocol.PointerMove
import dev.pyrlyn.deskpair.protocol.Scroll
import dev.pyrlyn.deskpair.session.ClientState
import kotlin.math.abs

/**
 * Decides which local input goes to the remote Mac. Input is forwarded only while the pointer is
 * over the remote picture and control is granted. Leaving the picture hands the pointer and the
 * keyboard back to this Mac and makes the host release whatever it still holds.
 */
public class InputForwarder(
    private val controller: ClientController,
    private val clock: () -> Long,
) {
    /** True while local keys and pointer events go to the remote Mac. */
    public var forwarding: Boolean = false
        private set

    private val held = mutableSetOf<MouseButton>()
    private var lastClick: Click? = null

    private data class Click(val button: MouseButton, val x: Double, val y: Double, val at: Long, val count: Int)

    private fun active(): ClientState.Active? =
        (controller.ui.value.session as? ClientState.Active)?.takeIf { it.canControl }

    /** The pointer entered the remote picture at display point ([x], [y]). */
    public fun enter(displayId: Long, x: Double, y: Double) {
        if (active() == null) return
        forwarding = true
        move(displayId, x, y)
    }

    /** The pointer reached the picture's edge, or the window lost focus. */
    public fun leave() {
        if (!forwarding) return
        forwarding = false
        held.clear()
        controller.releaseInput()
    }

    public fun move(displayId: Long, x: Double, y: Double) {
        if (!forwarding) return
        controller.input { PointerMove(it, displayId, x, y) }
    }

    public fun button(displayId: Long, x: Double, y: Double, button: MouseButton, pressed: Boolean) {
        if (!forwarding) return
        if (pressed) held += button else if (!held.remove(button)) return
        val count = if (pressed) clickCount(button, x, y) else lastClick?.count ?: 1
        controller.input { PointerButton(it, displayId, x, y, button, pressed, count) }
    }

    /** [dx] and [dy] are in lines unless [precise], as a trackpad reports pixels. */
    public fun scroll(dx: Double, dy: Double, precise: Boolean) {
        if (!forwarding || (dx == 0.0 && dy == 0.0)) return
        controller.input { Scroll(it, dx, dy, precise) }
    }

    /**
     * A local key event with its macOS key code and NSEvent modifier flags. Returns true when it
     * went to the remote Mac, so the caller keeps it from this Mac's own windows.
     */
    public fun key(keyCode: Int, pressed: Boolean, flags: Long): Boolean {
        if (!forwarding || active() == null || keyCode !in 0..Bounds.MAX_KEY_CODE) return false
        controller.input { KeyEvent(it, keyCode, pressed, modifiers(flags)) }
        return true
    }

    private fun clickCount(button: MouseButton, x: Double, y: Double): Int {
        val now = clock()
        val prev = lastClick
        val count = if (
            prev != null && prev.button == button && now - prev.at <= DOUBLE_CLICK_MILLIS &&
            abs(prev.x - x) <= DOUBLE_CLICK_SLOP && abs(prev.y - y) <= DOUBLE_CLICK_SLOP
        ) minOf(prev.count + 1, Bounds.MAX_CLICK_COUNT) else 1
        lastClick = Click(button, x, y, now, count)
        return count
    }

    public companion object {
        private const val DOUBLE_CLICK_MILLIS = 500L
        private const val DOUBLE_CLICK_SLOP = 4.0

        /** NSEvent.ModifierFlags bits; the Agent maps the set back to CGEvent flags. */
        public fun modifiers(flags: Long): Set<Modifier> = buildSet {
            if (flags and (1L shl 16) != 0L) add(Modifier.CAPS_LOCK)
            if (flags and (1L shl 17) != 0L) add(Modifier.SHIFT)
            if (flags and (1L shl 18) != 0L) add(Modifier.CONTROL)
            if (flags and (1L shl 19) != 0L) add(Modifier.OPTION)
            if (flags and (1L shl 20) != 0L) add(Modifier.COMMAND)
            if (flags and (1L shl 23) != 0L) add(Modifier.FUNCTION)
        }
    }
}
