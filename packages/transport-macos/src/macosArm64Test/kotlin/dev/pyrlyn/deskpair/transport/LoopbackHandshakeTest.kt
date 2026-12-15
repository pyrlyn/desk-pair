package dev.pyrlyn.deskpair.transport

import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

/** Single-machine loopback on 127.0.0.1; not two-Mac acceptance. */
class LoopbackHandshakeTest {
    // BLOCKED: SecKeyCreateRandomKey attributes NSDictionary interop throws ClassCastException in Kotlin/Native tests.
    @Ignore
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
}