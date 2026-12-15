@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.PeerId
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.get
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFAllocatorDefault
import platform.Foundation.NSMutableDictionary
import platform.Foundation.NSNumber
import platform.Foundation.setObject
import platform.Security.SecKeyCopyExternalRepresentation
import platform.Security.SecKeyCopyKeyExchangeResult
import platform.Security.SecKeyCopyPublicKey
import platform.Security.SecKeyCreateRandomKey
import platform.Security.SecKeyCreateSignature
import platform.Security.SecKeyCreateWithData
import platform.Security.SecKeyRef
import platform.Security.SecKeyVerifySignature
import platform.Security.kSecAttrKeyClass
import platform.Security.kSecAttrKeyClassPrivate
import platform.Security.kSecAttrKeyClassPublic
import platform.Security.kSecAttrKeySizeInBits
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecKeyAlgorithmECDHKeyExchangeStandard
import platform.Security.kSecKeyAlgorithmECDSASignatureMessageX962SHA256

internal class SecurityTransportCrypto(
    private val privateKey: SecKeyRef,
    override val publicKeyUncompressed: ByteArray,
) : TransportCrypto {
    override val peerId: PeerId = peerIdFromPublic(publicKeyUncompressed)

    override fun fingerprint(publicKeyUncompressed: ByteArray): PeerId = peerIdFromPublic(publicKeyUncompressed)

    override fun sign(message: ByteArray): ByteArray = memScoped {
        message.usePinned { pin ->
            val data = CFDataCreate(kCFAllocatorDefault, pin.addressOf(0).reinterpret(), message.size.convert())!!
            val sig = SecKeyCreateSignature(privateKey, kSecKeyAlgorithmECDSASignatureMessageX962SHA256, data, null)!!
            CFRelease(data)
            cfDataToByteArray(sig)!!
        }
    }

    override fun verify(peerId: PeerId, publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (fingerprint(publicKey) != peerId) return false
        val key = importPublicKey(publicKey) ?: return false
        return memScoped {
            message.usePinned { msgPin ->
                signature.usePinned { sigPin ->
                    val msgData = CFDataCreate(kCFAllocatorDefault, msgPin.addressOf(0).reinterpret(), message.size.convert())!!
                    val sigData =
                        CFDataCreate(kCFAllocatorDefault, sigPin.addressOf(0).reinterpret(), signature.size.convert())!!
                    val ok =
                        SecKeyVerifySignature(key, kSecKeyAlgorithmECDSASignatureMessageX962SHA256, msgData, sigData, null)
                    CFRelease(msgData)
                    CFRelease(sigData)
                    ok
                }
            }
        }
    }

    override fun generateEphemeral(): EphemeralKeyPair {
        val pair = generateKeyMaterial()
        return EphemeralKeyPair(pair.privateExternal, pair.publicUncompressed)
    }

    override fun sharedSecret(ourEphemeralPrivate: ByteArray, theirEphemeralPublic: ByteArray): ByteArray {
        val priv = importPrivateKey(ourEphemeralPrivate) ?: error("ephemeral private import failed")
        val pub = importPublicKey(theirEphemeralPublic) ?: error("ephemeral public import failed")
        val secret = SecKeyCopyKeyExchangeResult(
            priv,
            kSecKeyAlgorithmECDHKeyExchangeStandard,
            pub,
            null,
            null,
        ) ?: error("ECDH failed")
        return cfDataToByteArray(secret) ?: error("empty ECDH secret")
    }

    internal companion object {
        fun create(): SecurityTransportCrypto {
            val material = generateKeyMaterial()
            val key = importPrivateKey(material.privateExternal) ?: error("import generated private")
            return SecurityTransportCrypto(key, material.publicUncompressed)
        }

        fun fromStoredPrivate(privateExternal: ByteArray, publicUncompressed: ByteArray): SecurityTransportCrypto {
            val key = importPrivateKey(privateExternal) ?: error("import stored private")
            return SecurityTransportCrypto(key, publicUncompressed)
        }

        fun peerIdFromPublic(publicKeyUncompressed: ByteArray): PeerId = Sha256.peerId(publicKeyUncompressed)
    }
}

internal data class KeyMaterial(val privateExternal: ByteArray, val publicUncompressed: ByteArray)

internal fun generateKeyMaterial(): KeyMaterial {
    val attrs = securityAttributes(
        kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
        kSecAttrKeySizeInBits to NSNumber(unsignedInteger = 256u),
    )
    val privateKey = SecKeyCreateRandomKey(attrs, null) ?: error("SecKeyCreateRandomKey")
    val publicKey = SecKeyCopyPublicKey(privateKey) ?: error("SecKeyCopyPublicKey")
    val privBytes = exportKey(privateKey) ?: error("export private")
    val pubBytes = exportKey(publicKey) ?: error("export public")
    return KeyMaterial(privBytes, pubBytes)
}

private fun exportKey(key: SecKeyRef): ByteArray? =
    SecKeyCopyExternalRepresentation(key, null)?.let { cfDataToByteArray(it) }

private fun importPrivateKey(rep: ByteArray): SecKeyRef? = importKey(rep, kSecAttrKeyClassPrivate)

private fun importPublicKey(rep: ByteArray): SecKeyRef? = importKey(rep, kSecAttrKeyClassPublic)

private fun importKey(rep: ByteArray, keyClass: platform.CoreFoundation.CFStringRef?): SecKeyRef? = memScoped {
    rep.usePinned { pin ->
        val data = CFDataCreate(kCFAllocatorDefault, pin.addressOf(0).reinterpret(), rep.size.convert()) ?: return null
        val attrs = securityAttributes(
            kSecAttrKeyType to kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeyClass to keyClass,
        )
        val key = SecKeyCreateWithData(data, attrs, null)
        CFRelease(data)
        key
    }
}

@Suppress("UNCHECKED_CAST")
private fun securityAttributes(vararg entries: Pair<Any?, Any?>): platform.CoreFoundation.CFDictionaryRef {
    val dict = NSMutableDictionary()
    for ((key, value) in entries) {
        dict.setObject(
            value as platform.Foundation.NSCopyingProtocol,
            forKey = key as platform.Foundation.NSCopyingProtocol,
        )
    }
    return dict as platform.CoreFoundation.CFDictionaryRef
}

private fun cfDataToByteArray(data: platform.CoreFoundation.CFDataRef): ByteArray? {
    val len = CFDataGetLength(data).toInt()
    if (len <= 0) return null
    val ptr = CFDataGetBytePtr(data) ?: return null
    return ByteArray(len) { i -> ptr!![i].toByte() }
}
