package dev.pyrlyn.deskpair.protocol

internal val HOST_ID = PeerId("a".repeat(64))
internal val CLIENT_ID = PeerId("0123456789abcdef".repeat(4))

/** One sample per message type; each has a golden fixture named by its key. */
internal val SAMPLES: Map<String, Message> = linkedMapOf(
    "client-hello" to ClientHello(ProtocolVersion.CURRENT, CLIENT_ID, "Operator’s MacBook"),
    "host-hello" to HostHello(ProtocolVersion.CURRENT, HOST_ID, "Studio Mac"),
    "session-accepted" to SessionAccepted(session = 7),
    "session-end" to SessionEnd(ErrorCode.REVOKED, "Host stopped sharing"),
    "capability-request" to CapabilityRequest(Capability.CONTROL),
    "capability-changed" to CapabilityChanged(Capability.VIEW, granted = true),
    "display-list" to DisplayList(listOf(DisplayInfo(1, "Built-in Retina Display", 1512, 982, 3024, 1964))),
    "select-display" to SelectDisplay(1),
    "stream-status" to StreamStatus(1, live = false, pause = StreamPause.SCREEN_LOCKED),
    "video-frame" to VideoFrame(1, 42, VideoCodec.HEVC, keyframe = true, 3024, 1964, 1_000_000),
    "pointer-move" to PointerMove(7, 1, 100.5, 200.25),
    "pointer-button" to PointerButton(7, 1, 100.5, 200.25, MouseButton.LEFT, pressed = true, clickCount = 2),
    "scroll" to Scroll(7, 0.0, -12.5, precise = true),
    "key" to KeyEvent(7, keyCode = 8, pressed = true, modifiers = setOf(Modifier.COMMAND)),
    "release-all-input" to ReleaseAllInput(7),
    "file-offer" to FileOffer(3, "Отчёт 2026 📄.pdf", 1_048_576),
    "file-accept" to FileAccept(3),
    "file-decline" to FileDecline(3, FileOutcome.INSUFFICIENT_SPACE),
    "file-chunk" to FileChunk(3, 0),
    "file-end" to FileEnd(3, "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"),
    "file-cancel" to FileCancel(3),
    "file-result" to FileResult(3, FileOutcome.COMPLETED),
    "ping" to Ping(99),
    "pong" to Pong(99),
)

internal fun payloadFor(message: Message): ByteArray =
    if (message is VideoFrame || message is FileChunk) byteArrayOf(1, 2, 3) else ByteArray(0)
