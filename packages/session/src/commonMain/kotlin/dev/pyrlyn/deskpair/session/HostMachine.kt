package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.CapabilityChanged
import dev.pyrlyn.deskpair.protocol.CapabilityRequest
import dev.pyrlyn.deskpair.protocol.ClientHello
import dev.pyrlyn.deskpair.protocol.DisplayList
import dev.pyrlyn.deskpair.protocol.ErrorCode
import dev.pyrlyn.deskpair.protocol.FileOffer
import dev.pyrlyn.deskpair.protocol.HostHello
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.PeerId
import dev.pyrlyn.deskpair.protocol.Ping
import dev.pyrlyn.deskpair.protocol.Pong
import dev.pyrlyn.deskpair.protocol.ProtocolVersion
import dev.pyrlyn.deskpair.protocol.ReleaseAllInput
import dev.pyrlyn.deskpair.protocol.SelectDisplay
import dev.pyrlyn.deskpair.protocol.SessionAccepted
import dev.pyrlyn.deskpair.protocol.SessionEnd
import dev.pyrlyn.deskpair.protocol.StreamStatus
import dev.pyrlyn.deskpair.protocol.VideoFrame
import dev.pyrlyn.deskpair.protocol.FileDecline
import dev.pyrlyn.deskpair.protocol.FileOutcome

public sealed interface HostState {
    /** Not advertising; no connection is accepted. */
    public data object Off : HostState
    public data object Advertising : HostState
    public data class AwaitingApproval(val client: Peer) : HostState

    /** [requested] holds capabilities the client asked for and the local user has not answered. */
    public data class Active(
        val client: Peer,
        val session: Long,
        val capabilities: Set<Capability>,
        val requested: Set<Capability>,
        val selectedDisplay: Long?,
    ) : HostState

    public data class Ended(val reason: EndReason, val client: Peer?) : HostState
}

/**
 * Host side of one session as a pure state machine. Nothing is granted without the local
 * user; input reaches [Effect.InjectInput] only while control is granted and only for the
 * current session; losing control or the session always yields [Effect.ReleaseHeldInput].
 */
public class HostMachine(
    private val self: Peer,
    private val clock: () -> Long,
    private val timing: Timing = Timing(),
    private val version: ProtocolVersion = ProtocolVersion.CURRENT,
    firstSessionId: Long = 1,
) {
    public var state: HostState = HostState.Off
        private set

    private var nextSession = firstSessionId
    private var authenticated: PeerId? = null
    private var awaitingSince = 0L
    private var lastReceived = 0L
    private var lastPing = 0L
    private var pingNonce = 0L

    public fun enable(): List<Effect> {
        if (state is HostState.Off || state is HostState.Ended) state = HostState.Advertising
        return emptyList()
    }

    /** Stops advertising and ends any session at once. */
    public fun disable(): List<Effect> {
        // A connection that has not sent its hello yet must go too: left open, it would keep
        // [acceptsConnection] false after sharing is switched back on.
        val pending = state is HostState.Advertising && authenticated != null
        val effects = endSession()
        state = HostState.Off
        authenticated = null
        return if (pending) effects + Effect.Close else effects
    }

    /** One controlling client at a time; a second connection gets this and is closed. */
    public fun refuseExtraConnection(): List<Effect> = listOf(Effect.Send(SessionEnd(ErrorCode.BUSY)), Effect.Close)

    public fun acceptsConnection(): Boolean = state is HostState.Advertising && authenticated == null

    public fun onConnected(peer: PeerId): List<Effect> {
        if (!acceptsConnection()) return refuseExtraConnection()
        authenticated = peer
        lastReceived = clock()
        lastPing = lastReceived
        return emptyList()
    }

    public fun onMessage(message: Message, payload: ByteArray = ByteArray(0)): List<Effect> {
        if (authenticated == null) return emptyList()
        lastReceived = clock()
        if (message is Ping) return listOf(Effect.Send(Pong(message.nonce)))
        if (message is Pong) return emptyList()
        if (message is SessionEnd) {
            if (state is HostState.Advertising) {
                authenticated = null
                return listOf(Effect.Close)
            }
            return finish(EndReason.PeerEnded, null)
        }
        return when (val s = state) {
            is HostState.Advertising -> onClientHello(message)
            is HostState.AwaitingApproval -> protocolError("unexpected message before approval")
            is HostState.Active -> onActive(s, message, payload)
            is HostState.Off, is HostState.Ended -> emptyList()
        }
    }

    // A bad or incompatible hello only drops that connection: the host keeps advertising, so a
    // stray LAN peer cannot switch sharing off by connecting with garbage.
    private fun onClientHello(message: Message): List<Effect> {
        if (message !is ClientHello || message.clientId != authenticated) {
            authenticated = null
            return listOf(Effect.Send(SessionEnd(ErrorCode.PROTOCOL_ERROR)), Effect.Close)
        }
        val hello = Effect.Send(HostHello(version, self.id, self.name))
        if (ProtocolVersion.negotiate(version, message.version) == null) {
            authenticated = null
            return listOf(hello, Effect.Send(SessionEnd(ErrorCode.INCOMPATIBLE_VERSION, "host speaks $version")), Effect.Close)
        }
        val client = Peer(message.clientId, message.clientName)
        state = HostState.AwaitingApproval(client)
        awaitingSince = clock()
        return listOf(hello)
    }

    private fun onActive(s: HostState.Active, message: Message, payload: ByteArray): List<Effect> {
        inputSession(message)?.let { session ->
            // Input from an older session or without control is dropped silently: it may simply
            // have been queued before a revocation reached the client.
            if (session != s.session || Capability.CONTROL !in s.capabilities) return emptyList()
            return listOf(if (message is ReleaseAllInput) Effect.ReleaseHeldInput else Effect.InjectInput(message))
        }
        return when (message) {
            is CapabilityRequest -> {
                if (message.capability !in s.capabilities) state = s.copy(requested = s.requested + message.capability)
                emptyList()
            }
            is SelectDisplay -> {
                if (Capability.VIEW in s.capabilities) state = s.copy(selectedDisplay = message.displayId)
                emptyList()
            }
            is FileOffer -> if (Capability.FILES_TO_HOST in s.capabilities) {
                listOf(Effect.FileMessage(message, payload))
            } else {
                listOf(Effect.Send(FileDecline(message.transferId, FileOutcome.DECLINED)))
            }
            else -> if (isFileMessage(message)) listOf(Effect.FileMessage(message, payload)) else protocolError("unexpected ${message::class.simpleName}")
        }
    }

    /** The frame reader rejected the peer's bytes; drop the connection and release any held input. */
    public fun onProtocolViolation(detail: String): List<Effect> = when (state) {
        is HostState.AwaitingApproval, is HostState.Active -> protocolError(detail)
        is HostState.Advertising -> {
            authenticated = null
            listOf(Effect.Close)
        }
        else -> emptyList()
    }

    /** The local user approved the waiting client. No capability is granted by this alone. */
    public fun approve(): List<Effect> {
        val s = state as? HostState.AwaitingApproval ?: return emptyList()
        val session = nextSession++
        state = HostState.Active(s.client, session, emptySet(), emptySet(), null)
        return listOf(Effect.Send(SessionAccepted(session)))
    }

    public fun deny(): List<Effect> {
        if (state !is HostState.AwaitingApproval) return emptyList()
        return finish(EndReason.Denied, SessionEnd(ErrorCode.DENIED))
    }

    public fun grant(capability: Capability): List<Effect> {
        val s = state as? HostState.Active ?: return emptyList()
        if (capability in s.capabilities) return emptyList()
        state = s.copy(capabilities = s.capabilities + capability, requested = s.requested - capability)
        return listOf(Effect.Send(CapabilityChanged(capability, granted = true)))
    }

    /** Takes a capability back mid-session. Revoking control releases held input first. */
    public fun revoke(capability: Capability): List<Effect> {
        val s = state as? HostState.Active ?: return emptyList()
        state = s.copy(capabilities = s.capabilities - capability, requested = s.requested - capability)
        if (capability !in s.capabilities) return emptyList()
        val release = if (capability == Capability.CONTROL) listOf(Effect.ReleaseHeldInput) else emptyList()
        return release + Effect.Send(CapabilityChanged(capability, granted = false))
    }

    /** The local user ends the session; works whatever the client does. */
    public fun endSession(): List<Effect> = when (state) {
        is HostState.AwaitingApproval -> finish(EndReason.Denied, SessionEnd(ErrorCode.DENIED))
        is HostState.Active -> finish(EndReason.Local, SessionEnd(ErrorCode.HOST_ENDED))
        else -> emptyList()
    }

    public fun sendFileMessage(message: Message, payload: ByteArray = ByteArray(0)): List<Effect> {
        require(isFileMessage(message)) { "not a file message" }
        val s = state as? HostState.Active ?: return emptyList()
        if (message is FileOffer && Capability.FILES_TO_CLIENT !in s.capabilities) return emptyList()
        return listOf(Effect.Send(message, payload))
    }

    /**
     * Display list, stream status or a video frame for the client. Pixels leave the host only
     * while view is granted, so a revocation stops the stream even if capture lags behind.
     */
    public fun sendStream(message: Message, payload: ByteArray = ByteArray(0)): List<Effect> {
        require(message is DisplayList || message is StreamStatus || message is VideoFrame) { "not a stream message" }
        val s = state as? HostState.Active ?: return emptyList()
        if (Capability.VIEW !in s.capabilities) return emptyList()
        if (message is VideoFrame && message.displayId != s.selectedDisplay) return emptyList()
        return listOf(Effect.Send(message, payload))
    }

    public fun onConnectionLost(): List<Effect> = when (state) {
        is HostState.AwaitingApproval, is HostState.Active -> finish(EndReason.ConnectionLost, null)
        is HostState.Advertising -> {
            authenticated = null
            emptyList()
        }
        else -> emptyList()
    }

    /** Call periodically: keep-alives, silent-link detection and approval expiry. */
    public fun onTick(): List<Effect> {
        val now = clock()
        return when (state) {
            is HostState.AwaitingApproval -> when {
                now - awaitingSince >= timing.approvalLimitMillis ->
                    finish(EndReason.ApprovalExpired, SessionEnd(ErrorCode.APPROVAL_EXPIRED))
                now - lastReceived >= timing.silenceLimitMillis -> finish(EndReason.ConnectionLost, null)
                else -> emptyList()
            }
            is HostState.Active -> when {
                now - lastReceived >= timing.silenceLimitMillis -> finish(EndReason.ConnectionLost, null)
                now - lastPing >= timing.pingEveryMillis -> {
                    lastPing = now
                    listOf(Effect.Send(Ping(++pingNonce)))
                }
                else -> emptyList()
            }
            // A client sends its hello right after the handshake. One that stays silent (for
            // example it lost the network just after connecting) would otherwise hold the only
            // connection slot for good, and every other client would be told the host is busy.
            is HostState.Advertising -> if (authenticated != null && now - lastReceived >= timing.silenceLimitMillis) {
                authenticated = null
                listOf(Effect.Close)
            } else {
                emptyList()
            }
            else -> emptyList()
        }
    }

    private fun protocolError(detail: String): List<Effect> =
        finish(EndReason.ProtocolError(detail), SessionEnd(ErrorCode.PROTOCOL_ERROR))

    private fun finish(reason: EndReason, farewell: SessionEnd?): List<Effect> {
        val client = when (val s = state) {
            is HostState.AwaitingApproval -> s.client
            is HostState.Active -> s.client
            else -> null
        }
        val hadControl = (state as? HostState.Active)?.capabilities?.contains(Capability.CONTROL) == true
        state = HostState.Ended(reason, client)
        authenticated = null
        return listOfNotNull(
            Effect.ReleaseHeldInput.takeIf { hadControl },
            farewell?.let { Effect.Send(it) },
            Effect.Close,
        )
    }
}
