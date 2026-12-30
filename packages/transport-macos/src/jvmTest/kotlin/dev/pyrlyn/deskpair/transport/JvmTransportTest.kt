package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.PeerId
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Single-machine loopback on 127.0.0.1; not a check against the macOS Client. */
class JvmTransportTest {
    private val dir: Path = Files.createTempDirectory("deskpair-transport-test")

    @OptIn(ExperimentalPathApi::class)
    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    private fun identity(name: String) = TransportIdentity.loadOrCreate(dir.resolve(name).toString(), name)

    @Test
    fun identitySurvivesARestartAndStaysPrivate() {
        val first = identity("Host")
        assertEquals(first.peer, identity("Host").peer)
        val file = dir.resolve("Host/identity.txt")
        if ("posix" in file.fileSystem.supportedFileAttributeViews()) {
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        }
    }

    @Test
    fun signaturesAndSharedSecretsAgree() {
        val a = identity("A").crypto
        val b = identity("B").crypto
        val message = "hello".encodeToByteArray()
        val signature = a.sign(message)
        assertTrue(b.verify(a.peerId, a.publicKeyUncompressed, message, signature))
        assertFalse(b.verify(a.peerId, a.publicKeyUncompressed, "other".encodeToByteArray(), signature))
        assertFalse(b.verify(b.peerId, a.publicKeyUncompressed, message, signature))
        assertFalse(b.verify(a.peerId, a.publicKeyUncompressed, message, byteArrayOf(1, 2, 3)))
        val ea = a.generateEphemeral()
        val eb = b.generateEphemeral()
        val secret = a.sharedSecret(ea.privateKey, eb.publicKeyUncompressed)
        assertEquals(32, secret.size)
        assertContentEquals(secret, b.sharedSecret(eb.privateKey, ea.publicKeyUncompressed))
    }

    @Test
    fun pointsOffTheCurveAreRefused() {
        val crypto = identity("A").crypto
        val key = crypto.generateEphemeral()
        val bad = key.publicKeyUncompressed.copyOf().also { it[64] = (it[64].toInt() xor 1).toByte() }
        assertFailsWith<TransportException> { crypto.sharedSecret(key.privateKey, bad) }
        assertFalse(crypto.verify(crypto.fingerprint(bad), bad, byteArrayOf(1), crypto.sign(byteArrayOf(1))))
    }

    @Test
    fun framesCrossAnEncryptedLoopbackLink() = runBlocking {
        // The port is fixed; a DeskPair Agent running on this machine already holds it.
        try { ServerSocket(DEFAULT_LISTEN_PORT).close() } catch (_: java.io.IOException) { return@runBlocking }
        val hostId = identity("Host")
        val clientId = identity("Client")
        val endpoint = HostEndpoint(hostId)
        endpoint.setAdvertising(true)
        try {
            val accepted = async { endpoint.acceptHandshake() }
            val link = ClientEndpoint(clientId).connectManual(ManualTarget("127.0.0.1", DEFAULT_LISTEN_PORT))
            val hostLink = accepted.await()
            assertEquals(hostId.peer, link.authenticated)
            assertEquals(clientId.peer, hostLink.authenticated)
            val big = ByteArray(300_000) { (it * 7).toByte() }
            assertTrue(link.connection.send(byteArrayOf(1, 2, 3)))
            assertTrue(link.connection.send(big))
            assertContentEquals(byteArrayOf(1, 2, 3), hostLink.connection.receive())
            assertContentEquals(big, hostLink.connection.receive())
            link.connection.close()
            assertNull(hostLink.connection.receive())
        } finally {
            endpoint.close()
        }
        assertNull(endpoint.localPort())
    }

    @Test
    fun pinsSurviveARestart() {
        val path = dir.resolve("trust.txt").toString()
        val id = PeerId("a".repeat(64))
        FileTrustStore(path).pin("bonjour:Studio", id)
        assertEquals(id, FileTrustStore(path).pinned("bonjour:Studio"))
        FileTrustStore(path).forget("bonjour:Studio")
        assertNull(FileTrustStore(path).pinned("bonjour:Studio"))
    }
}
