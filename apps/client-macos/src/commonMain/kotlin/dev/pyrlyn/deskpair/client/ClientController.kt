package dev.pyrlyn.deskpair.client

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.files.FileTransfers
import dev.pyrlyn.deskpair.files.Transfer
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.VideoFrame
import dev.pyrlyn.deskpair.session.ClientMachine
import dev.pyrlyn.deskpair.session.ClientState
import dev.pyrlyn.deskpair.session.Connection
import dev.pyrlyn.deskpair.session.Effect
import dev.pyrlyn.deskpair.session.EndReason
import dev.pyrlyn.deskpair.session.HostTarget
import dev.pyrlyn.deskpair.session.LinkPump
import dev.pyrlyn.deskpair.session.Peer
import dev.pyrlyn.deskpair.session.StreamView
import dev.pyrlyn.deskpair.session.TrustStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    val transfers: List<Transfer> = emptyList(),
)

/**
 * Runs one client session at a time: a fresh [ClientMachine] per connection, a [LinkPump] and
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
    /** Receives every video frame the machine lets through; the app decodes it. */
    private val onVideo: (VideoFrame, ByteArray) -> Unit = { _, _ -> },
    /** Called when a new stream starts, so stale pictures are never shown as current. */
    private val onStreamReset: () -> Unit = {},
    private val newTransfers: ((send: (Message, ByteArray) -> Unit) -> FileTransfers)? = null,
) {
    private val _ui = MutableStateFlow(ClientUi(hosts, null))
    public val ui: StateFlow<ClientUi> = _ui.asStateFlow()

    /** Refreshes the host list, for example when Bonjour results change. */
    public fun updateHosts(hosts: List<HostEntry>) {
        _ui.value = _ui.value.copy(hosts = hosts)
    }

    private var machine: ClientMachine? = null
    private var target: HostTarget? = null
    private var link: LinkPump? = null
    private var transfers: FileTransfers? = null
    private var jobs = emptyList<Job>()

    init {
        scope.launch {
            // Sends file chunks without letting them crowd out input or fill memory.
            while (isActive) {
                val t = transfers
                val l = link
                if (t != null && l != null && t.pump()) {
                    publish()
                    l.awaitRoom(FILE_QUEUE_LIMIT)
                } else {
                    delay(20)
                }
            }
        }
    }

    public fun connect(entry: HostEntry) {
        if (machine?.state.let { it != null && it !is ClientState.Ended }) return
        val m = ClientMachine(self, trust, clock)
        machine = m
        target = entry.target
        transfers = null
        _ui.value = _ui.value.copy(requested = emptySet(), transfers = emptyList())
        onStreamReset()
        apply(m.connect(entry.target))
        val opener = scope.launch {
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
            lateinit var pump: LinkPump
            pump = LinkPump(
                scope,
                conn,
                onFrame = { msg, payload -> if (link === pump) apply(m.onMessage(msg, payload)) },
                onViolation = { if (link === pump) apply(m.onProtocolViolation(it)) },
                onClosed = { if (link === pump) apply(m.onConnectionLost()) },
            )
            link = pump
            transfers = newTransfers?.invoke { msg, payload -> apply(m.sendFileMessage(msg, payload)) }
            pump.start()
            apply(m.onConnected(conn.peer))
        }
        val ticker = scope.launch {
            while (isActive && m.state !is ClientState.Ended) {
                delay(tickMillis)
                apply(m.onTick())
            }
        }
        jobs = listOf(opener, ticker)
    }

    public fun request(capability: Capability) {
        val m = machine ?: return
        val effects = m.requestCapability(capability)
        if (effects.isNotEmpty()) _ui.value = _ui.value.copy(requested = _ui.value.requested + capability)
        apply(effects)
    }

    public fun selectDisplay(displayId: Long) {
        val m = machine ?: return
        onStreamReset()
        apply(m.selectDisplay(displayId))
    }

    /**
     * Sends one input event; the machine drops it without the control capability. [build] gets the
     * session id so input queued for an old session can never reach a new one.
     */
    public fun input(build: (session: Long) -> Message) {
        machine?.let { apply(it.input(build)) }
    }

    /** The pointer left the remote screen or the window lost focus: the host releases what it holds. */
    public fun releaseInput() {
        machine?.let { apply(it.focusLost()) }
    }

    public fun sendFiles(offer: (FileTransfers) -> Unit) {
        val t = transfers ?: return
        if (machine?.state !is ClientState.Active) return
        offer(t)
        publish()
    }

    public fun acceptFile(id: Long): Unit = run { transfers?.accept(id); publish() }
    public fun declineFile(id: Long): Unit = run { transfers?.decline(id); publish() }
    public fun cancelFile(id: Long): Unit = run { transfers?.cancel(id); publish() }

    public fun disconnect() {
        machine?.let { apply(it.disconnect()) }
    }

    /** Leaves the ended screen for the host list. */
    public fun dismiss() {
        if (machine?.state !is ClientState.Ended) return
        machine = null
        transfers = null
        _ui.value = _ui.value.copy(session = null, requested = emptySet(), transfers = emptyList())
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
            is Effect.Send -> link?.send(e.message, e.payload)
            Effect.Close -> close()
            is Effect.Frame -> (e.message as? VideoFrame)?.let { onVideo(it, e.payload) }
            is Effect.FileMessage -> transfers?.onMessage(e.message, e.payload)
            // Only a host injects input.
            is Effect.InjectInput, Effect.ReleaseHeldInput -> Unit
        }
        if (machine?.state is ClientState.Ended) transfers?.connectionLost()
        autoSelectDisplay()
        publish()
    }

    /** Shows the first display as soon as the host lists them, so viewing needs no extra click. */
    private fun autoSelectDisplay() {
        val m = machine ?: return
        val s = m.state as? ClientState.Active ?: return
        val first = s.displays.firstOrNull() ?: return
        if (!s.canView || s.stream != StreamView.None) return
        onStreamReset()
        apply(m.selectDisplay(first.id))
    }

    private fun close() {
        link?.close()
        link = null
        jobs.forEach { it.cancel() }
        jobs = emptyList()
    }

    private fun publish() {
        val state = machine?.state
        val granted = (state as? ClientState.Active)?.capabilities.orEmpty()
        _ui.value = _ui.value.copy(
            session = state,
            requested = _ui.value.requested - granted,
            transfers = transfers?.transfers?.value ?: _ui.value.transfers,
        )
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
                append(". Update both computers to the same release.")
            }
            is EndReason.IdentityChanged ->
                "This host's identity changed since you paired with it. The connection was refused. " +
                    "If the host was reinstalled, forget the old pairing and pair again."
            is EndReason.ProtocolError -> "The host sent something unexpected, so the session was closed."
        }
    }

}

/** File chunks wait while this much is queued, so video and input are not stuck behind them. */
private const val FILE_QUEUE_LIMIT = 2L * 1024 * 1024
