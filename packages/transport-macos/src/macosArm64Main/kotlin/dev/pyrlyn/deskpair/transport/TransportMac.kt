@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.PeerId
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
