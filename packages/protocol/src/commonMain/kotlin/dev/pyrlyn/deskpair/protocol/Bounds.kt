package dev.pyrlyn.deskpair.protocol

/**
 * Explicit limits for everything a peer sends. A decoded message that breaks one is a
 * protocol error: the receiver ends the session rather than trimming or guessing.
 */
public object Bounds {
    public const val MAX_FRAME_BYTES: Int = 8 * 1024 * 1024
    public const val MAX_JSON_BYTES: Int = 64 * 1024
    public const val MAX_CHUNK_BYTES: Int = 1024 * 1024
    public const val MAX_DEVICE_NAME_CHARS: Int = 128
    public const val MAX_DETAIL_CHARS: Int = 256
    public const val MAX_FILE_NAME_UTF8_BYTES: Int = 255
    public const val MAX_FILE_SIZE: Long = 16L * 1024 * 1024 * 1024
    public const val MAX_DISPLAYS: Int = 16
    public const val MAX_DISPLAY_SIDE: Int = 16_384
    public const val MAX_CLICK_COUNT: Int = 3
    public const val MAX_KEY_CODE: Int = 0xFF

    /** Returns why [message] with a payload of [payloadSize] bytes is invalid, or null if it is valid. */
    public fun violation(message: Message, payloadSize: Int): String? {
        val needsPayload = message is VideoFrame || message is FileChunk
        if (!needsPayload && payloadSize != 0) return "unexpected payload"
        if (needsPayload && payloadSize == 0) return "missing payload"
        return when (message) {
            is ClientHello -> peer(message.clientId) ?: deviceName(message.clientName)
            is HostHello -> peer(message.hostId) ?: deviceName(message.hostName)
            is SessionAccepted -> positive(message.session, "session")
            is SessionEnd -> message.detail?.let { text(it, MAX_DETAIL_CHARS, "detail") }
            is CapabilityRequest, is CapabilityChanged -> null
            is DisplayList -> when {
                message.displays.size > MAX_DISPLAYS -> "too many displays"
                message.displays.map { it.id }.toSet().size != message.displays.size -> "duplicate display id"
                else -> message.displays.firstNotNullOfOrNull(::display)
            }
            is SelectDisplay -> null
            is StreamStatus -> if (message.live && message.pause != null) "live stream with a pause reason" else null
            is VideoFrame -> when {
                message.sequence < 0 -> "negative sequence"
                !side(message.pixelWidth) || !side(message.pixelHeight) -> "frame size out of range"
                payloadSize > MAX_FRAME_BYTES -> "frame too large"
                else -> null
            }
            is PointerMove -> positive(message.session, "session") ?: coordinate(message.x, message.y)
            is PointerButton -> positive(message.session, "session")
                ?: coordinate(message.x, message.y)
                ?: if (message.clickCount !in 1..MAX_CLICK_COUNT) "click count out of range" else null
            is Scroll -> positive(message.session, "session")
                ?: if (!message.deltaX.isFinite() || !message.deltaY.isFinite()) "non-finite scroll" else null
            is KeyEvent -> positive(message.session, "session")
                ?: if (message.keyCode !in 0..MAX_KEY_CODE) "key code out of range" else null
            is ReleaseAllInput -> positive(message.session, "session")
            is FileOffer -> positive(message.transferId, "transfer")
                ?: fileName(message.name)
                ?: if (message.size !in 0..MAX_FILE_SIZE) "file size out of range" else null
            is FileAccept -> positive(message.transferId, "transfer")
            is FileDecline -> positive(message.transferId, "transfer")
                ?: if (message.outcome == FileOutcome.COMPLETED) "decline cannot complete" else null
            is FileChunk -> positive(message.transferId, "transfer")
                ?: when {
                    message.offset < 0 -> "negative offset"
                    payloadSize > MAX_CHUNK_BYTES -> "chunk too large"
                    else -> null
                }
            is FileEnd -> positive(message.transferId, "transfer") ?: sha256(message.sha256)
            is FileCancel -> positive(message.transferId, "transfer")
            is FileResult -> positive(message.transferId, "transfer")
            is Ping, is Pong -> null
        }
    }

    /**
     * Whether [name] is safe to use as the last path component of a received file.
     * Leading dots are refused so a transfer cannot create a hidden file the user does not see.
     */
    public fun isSafeFileName(name: String): Boolean = fileName(name) == null

    private fun fileName(name: String): String? = when {
        name.isEmpty() -> "empty file name"
        name.encodeToByteArray().size > MAX_FILE_NAME_UTF8_BYTES -> "file name too long"
        name.startsWith('.') -> "hidden or relative file name"
        name.any { it == '/' || it == ':' || it.isISOControl() } -> "unsafe character in file name"
        name.any { it.isSurrogate() } && !validSurrogates(name) -> "malformed file name"
        else -> null
    }

    private fun validSurrogates(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate()) {
                if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return false
                i += 2
            } else if (c.isLowSurrogate()) {
                return false
            } else {
                i++
            }
        }
        return true
    }

    private fun peer(id: PeerId): String? = if (id.isWellFormed) null else "malformed peer id"

    private fun deviceName(name: String): String? =
        if (name.isBlank()) "blank device name" else text(name, MAX_DEVICE_NAME_CHARS, "device name")

    private fun text(value: String, max: Int, what: String): String? = when {
        value.length > max -> "$what too long"
        value.any { it.isISOControl() } -> "control character in $what"
        else -> null
    }

    private fun positive(value: Long, what: String): String? = if (value > 0) null else "non-positive $what id"

    private fun side(value: Int): Boolean = value in 1..MAX_DISPLAY_SIDE

    private fun display(d: DisplayInfo): String? = when {
        !side(d.widthPoints) || !side(d.heightPoints) || !side(d.pixelWidth) || !side(d.pixelHeight) ->
            "display size out of range"
        else -> text(d.name, MAX_DEVICE_NAME_CHARS, "display name")
    }

    private fun coordinate(x: Double, y: Double): String? =
        if (x.isFinite() && y.isFinite()) null else "non-finite coordinate"

    private fun sha256(hex: String): String? =
        if (hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }) null else "malformed sha256"
}
