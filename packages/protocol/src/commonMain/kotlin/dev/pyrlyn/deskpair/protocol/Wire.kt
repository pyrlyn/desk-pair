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
    private var buffer = ByteArray(0)
    private var failed = false

    public fun feed(bytes: ByteArray): List<Decoded> {
        if (failed) return emptyList()
        buffer += bytes
        val out = mutableListOf<Decoded>()
        var start = 0
        while (buffer.size - start >= 4) {
            val body = Wire.readInt(buffer, start)
            if (body < 4 || body > Bounds.MAX_FRAME_BYTES) {
                failed = true
                out += Decoded.Invalid("bad frame length")
                break
            }
            if (buffer.size - start - 4 < body) break
            val decoded = Wire.decodeBody(buffer.copyOfRange(start + 4, start + 4 + body))
            out += decoded
            start += 4 + body
            if (decoded is Decoded.Invalid) {
                failed = true
                break
            }
        }
        buffer = if (failed) ByteArray(0) else buffer.copyOfRange(start, buffer.size)
        return out
    }
}
