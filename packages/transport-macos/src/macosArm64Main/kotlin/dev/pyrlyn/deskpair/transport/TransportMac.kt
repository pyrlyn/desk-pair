@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.Bounds
import dev.pyrlyn.deskpair.protocol.PeerId
import dev.pyrlyn.deskpair.session.Connection
import dev.pyrlyn.deskpair.session.Peer
import dev.pyrlyn.deskpair.session.TrustStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import platform.Foundation.NSFileManager
import platform.Foundation.NSLog
import platform.Foundation.NSNetService
import platform.Foundation.NSNetServiceBrowser
import platform.Foundation.NSNetServiceBrowserDelegateProtocol
import platform.Foundation.NSNetServiceDelegateProtocol
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.darwin.NSObject

public actual class TransportIdentity internal constructor(
    public actual val peer: Peer,
    public actual val crypto: TransportCrypto,
) {
    public actual companion object {
        private const val IDENTITY_FILE = "identity.txt"

        public actual fun loadOrCreate(storageDirectory: String, deviceName: String): TransportIdentity {
            ensureDir(storageDirectory)
            val path = "$storageDirectory/$IDENTITY_FILE"
            val existing = NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)?.toString()
            if (existing != null && existing.contains('\n')) {
                val lines = existing.lines()
                val priv = decodeHex(lines[0])
                val pub = decodeHex(lines[1])
                val crypto = SecurityTransportCrypto.fromStoredPrivate(priv, pub)
                return TransportIdentity(Peer(crypto.peerId, deviceName), crypto)
            }
            val material = generateKeyMaterial()
            val crypto = SecurityTransportCrypto.fromStoredPrivate(material.privateExternal, material.publicUncompressed)
            val body = "${encodeHex(material.privateExternal)}\n${encodeHex(material.publicUncompressed)}"
            (body as NSString).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
            return TransportIdentity(Peer(crypto.peerId, deviceName), crypto)
        }
    }
}

public actual class FileTrustStore actual constructor(
    private val path: String,
) : TrustStore {
    private val pins = mutableMapOf<String, PeerId>()

    init {
        load()
    }

    override fun pinned(key: String): PeerId? = pins[key]

    override fun pin(key: String, id: PeerId) {
        pins[key] = id
        save()
    }

    override fun forget(key: String) {
        pins.remove(key)
        save()
    }

    private fun load() {
        val text = NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)?.toString() ?: return
        text.lines().forEach { line ->
            val parts = line.split('\t', limit = 2)
            if (parts.size == 2 && PeerId(parts[1]).isWellFormed) pins[parts[0]] = PeerId(parts[1])
        }
    }

    private fun save() {
        val parent = path.substringBeforeLast('/', path)
        ensureDir(parent)
        val body = pins.entries.joinToString("\n") { "${it.key}\t${it.value.fingerprint}" }
        (body as NSString).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    }
}

public actual class HostDiscovery actual constructor(
    private val onHosts: (List<DiscoveredHost>) -> Unit,
) {
    private val browser = BonjourBrowser(onHosts)

    public actual fun start() {
        browser.start()
    }

    public actual fun stop() {
        browser.stop()
    }
}

public actual class HostEndpoint actual constructor(
    private val identity: TransportIdentity,
) {
    private var server: TcpServer? = null
    private var netService: NSNetService? = null
    private val publishLog = PublishLog()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    public actual fun setAdvertising(enabled: Boolean) {
        if (!enabled) {
            netService?.stop()
            netService = null
            server?.close()
            server = null
            return
        }
        if (server != null) return
        server = TcpListen.start(DEFAULT_LISTEN_PORT)
        val port = server!!.port
        val service = NSNetService("local.", BONJOUR_TYPE_FQ, identity.peer.name, port)
        service.delegate = publishLog
        service.publish()
        netService = service
    }

    public actual fun localPort(): Int? = server?.port

    public actual suspend fun acceptHandshake(): SecuredLink {
        val tcpServer = server ?: throw TransportException("not advertising")
        return handshakeOnSocket(tcpServer.accept(), identity, serverSide = true)
    }

    public actual fun close() {
        setAdvertising(false)
        scope.cancel()
    }
}

public actual class ClientEndpoint actual constructor(
    private val identity: TransportIdentity,
) {
    public actual suspend fun connectDiscovered(host: DiscoveredHost): SecuredLink =
        handshakeOnSocket(TcpListen.connect(host.hostname, host.port), identity, serverSide = false)

    public actual suspend fun connectManual(target: ManualTarget): SecuredLink =
        handshakeOnSocket(TcpListen.connect(target.hostname, target.port), identity, serverSide = false)
}

private suspend fun handshakeOnSocket(
    socket: TcpSocket,
    identity: TransportIdentity,
    serverSide: Boolean,
): SecuredLink {
    suspend fun readExact(count: Int): ByteArray {
        val out = ByteArray(count)
        var at = 0
        while (at < count) {
            val chunk = socket.read(count - at) ?: throw TransportException("eof during handshake")
            chunk.copyInto(out, destinationOffset = at)
            at += chunk.size
        }
        return out
    }

    val expectedTag = if (serverSide) TRANSPORT_HANDSHAKE_VERSION else (TRANSPORT_HANDSHAKE_VERSION or 0x80)

    suspend fun readHelloBytes(): ByteArray {
        val tag = readExact(1)
        if ((tag[0].toInt() and 0xFF) != expectedTag) throw TransportException("bad hello tag")
        val nameLenBytes = readExact(2)
        val nameLen = ((nameLenBytes[0].toInt() and 0xFF) shl 8) or (nameLenBytes[1].toInt() and 0xFF)
        if (nameLen == 0 || nameLen > Bounds.MAX_DEVICE_NAME_CHARS * 4) throw TransportException("bad device name length")
        val name = readExact(nameLen)
        val peerRaw = readExact(32)
        val longTerm = readExact(P256_UNCOMPRESSED_PUBLIC_KEY_BYTES)
        val ephLen = readExact(1)[0].toInt() and 0xFF
        if (ephLen != P256_UNCOMPRESSED_PUBLIC_KEY_BYTES) throw TransportException("bad ephemeral key length")
        val eph = readExact(ephLen)
        val sigLenBytes = readExact(2)
        val sigLen = ((sigLenBytes[0].toInt() and 0xFF) shl 8) or (sigLenBytes[1].toInt() and 0xFF)
        if (sigLen == 0 || sigLen > 256) throw TransportException("bad signature length")
        val sig = readExact(sigLen)
        return tag + byteArrayOf((nameLen shr 8).toByte(), nameLen.toByte()) + name + peerRaw + longTerm +
            byteArrayOf(ephLen.toByte()) + eph + byteArrayOf((sigLen shr 8).toByte(), sigLen.toByte()) + sig
    }

    suspend fun sendBytes(msg: ByteArray) {
        if (!socket.write(msg)) throw TransportException("write failed")
    }

    val handshake = try {
        if (serverSide) {
            HandshakeCodec.runServerHandshake(identity.crypto, identity.peer.name, ::readHelloBytes, ::sendBytes)
        } else {
            HandshakeCodec.runClientHandshake(identity.crypto, identity.peer.name, ::sendBytes, ::readHelloBytes)
        }
    } catch (t: Throwable) {
        socket.close()
        throw t
    }

    val peer = Peer(handshake.peerId, handshake.deviceName)
    // Each direction gets its own key: with one shared key both sides would encrypt their first
    // frame with the same keystream.
    val toServer = directionKey(handshake.sessionKey, "client-to-server")
    val toClient = directionKey(handshake.sessionKey, "server-to-client")
    val (sendKey, receiveKey) = if (serverSide) toClient to toServer else toServer to toClient
    return SecuredLink(peer, EncryptedTcpConnection(socket, StreamCipher(sendKey), StreamCipher(receiveKey), peer))
}

private class EncryptedTcpConnection(
    private val socket: TcpSocket,
    private val sendCipher: FrameCipher,
    private val receiveCipher: FrameCipher,
    authenticated: Peer,
) : Connection {
    override val peer = authenticated.id
    private val framing = LengthPrefixedFraming()
    private var sendCounter = 0L
    private var recvCounter = 0L
    private var closed = false
    // One socket read can carry several frames; they wait here so none is dropped.
    private val pending = ArrayDeque<ByteArray>()

    override suspend fun send(bytes: ByteArray): Boolean {
        if (closed) return false
        val sealed = sendCipher.seal(bytes, sendCounter++)
        return socket.write(framing.pack(sealed))
    }

    override suspend fun receive(): ByteArray? {
        if (closed) return null
        while (true) {
            pending.removeFirstOrNull()?.let { frame ->
                return receiveCipher.open(frame, recvCounter++) ?: throw TransportException("undecryptable frame")
            }
            val chunk = socket.read() ?: return null
            pending.addAll(framing.feed(chunk))
        }
    }

    override fun close() {
        closed = true
        socket.close()
    }
}

private fun directionKey(sessionKey: ByteArray, label: String): ByteArray =
    Sha256.digest(sessionKey + label.encodeToByteArray())

private fun ensureDir(path: String) {
    val fm = NSFileManager.defaultManager
    if (!fm.fileExistsAtPath(path)) {
        fm.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
    }
}

private fun encodeHex(bytes: ByteArray): String =
    bytes.joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') }

private fun decodeHex(hex: String): ByteArray =
    HandshakeCodec.hexToBytes(hex)

/** A failed publish leaves the Agent invisible on Bonjour; the log is the only place that says why. */
private class PublishLog : NSObject(), NSNetServiceDelegateProtocol {
    override fun netServiceDidPublish(sender: NSNetService) {
        logLine("DeskPair: Bonjour service published as ${sender.name}")
    }

    override fun netService(sender: NSNetService, didNotPublish: Map<Any?, *>) {
        logLine("DeskPair: Bonjour publish failed: $didNotPublish")
    }
}

// A Kotlin String is not an Objective-C object in a variadic call, so "%@" crashes NSLog;
// the text goes in as the format instead, with "%" escaped because the service name is remote-visible input.
private fun logLine(text: String) = NSLog(text.replace("%", "%%"))
