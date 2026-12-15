package dev.pyrlyn.deskpair.protocol

import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable

/**
 * A peer's identity: the lowercase hex SHA-256 fingerprint of its long-term public key.
 * The transport authenticates it; names and addresses from discovery are only hints.
 */
@Serializable
@JvmInline
public value class PeerId(public val fingerprint: String) {
    public val isWellFormed: Boolean
        get() = fingerprint.length == 64 && fingerprint.all { it in '0'..'9' || it in 'a'..'f' }

    override fun toString(): String = fingerprint
}
