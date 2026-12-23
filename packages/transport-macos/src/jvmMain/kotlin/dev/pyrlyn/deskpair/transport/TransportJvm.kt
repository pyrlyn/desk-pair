package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.PeerId
import dev.pyrlyn.deskpair.session.Peer
import dev.pyrlyn.deskpair.session.TrustStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.io.path.writeText

public actual class TransportIdentity internal constructor(
    public actual val peer: Peer,
    public actual val crypto: TransportCrypto,
) {
    public actual companion object {
        private const val IDENTITY_FILE = "identity.txt"

        /** The file holds the private scalar and the public key as two hex lines. */
        public actual fun loadOrCreate(storageDirectory: String, deviceName: String): TransportIdentity {
            val file = Path.of(storageDirectory, IDENTITY_FILE)
            if (file.exists()) {
                val (private, public) = file.readText().trim().lines().map(HandshakeCodec::hexToBytes)
                val crypto = JdkTransportCrypto(private, public)
                return TransportIdentity(Peer(crypto.peerId, deviceName), crypto)
            }
            val material = generateKeyMaterial()
            writePrivately(file, "${hex(material.privateScalar)}\n${hex(material.publicUncompressed)}\n")
            val crypto = JdkTransportCrypto(material.privateScalar, material.publicUncompressed)
            return TransportIdentity(Peer(crypto.peerId, deviceName), crypto)
        }
    }
}

public actual class FileTrustStore actual constructor(path: String) : TrustStore {
    private val file = Path.of(path)
    private val pins: MutableMap<String, PeerId> =
        (if (file.exists()) file.readLines() else emptyList())
            .map { it.split('\t', limit = 2) }
            .filter { it.size == 2 && PeerId(it[1]).isWellFormed }
            .associateTo(mutableMapOf()) { it[0] to PeerId(it[1]) }

    override fun pinned(key: String): PeerId? = pins[key]

    override fun pin(key: String, id: PeerId) {
        pins[key] = id
        save()
    }

    override fun forget(key: String) {
        pins.remove(key)
        save()
    }

    private fun save() = writePrivately(file, pins.entries.joinToString("\n") { "${it.key}\t${it.value.fingerprint}" })
}

public actual class HostEndpoint actual constructor(private val identity: TransportIdentity) {
    @Volatile
    private var server: ServerSocket? = null
    private var advertisement: MdnsAdvertisement? = null

    public actual fun setAdvertising(enabled: Boolean) {
        if (!enabled) {
            server?.close()
            server = null
            advertisement?.close()
            advertisement = null
            return
        }
        if (server != null) return
        val socket = ServerSocket()
        try {
            // Windows gives this option another meaning: a second program could take over the port.
            socket.reuseAddress = !System.getProperty("os.name").startsWith("Windows")
            socket.bind(InetSocketAddress(DEFAULT_LISTEN_PORT), ACCEPT_BACKLOG)
        } catch (e: IOException) {
            socket.close()
            throw TransportException("bind failed on port $DEFAULT_LISTEN_PORT: ${e.message}")
        }
        server = socket
        advertisement = MdnsAdvertisement(identity.peer, socket.localPort)
    }

    public actual fun localPort(): Int? = server?.localPort

    public actual suspend fun acceptHandshake(): SecuredLink {
        val listening = server ?: throw TransportException("not advertising")
        val socket = withContext(Dispatchers.IO) {
            try { listening.accept() } catch (e: IOException) { throw TransportException("accept failed") }
        }
        return handshake(socket, identity, serverSide = true)
    }

    public actual fun close(): Unit = setAdvertising(false)

    private companion object {
        const val ACCEPT_BACKLOG = 4
    }
}

public actual class ClientEndpoint actual constructor(private val identity: TransportIdentity) {
    public actual suspend fun connectDiscovered(host: DiscoveredHost): SecuredLink = connect(host.hostname, host.port)

    public actual suspend fun connectManual(target: ManualTarget): SecuredLink = connect(target.hostname, target.port)

    private suspend fun connect(host: String, port: Int): SecuredLink {
        val socket = withContext(Dispatchers.IO) {
            try { Socket(host, port) } catch (e: IOException) { throw TransportException("connect to $host:$port failed") }
        }
        return handshake(socket, identity, serverSide = false)
    }
}

// Agents take one connection at a time, so a peer that connects and stays silent must not hold
// the door for everyone else.
private const val HANDSHAKE_TIMEOUT_MILLIS = 10_000

private suspend fun handshake(socket: Socket, identity: TransportIdentity, serverSide: Boolean): SecuredLink {
    socket.tcpNoDelay = true
    socket.soTimeout = HANDSHAKE_TIMEOUT_MILLIS
    return handshakeOnSocket(JvmSocket(socket), identity, serverSide).also { socket.soTimeout = 0 }
}

private class JvmSocket(private val socket: Socket) : ByteStream {
    private val input = socket.getInputStream()
    private val output = socket.getOutputStream()

    override suspend fun read(max: Int): ByteArray? = withContext(Dispatchers.IO) {
        val buffer = ByteArray(max)
        val n = try { input.read(buffer) } catch (e: IOException) { throw TransportException("recv failed") }
        if (n < 0) null else buffer.copyOf(n)
    }

    override suspend fun write(bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        try {
            output.write(bytes)
            true
        } catch (_: IOException) {
            false
        }
    }

    override fun close(): Unit = socket.close()
}

/** Replaces [file] in one step, readable by its owner only: the identity file is a private key. */
private fun writePrivately(file: Path, text: String) {
    val directory = file.toAbsolutePath().parent
    Files.createDirectories(directory)
    val temporary = if ("posix" in directory.fileSystem.supportedFileAttributeViews()) {
        val ownerOnly = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
        Files.createTempFile(directory, ".deskpair", null, ownerOnly)
    } else {
        // On Windows the file inherits the access list of the user's own profile folder.
        Files.createTempFile(directory, ".deskpair", null)
    }
    try {
        temporary.writeText(text)
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temporary)
    }
}

private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
