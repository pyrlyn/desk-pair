package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.PeerId
import dev.pyrlyn.deskpair.session.Connection
import dev.pyrlyn.deskpair.session.HostTarget
import dev.pyrlyn.deskpair.session.Peer
import dev.pyrlyn.deskpair.session.TrustStore

/** A host seen on Bonjour; [key] is the trust-store key, not identity. */
public data class DiscoveredHost(
    val key: String,
    val displayName: String,
    val hostname: String,
    val port: Int,
)

public fun discoveredTarget(host: DiscoveredHost): HostTarget =
    HostTarget(host.key, host.displayName)

/** Manual TCP target when Bonjour is blocked. */
public data class ManualTarget(
    val hostname: String,
    val port: Int,
) {
    public fun toHostTarget(displayName: String): HostTarget =
        HostTarget("$MANUAL_TARGET_PREFIX$hostname:$port", displayName)
}

public expect class TransportIdentity {
    public val peer: Peer
    public val crypto: TransportCrypto
    public companion object {
        public fun loadOrCreate(storageDirectory: String, deviceName: String): TransportIdentity
    }
}

public expect class FileTrustStore(path: String) : TrustStore

/** Browse for Agent hosts; call [stop] when done. */
public expect class HostDiscovery(
    onHosts: (List<DiscoveredHost>) -> Unit,
) {
    public fun start()
    public fun stop()
}

/** Agent-side listen and Bonjour publish. */
public expect class HostEndpoint(
    identity: TransportIdentity,
) {
    public fun setAdvertising(enabled: Boolean)
    public fun localPort(): Int?
    public suspend fun acceptHandshake(): SecuredLink
    public fun close()
}

/** Client-side outbound connect and handshake. */
public expect class ClientEndpoint(
    identity: TransportIdentity,
) {
    public suspend fun connectDiscovered(host: DiscoveredHost): SecuredLink
    public suspend fun connectManual(target: ManualTarget): SecuredLink
}

/** Authenticated peer plus a session [Connection] after handshake. */
public data class SecuredLink(
    val authenticated: Peer,
    val connection: Connection,
)