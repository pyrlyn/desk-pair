package dev.pyrlyn.deskpair.protocol

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoundsTest {
    @Test
    fun samplesAreValid() {
        SAMPLES.forEach { (name, m) -> assertNull(Bounds.violation(m, payloadFor(m).size), name) }
    }

    @Test
    fun unsafeFileNamesAreRefused() {
        listOf("", ".", "..", ".hidden", "a/b", "../x", "a:b", "tab\tname", "nul\u0000", "x".repeat(256), "\uD800")
            .forEach { assertFalse(Bounds.isSafeFileName(it), it) }
    }

    @Test
    fun unicodeFileNamesAreAccepted() {
        listOf("Отчёт.pdf", "日本語.txt", "emoji 📄.bin", "é".repeat(127))
            .forEach { assertTrue(Bounds.isSafeFileName(it), it) }
    }

    @Test
    fun malformedFieldsAreRejected() {
        val bad = listOf(
            ClientHello(ProtocolVersion.CURRENT, PeerId("XYZ"), "Mac"),
            ClientHello(ProtocolVersion.CURRENT, CLIENT_ID, " "),
            HostHello(ProtocolVersion.CURRENT, HOST_ID, "x".repeat(129)),
            SessionAccepted(0),
            PointerMove(1, 1, Double.NaN, 0.0),
            PointerButton(1, 1, 0.0, 0.0, MouseButton.LEFT, true, clickCount = 9),
            KeyEvent(1, keyCode = 4096, pressed = true),
            FileOffer(1, "ok.txt", Bounds.MAX_FILE_SIZE + 1),
            FileOffer(1, "ok.txt", -1),
            FileEnd(1, "abc"),
            FileDecline(1, FileOutcome.COMPLETED),
            StreamStatus(1, live = true, pause = StreamPause.STARTING),
            DisplayList(List(2) { DisplayInfo(1, "d", 10, 10, 20, 20) }),
        )
        bad.forEach { assertNotNull(Bounds.violation(it, 0), it.toString()) }
        assertNotNull(Bounds.violation(FileChunk(1, 0), Bounds.MAX_CHUNK_BYTES + 1))
    }
}
