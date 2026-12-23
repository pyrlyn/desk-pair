package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.PeerId
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement

private const val COORDINATE_BYTES = 32

private val P256: ECParameterSpec = AlgorithmParameters.getInstance("EC")
    .apply { init(ECGenParameterSpec("secp256r1")) }
    .getParameterSpec(ECParameterSpec::class.java)

/** The same P-256 operations the macOS side gets from Security.framework, from the JDK. */
internal class JdkTransportCrypto(
    privateScalar: ByteArray,
    override val publicKeyUncompressed: ByteArray,
) : TransportCrypto {
    private val privateKey = importPrivate(privateScalar)
    override val peerId: PeerId = fingerprint(publicKeyUncompressed)

    override fun fingerprint(publicKeyUncompressed: ByteArray): PeerId = Sha256.peerId(publicKeyUncompressed)

    override fun sign(message: ByteArray): ByteArray = Signature.getInstance(SIGNATURE).run {
        initSign(privateKey)
        update(message)
        sign()
    }

    override fun verify(peerId: PeerId, publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (fingerprint(publicKey) != peerId) return false
        return try {
            Signature.getInstance(SIGNATURE).run {
                initVerify(importPublic(publicKey))
                update(message)
                verify(signature)
            }
        } catch (_: GeneralSecurityException) {
            // A malformed key or signature comes from the peer; it is a failed check, not a crash.
            false
        } catch (_: TransportException) {
            false
        }
    }

    override fun generateEphemeral(): EphemeralKeyPair {
        val material = generateKeyMaterial()
        return EphemeralKeyPair(material.privateScalar, material.publicUncompressed)
    }

    override fun sharedSecret(ourEphemeralPrivate: ByteArray, theirEphemeralPublic: ByteArray): ByteArray =
        KeyAgreement.getInstance("ECDH").run {
            init(importPrivate(ourEphemeralPrivate))
            doPhase(importPublic(theirEphemeralPublic), true)
            generateSecret()
        }

    private companion object {
        const val SIGNATURE = "SHA256withECDSA"
    }
}

internal class KeyMaterial(val privateScalar: ByteArray, val publicUncompressed: ByteArray)

internal fun generateKeyMaterial(): KeyMaterial {
    val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    val w = (pair.public as ECPublicKey).w
    return KeyMaterial(
        coordinate((pair.private as ECPrivateKey).s),
        byteArrayOf(4) + coordinate(w.affineX) + coordinate(w.affineY),
    )
}

private fun importPrivate(scalar: ByteArray): PrivateKey {
    val s = BigInteger(1, scalar)
    if (scalar.size != COORDINATE_BYTES || s.signum() == 0 || s >= P256.order) throw TransportException("invalid private key")
    return KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(s, P256))
}

/** Checks the point itself: a point off the curve would leak bits of our private key through ECDH. */
private fun importPublic(uncompressed: ByteArray): PublicKey {
    if (uncompressed.size != P256_UNCOMPRESSED_PUBLIC_KEY_BYTES || uncompressed[0] != 4.toByte()) {
        throw TransportException("invalid public key")
    }
    val x = BigInteger(1, uncompressed.copyOfRange(1, 1 + COORDINATE_BYTES))
    val y = BigInteger(1, uncompressed.copyOfRange(1 + COORDINATE_BYTES, uncompressed.size))
    val p = (P256.curve.field as ECFieldFp).p
    val onCurve = x < p && y < p &&
        (y * y - (x * x * x + P256.curve.a * x + P256.curve.b)).mod(p).signum() == 0
    if (!onCurve) throw TransportException("invalid public key")
    return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), P256))
}

private fun coordinate(value: BigInteger): ByteArray {
    val raw = value.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
    return ByteArray(COORDINATE_BYTES - raw.size) + raw
}
