package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.PeerId

internal class SecurityTransportCrypto(
    private val privateExternal: ByteArray,
    override val publicKeyUncompressed: ByteArray,
) : TransportCrypto {
    override val peerId: PeerId = SecurityTransportCrypto.peerIdFromPublic(publicKeyUncompressed)

    override fun fingerprint(publicKeyUncompressed: ByteArray): PeerId =
        SecurityTransportCrypto.peerIdFromPublic(publicKeyUncompressed)

    override fun sign(message: ByteArray): ByteArray = withNativeKey(DeskPairSecurity.importPrivate(privateExternal)) {
        DeskPairSecurity.sign(it, message)
    }

    override fun verify(peerId: PeerId, publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (fingerprint(publicKey) != peerId) return false
        return try {
            withNativeKey(DeskPairSecurity.importPublic(publicKey)) {
                DeskPairSecurity.verify(it, message, signature)
            }
        } catch (_: SecurityFailure) {
            false
        }
    }

    override fun generateEphemeral(): EphemeralKeyPair {
        val material = DeskPairSecurity.generateP256Keypair()
        return EphemeralKeyPair(material.privateExternal, material.publicUncompressed)
    }

    override fun sharedSecret(ourEphemeralPrivate: ByteArray, theirEphemeralPublic: ByteArray): ByteArray =
        withNativeKey(DeskPairSecurity.importPrivate(ourEphemeralPrivate)) { priv ->
            withNativeKey(DeskPairSecurity.importPublic(theirEphemeralPublic)) { pub ->
                DeskPairSecurity.ecdh(priv, pub)
            }
        }

    internal companion object {
        fun create(): SecurityTransportCrypto {
            val material = DeskPairSecurity.generateP256Keypair()
            return SecurityTransportCrypto(material.privateExternal, material.publicUncompressed)
        }

        fun fromStoredPrivate(privateExternal: ByteArray, publicUncompressed: ByteArray): SecurityTransportCrypto =
            SecurityTransportCrypto(privateExternal, publicUncompressed)

        fun peerIdFromPublic(publicKeyUncompressed: ByteArray): PeerId = Sha256.peerId(publicKeyUncompressed)
    }
}

internal data class KeyMaterial(val privateExternal: ByteArray, val publicUncompressed: ByteArray)

internal fun generateKeyMaterial(): KeyMaterial = DeskPairSecurity.generateP256Keypair()

private inline fun <T> withNativeKey(key: NativeSecurityKey, block: (NativeSecurityKey) -> T): T {
    try {
        return block(key)
    } finally {
        key.close()
    }
}