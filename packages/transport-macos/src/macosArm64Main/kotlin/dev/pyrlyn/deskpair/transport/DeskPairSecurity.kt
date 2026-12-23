@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.transport

import deskpair.security.DP_TRANSPORT_ERR_CRYPTO
import deskpair.security.DP_TRANSPORT_OK
import deskpair.security.dp_transport_bytes_free
import deskpair.security.dp_transport_bytes_t
import deskpair.security.dp_transport_ecdh
import deskpair.security.dp_transport_generate_p256_keypair
import deskpair.security.dp_transport_import_private_p256
import deskpair.security.dp_transport_import_public_p256
import deskpair.security.dp_transport_key_release
import deskpair.security.dp_transport_sign
import deskpair.security.dp_transport_verify
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned

/** Typed errors from the first-party Security.framework wrapper (no key bytes in messages). */
internal class SecurityFailure private constructor() : Exception("security operation failed") {
    companion object {
        fun fromCode(code: UInt): SecurityFailure? =
            if (code == DP_TRANSPORT_OK) null else SecurityFailure()

        val failedImport: SecurityFailure get() = SecurityFailure()
    }
}

internal class NativeSecurityKey internal constructor(
    private val handle: COpaquePointer,
) : AutoCloseable {
    override fun close() {
        dp_transport_key_release(handle)
    }

    internal val ref get() = handle
}

internal object DeskPairSecurity {
    fun generateP256Keypair(): KeyMaterial = memScoped {
        val priv = alloc<dp_transport_bytes_t>()
        val pub = alloc<dp_transport_bytes_t>()
        SecurityFailure.fromCode(dp_transport_generate_p256_keypair(priv.ptr, pub.ptr))?.let { throw it }
        try {
            KeyMaterial(copyBlob(priv), copyBlob(pub))
        } finally {
            dp_transport_bytes_free(priv.ptr)
            dp_transport_bytes_free(pub.ptr)
        }
    }

    fun importPrivate(external: ByteArray): NativeSecurityKey = memScoped {
        if (external.isEmpty()) throw SecurityFailure.failedImport
        external.usePinned { pin ->
            val key = dp_transport_import_private_p256(
                pin.addressOf(0).reinterpret<UByteVar>(),
                external.size.convert(),
            ) ?: throw SecurityFailure.failedImport
            NativeSecurityKey(key)
        }
    }

    fun importPublic(external: ByteArray): NativeSecurityKey = memScoped {
        if (external.isEmpty()) throw SecurityFailure.failedImport
        external.usePinned { pin ->
            val key = dp_transport_import_public_p256(
                pin.addressOf(0).reinterpret<UByteVar>(),
                external.size.convert(),
            ) ?: throw SecurityFailure.failedImport
            NativeSecurityKey(key)
        }
    }

    fun sign(key: NativeSecurityKey, message: ByteArray): ByteArray = memScoped {
        if (message.isEmpty()) throw SecurityFailure.failedImport
        val out = alloc<dp_transport_bytes_t>()
        message.usePinned { pin ->
            SecurityFailure.fromCode(
                dp_transport_sign(
                    key.ref,
                    pin.addressOf(0).reinterpret<UByteVar>(),
                    message.size.convert(),
                    out.ptr,
                ),
            )?.let { throw it }
        }
        try {
            copyBlob(out)
        } finally {
            dp_transport_bytes_free(out.ptr)
        }
    }

    fun verify(key: NativeSecurityKey, message: ByteArray, signature: ByteArray): Boolean = memScoped {
        if (message.isEmpty() || signature.isEmpty()) return false
        message.usePinned { msgPin ->
            signature.usePinned { sigPin ->
                when (
                    dp_transport_verify(
                        key.ref,
                        msgPin.addressOf(0).reinterpret<UByteVar>(),
                        message.size.convert(),
                        sigPin.addressOf(0).reinterpret<UByteVar>(),
                        signature.size.convert(),
                    )
                ) {
                    DP_TRANSPORT_OK -> true
                    DP_TRANSPORT_ERR_CRYPTO -> false
                    else -> throw SecurityFailure.failedImport
                }
            }
        }
    }

    fun ecdh(privateKey: NativeSecurityKey, publicKey: NativeSecurityKey): ByteArray = memScoped {
        val out = alloc<dp_transport_bytes_t>()
        SecurityFailure.fromCode(dp_transport_ecdh(privateKey.ref, publicKey.ref, out.ptr))?.let { throw it }
        try {
            copyBlob(out)
        } finally {
            dp_transport_bytes_free(out.ptr)
        }
    }
}

private fun copyBlob(blob: dp_transport_bytes_t): ByteArray {
    val size = blob.size.toInt()
    if (size == 0) return ByteArray(0)
    val ptr = blob.data ?: return ByteArray(0)
    return ptr.readBytes(size)
}