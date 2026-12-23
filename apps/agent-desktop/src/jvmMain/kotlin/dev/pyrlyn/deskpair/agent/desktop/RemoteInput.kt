package dev.pyrlyn.deskpair.agent.desktop

import dev.pyrlyn.deskpair.protocol.KeyEvent
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.Modifier
import dev.pyrlyn.deskpair.protocol.MouseButton
import dev.pyrlyn.deskpair.protocol.PointerButton
import dev.pyrlyn.deskpair.protocol.PointerMove
import dev.pyrlyn.deskpair.protocol.Scroll

/** Raw input into the host system. */
internal interface InputSink {
    /** Moves to a point of display [displayId], measured from that display's corner. */
    fun move(displayId: Long, x: Double, y: Double)
    fun button(button: MouseButton, pressed: Boolean)

    /** Wheel notches: [right] and [up] are positive. Fractions come from trackpads. */
    fun scroll(right: Double, up: Double)
    fun key(evdev: Int, pressed: Boolean)
}

/** Trackpads report pixels; this many move the content as far as one wheel notch does. */
private const val PIXELS_PER_NOTCH = 50.0

private const val EVDEV_CAPS_LOCK = 58

/** Left and right evdev keys of each modifier. Option is Alt, and Command is the Windows or Super key. */
private val MODIFIER_KEYS: Map<Modifier, List<Int>> = mapOf(
    Modifier.SHIFT to listOf(42, 54),
    Modifier.CONTROL to listOf(29, 97),
    Modifier.OPTION to listOf(56, 100),
    Modifier.COMMAND to listOf(125, 126),
)
private val ALL_MODIFIER_KEYS: Set<Int> = MODIFIER_KEYS.values.flatten().toSet()

/** Turns input messages into [InputSink] calls and remembers what is held, so it can all be released. */
internal class RemoteInput(private val sink: InputSink) {
    private val heldKeys = linkedSetOf<Int>()
    private val heldButtons = linkedSetOf<MouseButton>()

    fun inject(message: Message) {
        when (message) {
            is PointerMove -> sink.move(message.displayId, message.x, message.y)
            is PointerButton -> {
                sink.move(message.displayId, message.x, message.y)
                val changed = if (message.pressed) heldButtons.add(message.button) else heldButtons.remove(message.button)
                if (changed) sink.button(message.button, message.pressed)
            }
            is Scroll -> {
                val unit = if (message.precise) PIXELS_PER_NOTCH else 1.0
                // macOS counts a scroll to the left as positive.
                sink.scroll(right = -message.deltaX / unit, up = message.deltaY / unit)
            }
            is KeyEvent -> key(message)
            else -> Unit
        }
    }

    fun releaseAll() {
        heldButtons.forEach { sink.button(it, false) }
        heldButtons.clear()
        heldKeys.toList().asReversed().forEach { sink.key(it, false) }
        heldKeys.clear()
    }

    private fun key(event: KeyEvent) {
        val key = evdevKey(event.keyCode) ?: return
        if (key == EVDEV_CAPS_LOCK) {
            // A Mac reports the lock's state, not the key, so either report stands for one press here.
            sink.key(key, true)
            sink.key(key, false)
            return
        }
        // The set is the truth: a modifier pressed or released outside the picture never sent an event.
        for ((modifier, keys) in MODIFIER_KEYS) {
            val wanted = modifier in event.modifiers
            if (!wanted) keys.filter { it in heldKeys && it != key }.forEach(::release)
            if (wanted && event.pressed && key !in ALL_MODIFIER_KEYS && keys.none { it in heldKeys }) press(keys.first())
        }
        if (event.pressed) press(key) else release(key)
    }

    /** A key that is already down goes down again: that is how a held key repeats. */
    private fun press(key: Int) {
        if (!heldKeys.add(key) && key in ALL_MODIFIER_KEYS) return
        sink.key(key, true)
    }

    private fun release(key: Int) {
        if (heldKeys.remove(key)) sink.key(key, false)
    }
}

/** Collects fractions until they make a whole step, for systems that only scroll in steps. */
internal class StepCounter {
    private var rest = 0.0

    fun add(amount: Double): Int {
        // A turn in the other direction starts fresh, or its first step would come late.
        if (rest * amount < 0) rest = 0.0
        rest += amount
        val steps = rest.toInt()
        rest -= steps
        return steps
    }
}
