package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.PeerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HandshakeCodecTest {
    private val id = PeerId("a".repeat(64))
    private val longTerm = ByteArray(P256_UNCOMPRESSED_PUBLIC_KEY_BYTES) { if (it == 0) 0x04 else 1 }
    private val eph = ByteArray(P256_UNCOMPRESSED_PUBLIC_KEY_BYTES) { if (it == 0) 0x04 else 2 }

    @Test
    fun clientHelloRoundTrip() {
        val hello = TransportHello(id, longTerm, "Test Mac", eph, byteArrayOf(1, 2, 3))
        val decoded = HandshakeCodec.decodeClientHello(HandshakeCodec.encodeClientHello(hello))
        assertEquals(hello.peerId, decoded.peerId)
        assertEquals(hello.deviceName, decoded.deviceName)
        assertTrue(hello.ephemeralPublic.contentEquals(decoded.ephemeralPublic))
        assertTrue(hello.longTermPublic.contentEquals(decoded.longTermPublic))
        assertTrue(hello.signature.contentEquals(decoded.signature))
    }

    @Test
    fun serverHelloRoundTrip() {
        val hello = TransportHello(id, longTerm, "Host", eph, byteArrayOf(9))
        val decoded = HandshakeCodec.decodeServerHello(HandshakeCodec.encodeServerHello(hello))
        assertEquals(hello.deviceName, decoded.deviceName)
    }
}