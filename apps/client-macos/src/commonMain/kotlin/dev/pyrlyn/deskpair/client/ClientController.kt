package dev.pyrlyn.deskpair.client

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.Decoded
import dev.pyrlyn.deskpair.protocol.FrameReader
import dev.pyrlyn.deskpair.protocol.Wire
import dev.pyrlyn.deskpair.session.ClientMachine
import dev.pyrlyn.deskpair.session.ClientState
import dev.pyrlyn.deskpair.session.Connection
import dev.pyrlyn.deskpair.session.Effect
import dev.pyrlyn.deskpair.session.EndReason
import dev.pyrlyn.deskpair.session.HostTarget
import dev.pyrlyn.deskpair.session.Peer
import dev.pyrlyn.deskpair.session.TrustStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** A host the user can pick, and how to open an authenticated connection to it. */
public class HostEntry(
    public val target: HostTarget,
    /** Shown next to the name, e.g. "Simulated" until the real transport exists. */
    public val note: String?,
    public val open: suspend () -> Connection,
)

public data class ClientUi(
    val hosts: List<HostEntry>,
    /** Null while the host list is shown. */
    val session: ClientState?,
    /** Capabilities asked for and not granted yet. */
    val requested: Set<Capability> = emptySet(),
)

/**
 * Runs one client session at a time: a fresh [ClientMachine] per connection, a reader loop and
 * a keep-alive ticker. All work runs in [scope], which must be single-threaded (the main
 * dispatcher in the app), because the machine itself is not thread-safe.
 */
public class ClientController(
    private val scope: CoroutineScope,
    private val self: Peer,
    private val trust: TrustStore,
    private val clock: () -> Long,
    hosts: List<HostEntry>,
    private val tickMillis: Long = 500,
) {
    private val _ui = MutableStateFlow(ClientUi(hosts, null))
    public val ui: StateFlow<ClientUi> = _ui.asStateFlow()

    /** Refreshes the host list (for example when Bonjour results change). Ignored during an active session. */
    public fun updateHosts(hosts: List<HostEntry>) {
        if (machine != null && machine?.state !is ClientState.Ended) return
        _ui.value = _ui.value.copy(hosts = hosts)
    }

    private var machine: ClientMachine? = null
    private var target: HostTarget? = null
    private var outbox: Channel<Effect>? = null
    private var jobs = emptyList<Job>()

    public fun connect(entry: HostEntry) {
        if (machine?.state.let { it != null && it !is ClientState.Ended }) return
        val m = ClientMachine(self, trust, clock)
        machine = m
        target = entry.target
        _ui.value = _ui.value.copy(requested = emptySet())
        apply(m.connect(entry.target))
        val reader = scope.launch {
            val conn = try {
                entry.open()
            } catch (e: Exception) {
                // The reason is shown as a lost connection; transport details may hold addresses.
                apply(m.onConnectionLost())
                return@launch
            }
            if (machine !== m || m.state !is ClientState.Connecting) {
                conn.close()
                return@launch
            }
            // One writer keeps messages in order and closes the link only after they are sent.
            val out = Channel<Effect>(Channel.UNLIMITED)
            outbox = out
            scope.launch {
                for (e in out) {
                    if (e is Effect.Send) {
                        if (!conn.send(Wire.encode(e.message, e.payload))) break
                    }
                }
                conn.close()
            }
            apply(m.onConnected(conn.peer))
            val frames = FrameReader()
            while (isActive) {
                val bytes = conn.receive() ?: break
                for (d in frames.feed(bytes)) {
                    when (d) {
                        is Decoded.Frame -> apply(m.onMessage(d.message, d.payload))
                        is Decoded.Invalid -> apply(m.onProtocolViolation(d.reason))
                    }
                }
                if (m.state is ClientState.Ended) break
            }
            apply(m.onConnectionLost())
        }
        val ticker = scope.launch {
            while (isActive && m.state !is ClientState.Ended) {
                delay(tickMillis)
                apply(m.onTick())
            }
        }
        jobs = listOf(reader, ticker)
    }

    public fun request(capability: Capability) {
        val m = machine ?: return
        val effects = m.requestCapability(capability)
        if (effects.isNotEmpty()) _ui.value = _ui.value.copy(requested = _ui.value.requested + capability)
        apply(effects)
    }

    public fun disconnect() {
        machine?.let { apply(it.disconnect()) }
    }

    /** Leaves the ended screen for the host list. */
    public fun dismiss() {
        if (machine?.state !is ClientState.Ended) return
        machine = null
        _ui.value = _ui.value.copy(session = null, requested = emptySet())
    }

    /**
     * Drops the pairing that a changed identity collided with, so the next connection starts a
     * fresh pairing that the host must approve again. Only offered after the refusal itself.
     */
    public fun forgetPairing() {
        val ended = machine?.state as? ClientState.Ended ?: return
        if (ended.reason !is EndReason.IdentityChanged) return
        target?.let { trust.forget(it.key) }
        dismiss()
    }

    private fun apply(effects: List<Effect>) {
        for (e in effects) when (e) {
            is Effect.Send -> outbox?.trySend(e)
            Effect.Close -> close()
            // Frames and files arrive with M2 and M4; the shell drops them.
            is Effect.Frame, is Effect.FileMessage, is Effect.InjectInput, Effect.ReleaseHeldInput -> Unit
        }
        publish()
    }

    private fun close() {
        outbox?.close()
        outbox = null
        jobs.forEach { it.cancel() }
        jobs = emptyList()
    }

    private fun publish() {
        val state = machine?.state
        val granted = (state as? ClientState.Active)?.capabilities.orEmpty()
        _ui.value = _ui.value.copy(session = state, requested = _ui.value.requested - granted)
    }

    public companion object {
        /** Plain-language reason for the ended screen. Never includes keys or addresses. */
        public fun describe(reason: EndReason): String = when (reason) {
            EndReason.Local -> "You ended the session."
            EndReason.PeerEnded -> "The host ended the session."
            EndReason.Denied -> "The host declined the request."
            EndReason.ApprovalExpired -> "Nobody answered the request on the host in time."
            EndReason.Busy -> "The host is already in a session with another Mac."
            EndReason.Revoked -> "The host revoked access."
            EndReason.ConnectionLost -> "The connection to the host was lost."
            is EndReason.Incompatible -> buildString {
                append("This host runs an incompatible DeskPair version")
                reason.remote?.let { append(" (protocol $it, this Mac speaks ${reason.local})") }
                append(". Update both Macs to the same release.")
            }
            is EndReason.IdentityChanged ->
                "This host's identity changed since you paired with it. The connection was refused. " +
                    "If the host was reinstalled, forget the old pairing and pair again."
            is EndReason.ProtocolError -> "The host sent something unexpected, so the session was closed."
        }
    }
}
