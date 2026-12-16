package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.Bounds
import dev.pyrlyn.deskpair.protocol.PeerId

public data class TransportHello(
    val peerId: PeerId,
    val longTermPublic: ByteArray,
    val deviceName: String,
    val ephemeralPublic: ByteArray,
    val signature: ByteArray,
)

public object HandshakeCodec {
    private const val CLIENT_TAG: Int = TRANSPORT_HANDSHAKE_VERSION
    private const val SERVER_TAG: Int = TRANSPORT_HANDSHAKE_VERSION or 0x80
    private const val PEER_ID_RAW_BYTES: Int = 32

    public fun encodeClientHello(hello: TransportHello): ByteArray = encodeHello(CLIENT_TAG, hello)

    public fun encodeServerHello(hello: TransportHello): ByteArray = encodeHello(SERVER_TAG, hello)

    public fun decodeClientHello(bytes: ByteArray): TransportHello = decodeHello(bytes, CLIENT_TAG)

    public fun decodeServerHello(bytes: ByteArray): TransportHello = decodeHello(bytes, SERVER_TAG)

    public fun clientSignPayload(
        clientId: PeerId,
        clientName: String,
        clientEphemeral: ByteArray,
    ): ByteArray = transcript("c-hello", clientId, clientName, clientEphemeral)

    public fun serverSignPayload(
        clientId: PeerId,
        clientEphemeral: ByteArray,
        serverId: PeerId,
        serverName: String,
        serverEphemeral: ByteArray,
    ): ByteArray = transcript("s-hello", clientId, clientEphemeral, serverId, serverName, serverEphemeral)

    public fun verifyClientHello(crypto: TransportCrypto, hello: TransportHello): Boolean =
        verifyHello(crypto, hello, clientSignPayload(hello.peerId, hello.deviceName, hello.ephemeralPublic))

    public fun verifyServerHello(
        crypto: TransportCrypto,
        clientHello: TransportHello,
        hello: TransportHello,
    ): Boolean {
        if (!hello.peerId.isWellFormed || hello.ephemeralPublic.size != P256_UNCOMPRESSED_PUBLIC_KEY_BYTES) return false
        if (deviceNameError(hello.deviceName) != null) return false
        val payload = serverSignPayload(
            clientHello.peerId,
            clientHello.ephemeralPublic,
            hello.peerId,
            hello.deviceName,
            hello.ephemeralPublic,
        )
        return verifyHello(crypto, hello, payload)
    }

    private fun verifyHello(crypto: TransportCrypto, hello: TransportHello, payload: ByteArray): Boolean {
        if (!hello.peerId.isWellFormed || hello.ephemeralPublic.size != P256_UNCOMPRESSED_PUBLIC_KEY_BYTES) return false
        if (hello.longTermPublic.size != P256_UNCOMPRESSED_PUBLIC_KEY_BYTES) return false
        if (deviceNameError(hello.deviceName) != null) return false
        if (crypto.fingerprint(hello.longTermPublic) != hello.peerId) return false
        return crypto.verify(hello.peerId, hello.longTermPublic, payload, hello.signature)
    }

    public suspend fun runClientHandshake(
        crypto: TransportCrypto,
        deviceName: String,
        send: suspend (ByteArray) -> Unit,
        receive: suspend () -> ByteArray,
    ): HandshakeResult {
        deviceNameError(deviceName)?.let { throw TransportException(it) }
        val eph = crypto.generateEphemeral()
        val sig = crypto.sign(clientSignPayload(crypto.peerId, deviceName, eph.publicKeyUncompressed))
        val clientHello = TransportHello(crypto.peerId, crypto.publicKeyUncompressed, deviceName, eph.publicKeyUncompressed, sig)
        send(encodeClientHello(clientHello))
        val serverHello = decodeServerHello(receive())
        if (!verifyServerHello(crypto, clientHello, serverHello)) throw TransportException("invalid server signature")
        val secret = crypto.sharedSecret(eph.privateKey, serverHello.ephemeralPublic)
        return HandshakeResult(serverHello.peerId, serverHello.deviceName, deriveSessionKey(secret))
    }

    public suspend fun runServerHandshake(
        crypto: TransportCrypto,
        deviceName: String,
        receive: suspend () -> ByteArray,
        send: suspend (ByteArray) -> Unit,
    ): HandshakeResult {
        deviceNameError(deviceName)?.let { throw TransportException(it) }
        val clientHello = decodeClientHello(receive())
        if (!verifyClientHello(crypto, clientHello)) throw TransportException("invalid client signature")
        val eph = crypto.generateEphemeral()
        val sig = crypto.sign(
            serverSignPayload(
                clientHello.peerId,
                clientHello.ephemeralPublic,
                crypto.peerId,
                deviceName,
                eph.publicKeyUncompressed,
            ),
        )
        send(
            encodeServerHello(
                TransportHello(crypto.peerId, crypto.publicKeyUncompressed, deviceName, eph.publicKeyUncompressed, sig),
            ),
        )
        val secret = crypto.sharedSecret(eph.privateKey, clientHello.ephemeralPublic)
        return HandshakeResult(clientHello.peerId, clientHello.deviceName, deriveSessionKey(secret))
    }

    private fun encodeHello(tag: Int, hello: TransportHello): ByteArray {
        deviceNameError(hello.deviceName)?.let { throw TransportException(it) }
        require(hello.ephemeralPublic.size == P256_UNCOMPRESSED_PUBLIC_KEY_BYTES)
        require(hello.peerId.isWellFormed)
        val nameBytes = hello.deviceName.encodeToByteArray()
        val idRaw = hexToBytes(hello.peerId.fingerprint)
        require(idRaw.size == PEER_ID_RAW_BYTES)
        val out = ByteArray(
            1 + 2 + nameBytes.size + PEER_ID_RAW_BYTES + P256_UNCOMPRESSED_PUBLIC_KEY_BYTES + 1 +
                P256_UNCOMPRESSED_PUBLIC_KEY_BYTES + 2 + hello.signature.size,
        )
        var o = 0
        out[o++] = tag.toByte()
        out[o++] = (nameBytes.size shr 8).toByte()
        out[o++] = nameBytes.size.toByte()
        nameBytes.copyInto(out, o)
        o += nameBytes.size
        idRaw.copyInto(out, o)
        o += PEER_ID_RAW_BYTES
        hello.longTermPublic.copyInto(out, o)
        o += P256_UNCOMPRESSED_PUBLIC_KEY_BYTES
        out[o++] = P256_UNCOMPRESSED_PUBLIC_KEY_BYTES.toByte()
        hello.ephemeralPublic.copyInto(out, o)
        o += P256_UNCOMPRESSED_PUBLIC_KEY_BYTES
        out[o++] = (hello.signature.size shr 8).toByte()
        out[o++] = hello.signature.size.toByte()
        hello.signature.copyInto(out, o)
        return out
    }

    private fun decodeHello(bytes: ByteArray, expectedTag: Int): TransportHello {
        if (bytes.isEmpty() || (bytes[0].toInt() and 0xFF) != expectedTag) throw TransportException("bad hello tag")
        var i = 1
        fun u16(): Int {
            if (i + 2 > bytes.size) throw TransportException("truncated hello")
            return ((bytes[i].toInt() and 0xFF) shl 8 or (bytes[i + 1].toInt() and 0xFF)).also { i += 2 }
        }
        fun take(n: Int): ByteArray {
            if (i + n > bytes.size) throw TransportException("truncated hello")
            return bytes.copyOfRange(i, i + n).also { i += n }
        }
        val nameLen = u16()
        val name = take(nameLen).decodeToString()
        val idRaw = take(PEER_ID_RAW_BYTES)
        val peerId = PeerId(idRaw.joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') })
        val longTerm = take(P256_UNCOMPRESSED_PUBLIC_KEY_BYTES)
        val ephLen = take(1)[0].toInt() and 0xFF
        val eph = take(ephLen)
        val sigLen = u16()
        val sig = take(sigLen)
        return TransportHello(peerId, longTerm, name, eph, sig)
    }

    private fun deviceNameError(name: String): String? =
        when {
            name.isBlank() -> "blank device name"
            name.length > Bounds.MAX_DEVICE_NAME_CHARS -> "device name too long"
            name.any { it.isISOControl() } -> "control character in device name"
            else -> null
        }

    private fun transcript(vararg parts: Any): ByteArray {
        val out = mutableListOf<Byte>()
        for (p in parts) when (p) {
            is String -> out.addAll(p.encodeToByteArray().toList())
            is PeerId -> out.addAll(hexToBytes(p.fingerprint).toList())
            is ByteArray -> {
                out.add((p.size shr 8).toByte())
                out.add(p.size.toByte())
                out.addAll(p.toList())
            }
            else -> error("unexpected part")
        }
        return out.toByteArray()
    }

    internal fun hexToBytes(hex: String): ByteArray =
        hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

public data class HandshakeResult(
    val peerId: PeerId,
    val deviceName: String,
    val sessionKey: ByteArray,
)

public class TransportException(message: String) : Exception(message)