package dev.pyrlyn.deskpair.agent.desktop

import dev.pyrlyn.deskpair.protocol.KeyEvent
import dev.pyrlyn.deskpair.protocol.Modifier
import dev.pyrlyn.deskpair.protocol.MouseButton
import dev.pyrlyn.deskpair.protocol.PointerButton
import dev.pyrlyn.deskpair.protocol.Scroll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val MAC_A = 0
private const val MAC_SHIFT = 56
private const val MAC_COMMAND = 55
private const val MAC_CAPS_LOCK = 57
private const val MAC_FN = 63

class RemoteInputTest {
    private val log = mutableListOf<String>()
    private val input = RemoteInput(object : InputSink {
        override fun move(displayId: Long, x: Double, y: Double) { log += "move $displayId $x $y" }
        override fun button(button: MouseButton, pressed: Boolean) { log += "$button ${mark(pressed)}" }
        override fun scroll(right: Double, up: Double) { log += "scroll $right $up" }
        override fun key(evdev: Int, pressed: Boolean) { log += "$evdev ${mark(pressed)}" }
    })

    private fun mark(pressed: Boolean) = if (pressed) "down" else "up"

    private fun key(code: Int, pressed: Boolean, vararg modifiers: Modifier) =
        input.inject(KeyEvent(1, code, pressed, modifiers.toSet()))

    @Test
    fun shortcutArrivesInOrder() {
        key(MAC_SHIFT, true, Modifier.SHIFT)
        key(MAC_A, true, Modifier.SHIFT)
        key(MAC_A, false, Modifier.SHIFT)
        key(MAC_SHIFT, false)
        assertEquals(listOf("42 down", "30 down", "30 up", "42 up"), log)
    }

    @Test
    fun modifierPressedOutsideThePictureIsStillApplied() {
        key(MAC_A, true, Modifier.COMMAND)
        assertEquals(listOf("125 down", "30 down"), log)
    }

    @Test
    fun modifierReleasedOutsideThePictureDoesNotStick() {
        key(MAC_COMMAND, true, Modifier.COMMAND)
        key(MAC_A, true)
        assertEquals(listOf("125 down", "125 up", "30 down"), log)
    }

    @Test
    fun heldKeyRepeatsButIsReleasedOnce() {
        key(MAC_A, true)
        key(MAC_A, true)
        key(MAC_A, false)
        key(MAC_A, false)
        assertEquals(listOf("30 down", "30 down", "30 up"), log)
    }

    @Test
    fun capsLockIsOnePressForEachChange() {
        key(MAC_CAPS_LOCK, true, Modifier.CAPS_LOCK)
        key(MAC_CAPS_LOCK, false)
        assertEquals(listOf("58 down", "58 up", "58 down", "58 up"), log)
    }

    @Test
    fun keysOtherSystemsLackAreIgnored() {
        key(MAC_FN, true, Modifier.FUNCTION)
        key(9999, true)
        assertEquals(emptyList(), log)
    }

    @Test
    fun releaseAllLetsGoOfEverythingOnce() {
        input.inject(PointerButton(1, 7, 3.0, 4.0, MouseButton.LEFT, true, 1))
        key(MAC_SHIFT, true, Modifier.SHIFT)
        key(MAC_A, true, Modifier.SHIFT)
        log.clear()
        input.releaseAll()
        assertEquals(listOf("LEFT up", "30 up", "42 up"), log)
        log.clear()
        input.releaseAll()
        assertEquals(emptyList(), log)
    }

    @Test
    fun buttonGoesWhereThePointerIs() {
        input.inject(PointerButton(1, 7, 3.0, 4.0, MouseButton.RIGHT, true, 1))
        assertEquals(listOf("move 7 3.0 4.0", "RIGHT down"), log)
    }

    @Test
    fun scrollTurnsMacSignsAndPixelsIntoNotches() {
        input.inject(Scroll(1, 2.0, -1.0, precise = false))
        input.inject(Scroll(1, -25.0, 100.0, precise = true))
        assertEquals(listOf("scroll -2.0 -1.0", "scroll 0.5 2.0"), log)
    }

    @Test
    fun stepsCollectFractionsAndForgetThemOnATurn() {
        val steps = StepCounter()
        assertEquals(listOf(0, 1, 0, -1), listOf(0.6, 0.6, -0.5, -0.5).map(steps::add))
    }

    @Test
    fun scanCodesFollowTheKeyboardStandard() {
        assertEquals(ScanCode(0x1E, false), windowsScanCode(evdevKey(MAC_A)!!))
        assertEquals(ScanCode(0x5B, true), windowsScanCode(evdevKey(MAC_COMMAND)!!))
        assertEquals(ScanCode(0x4B, true), windowsScanCode(evdevKey(123)!!)) // Left arrow
        assertEquals(ScanCode(0x4B, false), windowsScanCode(evdevKey(86)!!)) // Keypad 4
        assertEquals(ScanCode(0x1C, true), windowsScanCode(evdevKey(76)!!)) // Keypad Enter
        assertEquals(ScanCode(0x58, false), windowsScanCode(evdevKey(111)!!)) // F12
        assertNull(evdevKey(MAC_FN))
    }

    @Test
    fun everyKeyHasItsOwnPlace() {
        val keys = (0..127).mapNotNull(::evdevKey)
        assertEquals(keys.size, keys.toSet().size)
        val scans = keys.map { checkNotNull(windowsScanCode(it)) { "no scan code for $it" } }
        assertEquals(scans.size, scans.toSet().size)
    }
}
