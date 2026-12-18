@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.transport

import kotlinx.cinterop.toKString
import kotlinx.coroutines.withTimeout
import platform.posix.getenv
import platform.posix.getpid
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

/** Single-machine loopback on 127.0.0.1; not two-Mac acceptance. */
class LoopbackHandshakeTest {
    @Test
    fun handshakeOverTcp() = runBlocking {
        val hostId = TransportIdentity.loadOrCreate("/tmp/deskpair-transport-test-host", "Host")
        val clientId = TransportIdentity.loadOrCreate("/tmp/deskpair-transport-test-client", "Client")
        val endpoint = HostEndpoint(hostId)
        endpoint.setAdvertising(true)
        try {
            val hostJob = async { endpoint.acceptHandshake() }
            val client = ClientEndpoint(clientId)
            val link = client.connectManual(ManualTarget("127.0.0.1", DEFAULT_LISTEN_PORT))
            val hostLink = hostJob.await()
            assertEquals(hostId.peer.id, link.authenticated.id)
            assertEquals(clientId.peer.id, hostLink.authenticated.id)
            assertTrue(link.connection.send(byteArrayOf(1, 2, 3)))
            val received = hostLink.connection.receive()
            require(received != null)
            assertTrue(received.contentEquals(byteArrayOf(1, 2, 3)))
        } finally {
            endpoint.close()
        }
    }

    @Test
    fun verifyReturnsFalseForEmptySignatureAndInvalidPublicKey() {
        val crypto = SecurityTransportCrypto.create()
        val msg = "hello".encodeToByteArray()
        assertFalse(crypto.verify(crypto.peerId, crypto.publicKeyUncompressed, msg, ByteArray(0)))

        val badPub = ByteArray(P256_UNCOMPRESSED_PUBLIC_KEY_BYTES) { 0x42 }
        val badId = crypto.fingerprint(badPub)
        assertFalse(crypto.verify(badId, badPub, msg, byteArrayOf(1, 2, 3)))
    }

    @Test
    fun failedHandshakeRejectsBadTagAndClosesSocket() = runBlocking {
        val tmp = getenv("TMPDIR")?.toKString()?.trimEnd('/') ?: "."
        val hostId = TransportIdentity.loadOrCreate("$tmp/deskpair-transport-badtag-" + getpid(), "Host")
        val endpoint = HostEndpoint(hostId)
        endpoint.setAdvertising(true)
        try {
            val hostJob = async {
                assertFailsWith<TransportException> { endpoint.acceptHandshake() }
            }
            val raw = TcpListen.connect("127.0.0.1", DEFAULT_LISTEN_PORT)
            try {
                // Send an invalid hello tag (HTTP probe); server must reject immediately and close its socket.
                assertTrue(raw.write("GET / HTTP/1.1\r\n\r\n".encodeToByteArray()))
                withTimeout(1_000L) { hostJob.await() }
                // Server must have closed its socket, so read returns EOF (null) immediately.
                val readResult = withTimeout(1_000L) { raw.read(16) }
                assertEquals(null, readResult, "server must close the socket after a failed handshake")
            } finally {
                raw.close()
            }
        } finally {
            endpoint.close()
        }
    }
}
