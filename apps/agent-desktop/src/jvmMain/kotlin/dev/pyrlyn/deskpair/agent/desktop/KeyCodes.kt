package dev.pyrlyn.deskpair.agent.desktop

/**
 * The wire carries macOS virtual key codes, which name positions on the keyboard. Linux evdev codes
 * name the same positions, and Windows scan codes match them for the main block, so a key lands on
 * the same place and the host's own layout decides what it types.
 *
 * Codes 10 and 50 trade places on ISO keyboards; the wire does not say which keyboard sent them, so
 * the ANSI meaning is used.
 */
private val MAC_TO_EVDEV: Map<Int, Int> = mapOf(
    // Letters
    0 to 30, 11 to 48, 8 to 46, 2 to 32, 14 to 18, 3 to 33, 5 to 34, 4 to 35, 34 to 23, 38 to 36,
    40 to 37, 37 to 38, 46 to 50, 45 to 49, 31 to 24, 35 to 25, 12 to 16, 15 to 19, 1 to 31, 17 to 20,
    32 to 22, 9 to 47, 13 to 17, 7 to 45, 16 to 21, 6 to 44,
    // Digits, 1 to 0
    18 to 2, 19 to 3, 20 to 4, 21 to 5, 23 to 6, 22 to 7, 26 to 8, 28 to 9, 25 to 10, 29 to 11,
    // Punctuation: - = [ ] ; ' ` \ , . / and the extra ISO key
    27 to 12, 24 to 13, 33 to 26, 30 to 27, 41 to 39, 39 to 40, 50 to 41, 42 to 43, 43 to 51, 47 to 52,
    44 to 53, 10 to 86,
    // Return, Tab, Space, Backspace, Escape
    36 to 28, 48 to 15, 49 to 57, 51 to 14, 53 to 1,
    // Modifiers: Command, Shift, Option and Control, left and right, then Caps Lock
    55 to 125, 54 to 126, 56 to 42, 60 to 54, 58 to 56, 61 to 100, 59 to 29, 62 to 97, 57 to 58,
    // F1 to F20
    122 to 59, 120 to 60, 99 to 61, 118 to 62, 96 to 63, 97 to 64, 98 to 65, 100 to 66, 101 to 67, 109 to 68,
    103 to 87, 111 to 88, 105 to 183, 107 to 184, 113 to 185, 106 to 186, 64 to 187, 79 to 188, 80 to 189, 90 to 190,
    // Help sits where Insert is; then Home, Page Up, Forward Delete, End, Page Down, Menu
    114 to 110, 115 to 102, 116 to 104, 117 to 111, 119 to 107, 121 to 109, 110 to 127,
    // Arrows
    123 to 105, 124 to 106, 125 to 108, 126 to 103,
    // Keypad: 0 to 9, then . * + / - Enter = and Clear, which sits where Num Lock is
    82 to 82, 83 to 79, 84 to 80, 85 to 81, 86 to 75, 87 to 76, 88 to 77, 89 to 71, 91 to 72, 92 to 73,
    65 to 83, 67 to 55, 69 to 78, 75 to 98, 78 to 74, 76 to 96, 81 to 117, 71 to 69,
    // Volume
    72 to 115, 73 to 114, 74 to 113,
    // Japanese keyboards: Yen, Ro, keypad comma, Eisu, Kana
    93 to 124, 94 to 89, 95 to 121, 102 to 94, 104 to 92,
)

/** The Linux evdev code for a macOS virtual key code, or null for keys other systems lack (Fn). */
internal fun evdevKey(macKeyCode: Int): Int? = MAC_TO_EVDEV[macKeyCode]

internal data class ScanCode(val code: Int, val extended: Boolean)

/** Keys a set-1 keyboard sends with an E0 prefix. */
private val EXTENDED_SCAN_CODES: Map<Int, Int> = mapOf(
    96 to 0x1C, 97 to 0x1D, 98 to 0x35, 100 to 0x38, 102 to 0x47, 103 to 0x48, 104 to 0x49, 105 to 0x4B,
    106 to 0x4D, 107 to 0x4F, 108 to 0x50, 109 to 0x51, 110 to 0x52, 111 to 0x53, 113 to 0x20, 114 to 0x2E,
    115 to 0x30, 125 to 0x5B, 126 to 0x5C, 127 to 0x5D,
)

/** Keys without a prefix whose code differs from evdev. */
private val OTHER_SCAN_CODES: Map<Int, Int> = mapOf(
    117 to 0x59, 183 to 0x64, 184 to 0x65, 185 to 0x66, 186 to 0x67, 187 to 0x68, 188 to 0x69, 189 to 0x6A, 190 to 0x6B,
    124 to 0x7D, 89 to 0x73, 121 to 0x7E, 94 to 0x7B, 92 to 0x79,
)

/** The Windows scan code for an evdev key. */
internal fun windowsScanCode(evdev: Int): ScanCode? =
    EXTENDED_SCAN_CODES[evdev]?.let { ScanCode(it, extended = true) }
        ?: OTHER_SCAN_CODES[evdev]?.let { ScanCode(it, extended = false) }
        ?: evdev.takeIf { it in 1..88 }?.let { ScanCode(it, extended = false) }
