package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.Bounds
import dev.pyrlyn.deskpair.session.Connection
import dev.pyrlyn.deskpair.session.Peer

/** One connected socket; each platform provides its own. */
internal interface ByteStream {
    /** Up to [max] bytes, or null when the peer closed the connection. */
    suspend fun read(max: Int = 64 * 1024): ByteArray?
    suspend fun write(bytes: ByteArray): Boolean
    fun close()
}

/** A DER-encoded P-256 ECDSA signature takes at most 72 bytes; the rest is slack. */
private const val MAX_SIGNATURE_BYTES = 256

internal suspend fun handshakeOnSocket(
    socket: ByteStream,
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

    // Nothing here is authenticated yet, so every length is checked before the bytes are awaited.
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
        if (sigLen == 0 || sigLen > MAX_SIGNATURE_BYTES) throw TransportException("bad signature length")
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
    private val socket: ByteStream,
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
