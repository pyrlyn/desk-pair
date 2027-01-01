package dev.pyrlyn.deskpair.protocol

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A decoded frame, or the reason the stream must be closed. */
public sealed interface Decoded {
    public data class Frame(val message: Message, val payload: ByteArray) : Decoded {
        override fun equals(other: Any?): Boolean =
            other is Frame && message == other.message && payload.contentEquals(other.payload)

        override fun hashCode(): Int = 31 * message.hashCode() + payload.contentHashCode()
    }

    public data class Invalid(val reason: String) : Decoded
}

/**
 * Frame layout, all integers big-endian:
 * `u32 bodyLength | u32 jsonLength | json (UTF-8) | payload`, where
 * `bodyLength = 4 + jsonLength + payload.size`.
 */
public object Wire {
    public val json: Json = Json {
        classDiscriminator = "type"
        // A peer on a higher minor version may add optional fields we can safely skip.
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    public fun encodeJson(message: Message): String = json.encodeToString(Message.serializer(), message)

    public fun decodeJson(text: String): Message = json.decodeFromString(Message.serializer(), text)

    /** Encodes one frame. Throws [IllegalArgumentException] for a message that breaks [Bounds]. */
    public fun encode(message: Message, payload: ByteArray = ByteArray(0)): ByteArray {
        Bounds.violation(message, payload.size)?.let { throw IllegalArgumentException(it) }
        val jsonBytes = encodeJson(message).encodeToByteArray()
        require(jsonBytes.size <= Bounds.MAX_JSON_BYTES) { "message too large" }
        val body = 4 + jsonBytes.size + payload.size
        require(body <= Bounds.MAX_FRAME_BYTES) { "frame too large" }
        val out = ByteArray(4 + body)
        writeInt(out, 0, body)
        writeInt(out, 4, jsonBytes.size)
        jsonBytes.copyInto(out, 8)
        payload.copyInto(out, 8 + jsonBytes.size)
        return out
    }

    /** Decodes a frame body (everything after the length prefix). Never throws on peer input. */
    public fun decodeBody(body: ByteArray): Decoded {
        if (body.size < 4) return Decoded.Invalid("truncated frame")
        val jsonLength = readInt(body, 0)
        if (jsonLength < 0 || jsonLength > Bounds.MAX_JSON_BYTES || jsonLength > body.size - 4) {
            return Decoded.Invalid("bad json length")
        }
        val message = try {
            decodeJson(body.decodeToString(4, 4 + jsonLength, throwOnInvalidSequence = true))
        } catch (e: SerializationException) {
            return Decoded.Invalid("unreadable message")
        } catch (e: IllegalArgumentException) {
            return Decoded.Invalid("unreadable message")
        } catch (e: CharacterCodingException) {
            return Decoded.Invalid("invalid UTF-8")
        }
        val payload = body.copyOfRange(4 + jsonLength, body.size)
        Bounds.violation(message, payload.size)?.let { return Decoded.Invalid(it) }
        return Decoded.Frame(message, payload)
    }

    internal fun writeInt(out: ByteArray, at: Int, value: Int) {
        out[at] = (value ushr 24).toByte()
        out[at + 1] = (value ushr 16).toByte()
        out[at + 2] = (value ushr 8).toByte()
        out[at + 3] = value.toByte()
    }

    internal fun readInt(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF shl 24) or (b[at + 1].toInt() and 0xFF shl 16) or
            (b[at + 2].toInt() and 0xFF shl 8) or (b[at + 3].toInt() and 0xFF)
}

/**
 * Splits a byte stream into frames. After the first [Decoded.Invalid] it stops: a peer that
 * broke framing cannot be resynchronized safely, so the caller must close the connection.
 */
public class FrameReader {
    private val header = ByteArray(HEADER_BYTES)
    private var headerSize = 0

    /** Room for the body of the current frame, and how much of it has arrived. */
    private var body = EMPTY
    private var bodySize = 0
    private var failed = false

    public fun feed(bytes: ByteArray): List<Decoded> {
        val out = mutableListOf<Decoded>()
        var at = 0
        while (!failed && at < bytes.size) {
            if (headerSize < HEADER_BYTES) {
                val n = minOf(HEADER_BYTES - headerSize, bytes.size - at)
                bytes.copyInto(header, headerSize, at, at + n)
                headerSize += n
                at += n
                if (headerSize < HEADER_BYTES) break
                val length = Wire.readInt(header, 0)
                // A body holds at least the length of its JSON, so it is never empty.
                if (length < 4 || length > Bounds.MAX_FRAME_BYTES) out += fail(Decoded.Invalid("bad frame length"))
                continue
            }
            val length = Wire.readInt(header, 0)
            val n = minOf(length - bodySize, bytes.size - at)
            reserve(bodySize + n, length)
            bytes.copyInto(body, bodySize, at, at + n)
            bodySize += n
            at += n
            if (bodySize == length) {
                val decoded = Wire.decodeBody(body)
                clear()
                out += if (decoded is Decoded.Invalid) fail(decoded) else decoded
            }
        }
        return out
    }

    /**
     * Makes room for [size] bytes of a body of [length]. The room grows with what has arrived, because
     * a length alone must not make the reader take megabytes. It doubles, so growing copies less than
     * the frame itself, and ends at exactly [length].
     */
    private fun reserve(size: Int, length: Int) {
        if (size > body.size) body = body.copyOf(maxOf(size, minOf(length, maxOf(body.size * 2, MIN_ROOM))))
    }

    private fun fail(reason: Decoded.Invalid): Decoded.Invalid {
        failed = true
        clear()
        return reason
    }

    private fun clear() {
        headerSize = 0
        body = EMPTY
        bodySize = 0
    }

    private companion object {
        const val HEADER_BYTES = 4
        const val MIN_ROOM = 4096
        val EMPTY = ByteArray(0)
    }
}
