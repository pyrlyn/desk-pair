package dev.pyrlyn.deskpair.protocol

import kotlin.test.Test
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.elementNames
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireTest {
    @Test
    fun everyMessageTypeHasASample() {
        // Element 1 of a sealed descriptor lists every subclass by serial name.
        @OptIn(ExperimentalSerializationApi::class)
        val names = Message.serializer().descriptor.getElementDescriptor(1).elementNames.toSet()
        assertEquals(names, SAMPLES.keys)
    }

    @Test
    fun everySampleRoundTripsThroughFrames() {
        val reader = FrameReader()
        val bytes = SAMPLES.values.map { Wire.encode(it, payloadFor(it)) }.reduce(ByteArray::plus)
        // Byte-at-a-time feeding proves frames survive arbitrary stream splits.
        val decoded = bytes.flatMap { reader.feed(byteArrayOf(it)) }
        assertEquals(SAMPLES.values.map { Decoded.Frame(it, payloadFor(it)) }, decoded)
    }

    @Test
    fun negotiationKeepsMajorAndTakesLowerMinor() {
        assertEquals(ProtocolVersion(1, 0), ProtocolVersion.negotiate(ProtocolVersion(1, 2), ProtocolVersion(1, 0)))
        assertNull(ProtocolVersion.negotiate(ProtocolVersion(1, 0), ProtocolVersion(2, 0)))
    }

    @Test
    fun unknownFieldsFromNewerMinorAreIgnored() {
        val text = """{"type":"ping","nonce":1,"futureField":true}"""
        assertEquals(Ping(1), Wire.decodeJson(text))
    }

    @Test
    fun unknownMessageTypeIsInvalid() {
        assertInvalid(body("""{"type":"run-shell","command":"ls"}"""))
    }

    @Test
    fun garbageIsInvalidAndStopsTheReader() {
        val reader = FrameReader()
        val bad = frame(body("not json"))
        val good = Wire.encode(Ping(1))
        val out = reader.feed(bad + good)
        assertEquals(1, out.size)
        assertIs<Decoded.Invalid>(out.single())
        assertTrue(reader.feed(good).isEmpty())
    }

    @Test
    fun oversizedFrameLengthIsRejectedBeforeBuffering() {
        val header = ByteArray(4).also { Wire.writeInt(it, 0, Bounds.MAX_FRAME_BYTES + 1) }
        assertIs<Decoded.Invalid>(FrameReader().feed(header).single())
    }

    @Test
    fun payloadOnlyWhereTheContractAllowsIt() {
        assertInvalid(body(Wire.encodeJson(Ping(1)), byteArrayOf(1)))
        assertInvalid(body(Wire.encodeJson(FileChunk(1, 0))))
    }

    @Test
    fun invalidUtf8IsRejected() {
        val json = byteArrayOf(0x7B, 0xC3.toByte(), 0x28, 0x7D)
        val b = ByteArray(4 + json.size).also { Wire.writeInt(it, 0, json.size); json.copyInto(it, 4) }
        assertInvalid(b)
    }

    private fun assertInvalid(body: ByteArray) {
        assertIs<Decoded.Invalid>(Wire.decodeBody(body))
    }

    private fun body(json: String, payload: ByteArray = ByteArray(0)): ByteArray {
        val j = json.encodeToByteArray()
        val out = ByteArray(4 + j.size + payload.size)
        Wire.writeInt(out, 0, j.size)
        j.copyInto(out, 4)
        payload.copyInto(out, 4 + j.size)
        return out
    }

    private fun frame(body: ByteArray): ByteArray = ByteArray(4).also { Wire.writeInt(it, 0, body.size) } + body
}
