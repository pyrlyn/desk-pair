package dev.pyrlyn.deskpair.protocol

import kotlinx.serialization.Serializable

/**
 * Wire protocol version. Peers with the same [major] can talk; they use the lower [minor].
 * A minor bump may only add optional fields or messages that are sent after negotiation
 * confirms the peer understands them.
 */
@Serializable
public data class ProtocolVersion(val major: Int, val minor: Int) : Comparable<ProtocolVersion> {
    override fun compareTo(other: ProtocolVersion): Int =
        compareValuesBy(this, other, ProtocolVersion::major, ProtocolVersion::minor)

    override fun toString(): String = "$major.$minor"

    public companion object {
        public val CURRENT: ProtocolVersion = ProtocolVersion(1, 0)

        /** The version both sides speak, or null when they cannot talk at all. */
        public fun negotiate(local: ProtocolVersion, remote: ProtocolVersion): ProtocolVersion? =
            if (local.major != remote.major) null else minOf(local, remote)
    }
}
