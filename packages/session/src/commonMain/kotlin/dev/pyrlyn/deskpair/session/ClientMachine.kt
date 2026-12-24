package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.CapabilityChanged
import dev.pyrlyn.deskpair.protocol.CapabilityRequest
import dev.pyrlyn.deskpair.protocol.ClientHello
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.DisplayList
import dev.pyrlyn.deskpair.protocol.ErrorCode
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
import dev.pyrlyn.deskpair.protocol.StreamPause
import dev.pyrlyn.deskpair.protocol.StreamStatus
import dev.pyrlyn.deskpair.protocol.VideoFrame

/** How the user picked a host. [key] is what pairings are remembered under. */
public data class HostTarget(val key: String, val displayName: String)

/** What the client shows about the video stream. Only [Live] may be presented as current. */
public sealed interface StreamView {
    public data object None : StreamView
    public data class Live(val displayId: Long) : StreamView
    public data class Paused(val displayId: Long, val reason: StreamPause?) : StreamView
}

public sealed interface ClientState {
    public data object Idle : ClientState
    public data class Connecting(val target: HostTarget) : ClientState

    /** [firstPairing] is true when no earlier pairing exists under this target's key. */
    public data class AwaitingApproval(val target: HostTarget, val host: Peer, val firstPairing: Boolean) : ClientState

    public data class Active(
        val target: HostTarget,
        val host: Peer,
        val session: Long,
        val capabilities: Set<Capability>,
        val displays: List<DisplayInfo>,
        val stream: StreamView,
    ) : ClientState {
        val canView: Boolean get() = Capability.VIEW in capabilities
        val canControl: Boolean get() = Capability.CONTROL in capabilities
    }

    public data class Ended(val reason: EndReason, val host: Peer?) : ClientState
}

/**
 * Client side of one session as a pure state machine: callers feed events and carry out the
 * returned [Effect]s. It never sends input without the control capability, never pins a host
 * before the host approved, and never accepts a changed identity under a known pairing.
 */
public class ClientMachine(
    private val self: Peer,
    private val trust: TrustStore,
    private val clock: () -> Long,
    private val timing: Timing = Timing(),
    private val version: ProtocolVersion = ProtocolVersion.CURRENT,
) {
    public var state: ClientState = ClientState.Idle
        private set

    private var authenticated: PeerId? = null
    private var lastReceived = 0L
    private var lastPing = 0L
    private var pingNonce = 0L

    public fun connect(target: HostTarget): List<Effect> {
        if (state is ClientState.Connecting || state is ClientState.AwaitingApproval || state is ClientState.Active) {
            return emptyList()
        }
        state = ClientState.Connecting(target)
        authenticated = null
        return emptyList()
    }

    /** The transport finished its handshake and authenticated the host's key as [peer]. */
    public fun onConnected(peer: PeerId): List<Effect> {
        val target = (state as? ClientState.Connecting)?.target ?: return listOf(Effect.Close)
        val pinned = trust.pinned(target.key)
        if (pinned != null && pinned != peer) {
            return end(EndReason.IdentityChanged(pinned, peer), null, null)
        }
        authenticated = peer
        lastReceived = clock()
        lastPing = lastReceived
        return listOf(Effect.Send(ClientHello(version, self.id, self.name)))
    }

    public fun onMessage(message: Message, payload: ByteArray = ByteArray(0)): List<Effect> {
        if (state is ClientState.Idle || state is ClientState.Ended) return emptyList()
        lastReceived = clock()
        if (message is Ping) return listOf(Effect.Send(Pong(message.nonce)))
        if (message is Pong) return emptyList()
        if (message is SessionEnd) return end(endReasonFor(message), host(), null)
        return when (val s = state) {
            is ClientState.Connecting -> onHostHello(s, message)
            is ClientState.AwaitingApproval -> when (message) {
                is SessionAccepted -> {
                    trust.pin(s.target.key, s.host.id)
                    state = ClientState.Active(s.target, s.host, message.session, emptySet(), emptyList(), StreamView.None)
                    emptyList()
                }
                else -> protocolError("unexpected ${message::class.simpleName} before approval")
            }
            is ClientState.Active -> onActive(s, message, payload)
            is ClientState.Idle, is ClientState.Ended -> emptyList()
        }
    }

    private fun onHostHello(s: ClientState.Connecting, message: Message): List<Effect> {
        if (message !is HostHello) return protocolError("expected host-hello")
        if (message.hostId != authenticated) return protocolError("host-hello does not match the authenticated key")
        if (ProtocolVersion.negotiate(version, message.version) == null) {
            return end(EndReason.Incompatible(version, message.version), Peer(message.hostId, message.hostName), null)
        }
        val host = Peer(message.hostId, message.hostName)
        state = ClientState.AwaitingApproval(s.target, host, firstPairing = trust.pinned(s.target.key) == null)
        return emptyList()
    }

    private fun onActive(s: ClientState.Active, message: Message, payload: ByteArray): List<Effect> = when (message) {
        is CapabilityChanged -> {
            val caps = if (message.granted) s.capabilities + message.capability else s.capabilities - message.capability
            val stream = if (Capability.VIEW in caps) s.stream else StreamView.None
            state = s.copy(capabilities = caps, stream = stream)
            emptyList()
        }
        is DisplayList -> {
            val stream = when (val v = s.stream) {
                is StreamView.Live -> if (message.displays.none { it.id == v.displayId }) {
                    StreamView.Paused(v.displayId, StreamPause.DISPLAY_REMOVED)
                } else v
                else -> v
            }
            state = s.copy(displays = message.displays, stream = stream)
            emptyList()
        }
        is StreamStatus -> {
            if (!s.canView) {
                emptyList()
            } else {
                val view = if (message.live) StreamView.Live(message.displayId) else StreamView.Paused(message.displayId, message.pause)
                state = s.copy(stream = view)
                emptyList()
            }
        }
        // Frames that arrive while paused or for another display are dropped: showing them would
        // present stale or wrong content as the live screen.
        is VideoFrame -> if ((s.stream as? StreamView.Live)?.displayId == message.displayId) {
            listOf(Effect.Frame(message, payload))
        } else emptyList()
        else -> if (isFileMessage(message)) listOf(Effect.FileMessage(message, payload)) else protocolError("unexpected ${message::class.simpleName}")
    }

    /** The frame reader rejected the peer's bytes; the link cannot be trusted any more. */
    public fun onProtocolViolation(detail: String): List<Effect> = when (state) {
        is ClientState.Connecting, is ClientState.AwaitingApproval, is ClientState.Active -> protocolError(detail)
        else -> emptyList()
    }

    public fun requestCapability(capability: Capability): List<Effect> {
        val s = state as? ClientState.Active ?: return emptyList()
        if (capability in s.capabilities) return emptyList()
        return listOf(Effect.Send(CapabilityRequest(capability)))
    }

    public fun selectDisplay(displayId: Long): List<Effect> {
        val s = state as? ClientState.Active ?: return emptyList()
        if (!s.canView || s.displays.none { it.id == displayId }) return emptyList()
        state = s.copy(stream = StreamView.Paused(displayId, StreamPause.STARTING))
        return listOf(Effect.Send(SelectDisplay(displayId)))
    }

    /**
     * Sends one input event built for the current session. Returns nothing without the control
     * capability, so view-only sessions cannot send input whatever the UI does.
     */
    public fun input(build: (session: Long) -> Message): List<Effect> {
        val s = state as? ClientState.Active ?: return emptyList()
        if (!s.canControl) return emptyList()
        val message = build(s.session)
        require(inputSession(message) == s.session) { "not an input message for this session" }
        return listOf(Effect.Send(message))
    }

    /** The viewport lost focus: the host must not keep keys or buttons held for us. */
    public fun focusLost(): List<Effect> {
        val s = state as? ClientState.Active ?: return emptyList()
        if (!s.canControl) return emptyList()
        return listOf(Effect.Send(ReleaseAllInput(s.session)))
    }

    public fun sendFileMessage(message: Message, payload: ByteArray = ByteArray(0)): List<Effect> {
        require(isFileMessage(message)) { "not a file message" }
        if (state !is ClientState.Active) return emptyList()
        return listOf(Effect.Send(message, payload))
    }

    public fun disconnect(): List<Effect> = when (state) {
        is ClientState.Connecting, is ClientState.AwaitingApproval, is ClientState.Active ->
            end(EndReason.Local, host(), SessionEnd(ErrorCode.CLIENT_ENDED))
        else -> emptyList()
    }

    public fun onConnectionLost(): List<Effect> = when (state) {
        is ClientState.Connecting, is ClientState.AwaitingApproval, is ClientState.Active ->
            end(EndReason.ConnectionLost, host(), null)
        else -> emptyList()
    }

    /** Call periodically: sends keep-alives and detects a silent link. */
    public fun onTick(): List<Effect> {
        // After the handshake the host answers the hello at once; without this check a host that
        // never does would leave the client connecting for good.
        val awaitingHello = state is ClientState.Connecting && authenticated != null
        if (!awaitingHello && state !is ClientState.AwaitingApproval && state !is ClientState.Active) return emptyList()
        val now = clock()
        if (now - lastReceived >= timing.silenceLimitMillis) return end(EndReason.ConnectionLost, host(), null)
        if (awaitingHello || now - lastPing < timing.pingEveryMillis) return emptyList()
        lastPing = now
        return listOf(Effect.Send(Ping(++pingNonce)))
    }

    private fun host(): Peer? = when (val s = state) {
        is ClientState.AwaitingApproval -> s.host
        is ClientState.Active -> s.host
        else -> null
    }

    private fun endReasonFor(m: SessionEnd): EndReason = when (m.code) {
        ErrorCode.INCOMPATIBLE_VERSION -> EndReason.Incompatible(version, null)
        else -> EndReason.fromCode(m.code)
    }

    private fun protocolError(detail: String): List<Effect> =
        end(EndReason.ProtocolError(detail), host(), SessionEnd(ErrorCode.PROTOCOL_ERROR))

    private fun end(reason: EndReason, host: Peer?, farewell: SessionEnd?): List<Effect> {
        state = ClientState.Ended(reason, host)
        authenticated = null
        return listOfNotNull(farewell?.let { Effect.Send(it) }, Effect.Close)
    }
}
