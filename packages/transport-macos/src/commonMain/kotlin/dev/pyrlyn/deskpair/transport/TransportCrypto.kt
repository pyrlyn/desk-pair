package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.PeerId

/** Long-term signing and ECDH used by the transport handshake. */
public interface TransportCrypto {
    public val peerId: PeerId
    public val publicKeyUncompressed: ByteArray

    public fun fingerprint(publicKeyUncompressed: ByteArray): PeerId

    public fun sign(message: ByteArray): ByteArray
    public fun verify(peerId: PeerId, publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean
    public fun generateEphemeral(): EphemeralKeyPair
    public fun sharedSecret(ourEphemeralPrivate: ByteArray, theirEphemeralPublic: ByteArray): ByteArray
}

public data class EphemeralKeyPair(
    val privateKey: ByteArray,
    val publicKeyUncompressed: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is EphemeralKeyPair &&
            privateKey.contentEquals(other.privateKey) &&
            publicKeyUncompressed.contentEquals(other.publicKeyUncompressed)

    override fun hashCode(): Int = 31 * privateKey.contentHashCode() + publicKeyUncompressed.contentHashCode()
}

/** Stretch an ECDH output into the AES-256 transport session key. */
public fun deriveSessionKey(ecdh: ByteArray): ByteArray {
    require(ecdh.size >= SESSION_KEY_BYTES) { "ECDH output too short" }
    return ecdh.copyOf(SESSION_KEY_BYTES)
}