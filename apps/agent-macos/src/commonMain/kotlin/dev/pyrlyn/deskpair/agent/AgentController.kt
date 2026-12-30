package dev.pyrlyn.deskpair.agent

import dev.pyrlyn.deskpair.files.FileTransfers
import dev.pyrlyn.deskpair.files.Transfer
import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.DisplayList
import dev.pyrlyn.deskpair.protocol.ErrorCode
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.SessionEnd
import dev.pyrlyn.deskpair.protocol.StreamPause
import dev.pyrlyn.deskpair.protocol.StreamStatus
import dev.pyrlyn.deskpair.protocol.VideoCodec
import dev.pyrlyn.deskpair.protocol.VideoFrame
import dev.pyrlyn.deskpair.protocol.Wire
import dev.pyrlyn.deskpair.session.Connection
import dev.pyrlyn.deskpair.session.Effect
import dev.pyrlyn.deskpair.session.HostMachine
import dev.pyrlyn.deskpair.session.HostState
import dev.pyrlyn.deskpair.session.LinkPump
import dev.pyrlyn.deskpair.session.Peer
import dev.pyrlyn.deskpair.session.Timing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Screen, input and permission access the Agent needs from its operating system. */
public interface AgentPlatform {
    /** What the Agent's user reads when the system refuses to show this screen. */
    public val captureDenied: String get() = "Screen Recording is not allowed for DeskPair Agent"

    /** What the Agent's user reads when the system shares this screen but refuses remote input; null while it does not. */
    public val inputDenied: String? get() = null

    public fun displays(): List<DisplayInfo>
    public fun screenRecordingAllowed(): Boolean
    public fun accessibilityAllowed(): Boolean

    /**
     * Starts capturing [displayId]. Callbacks may arrive on any thread. [onStatus] gets null when
     * frames flow and a pause reason when they stop.
     */
    public fun startStream(displayId: Long, onFrame: (EncodedFrame) -> Unit, onStatus: (StreamPause?) -> Unit)
    public fun stopStream()
    public fun requestKeyframe()

    /** Only called for input the session machine let through. */
    public fun inject(message: Message)
    public fun releaseInput()
}

public class EncodedFrame(
    public val data: ByteArray,
    public val keyframe: Boolean,
    public val width: Int,
    public val height: Int,
    public val micros: Long,
)

public data class AgentUi(
    val sharing: Boolean,
    val host: HostState,
    val displays: List<DisplayInfo> = emptyList(),
    val streaming: String? = null,
    val transfers: List<Transfer> = emptyList(),
)

/**
 * Runs the host side: one [HostMachine], one client link at a time, capture while view is
 * granted for the selected display, input only through the machine, files both ways. All
 * callbacks must run in [scope], which must be single-threaded.
 */
public class AgentController(
    private val scope: CoroutineScope,
    self: Peer,
    clock: () -> Long,
    private val platform: AgentPlatform,
    private val newTransfers: (send: (Message, ByteArray) -> Unit) -> FileTransfers,
    timing: Timing = Timing(),
    private val tickMillis: Long = 500,
) {
    private val machine = HostMachine(self, clock, timing)
    private val _ui = MutableStateFlow(AgentUi(sharing = false, host = machine.state))
    public val ui: StateFlow<AgentUi> = _ui.asStateFlow()

    private var link: LinkPump? = null
    private var transfers: FileTransfers? = null
    private var streaming: Long? = null
    private var needKeyframe = true
    private var announcedLive = false
    private var sequence = 0L
    private var sentDisplays: List<DisplayInfo>? = null
    private var streamNote: String? = null

    init {
        scope.launch {
            while (isActive) {
                delay(tickMillis)
                apply(machine.onTick())
                refreshDisplays()
            }
        }
        scope.launch {
            // Sends file chunks without letting them crowd out frames or fill memory.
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

    public fun setSharing(enabled: Boolean) {
        apply(if (enabled) machine.enable() else machine.disable())
        _ui.value = _ui.value.copy(sharing = enabled)
    }

    /** A new authenticated connection. Only one client at a time; others are told the host is busy. */
    public fun attach(connection: Connection) {
        // The last session's outcome stays on screen until the next Mac connects.
        if (_ui.value.sharing && machine.state is HostState.Ended) machine.enable()
        if (!machine.acceptsConnection()) {
            scope.launch {
                connection.send(Wire.encode(SessionEnd(ErrorCode.BUSY)))
                connection.close()
            }
            return
        }
        lateinit var pump: LinkPump
        pump = LinkPump(
            scope,
            connection,
            onFrame = { m, p -> if (link === pump) apply(machine.onMessage(m, p)) },
            onViolation = { if (link === pump) apply(machine.onProtocolViolation(it)) },
            onClosed = { if (link === pump) apply(machine.onConnectionLost()) },
        )
        link = pump
        transfers = newTransfers { m, p -> apply(machine.sendFileMessage(m, p)) }
        sequence = 0
        sentDisplays = null
        pump.start()
        apply(machine.onConnected(connection.peer))
    }

    public fun approve(): Unit = apply(machine.approve())
    public fun deny(): Unit = apply(machine.deny())
    public fun grant(capability: Capability): Unit = apply(machine.grant(capability))
    public fun revoke(capability: Capability): Unit = apply(machine.revoke(capability))
    public fun endSession(): Unit = apply(machine.endSession())

    public fun sendFiles(offer: (FileTransfers) -> Unit) {
        val t = transfers ?: return
        val s = machine.state as? HostState.Active ?: return
        if (Capability.FILES_TO_CLIENT in s.capabilities) offer(t)
    }

    public fun acceptFile(id: Long): Unit = run { transfers?.accept(id) }
    public fun declineFile(id: Long): Unit = run { transfers?.decline(id) }
    public fun cancelFile(id: Long): Unit = run { transfers?.cancel(id) }

    private fun apply(effects: List<Effect>) {
        for (e in effects) when (e) {
            is Effect.Send -> link?.send(e.message, e.payload)
            Effect.Close -> closeLink()
            is Effect.InjectInput -> platform.inject(e.message)
            Effect.ReleaseHeldInput -> platform.releaseInput()
            is Effect.FileMessage -> transfers?.onMessage(e.message, e.payload)
            is Effect.Frame -> Unit
        }
        sync()
    }

    private fun closeLink() {
        link?.close()
        link = null
        transfers?.connectionLost()
    }

    /** Brings capture and the display list in line with what the machine now allows. */
    private fun sync() {
        val active = machine.state as? HostState.Active
        val canView = active != null && Capability.VIEW in active.capabilities
        if (canView && sentDisplays == null) sendDisplays()
        if (!canView) sentDisplays = null
        val wanted = if (canView) active.selectedDisplay?.takeIf { id -> platform.displays().any { it.id == id } } else null
        if (wanted != streaming) {
            if (streaming != null) platform.stopStream()
            streaming = wanted
            streamNote = null
            if (wanted != null) startStream(wanted)
        }
        publish()
    }

    private fun startStream(displayId: Long) {
        needKeyframe = true
        announcedLive = false
        stream(StreamStatus(displayId, live = false, pause = StreamPause.STARTING))
        if (!platform.screenRecordingAllowed()) {
            streamNote = platform.captureDenied
            stream(StreamStatus(displayId, live = false, pause = StreamPause.PERMISSION_DENIED))
        }
        platform.startStream(
            displayId,
            onFrame = { f -> scope.launch { onFrame(displayId, f) } },
            onStatus = { pause -> scope.launch { onStatus(displayId, pause) } },
        )
    }

    private fun onStatus(displayId: Long, pause: StreamPause?) {
        if (streaming != displayId) return
        streamNote = when (pause) {
            null -> null
            StreamPause.PERMISSION_DENIED -> platform.captureDenied
            else -> "Screen capture stopped"
        }
        // Capture running is not enough to call the stream live: the Client drops frames that
        // arrive before "live", so the first keyframe announces it instead (see onFrame).
        if (pause != null) {
            announcedLive = false
            needKeyframe = true
            stream(StreamStatus(displayId, live = false, pause = pause))
        }
        publish()
    }

    private fun onFrame(displayId: Long, f: EncodedFrame) {
        val l = link ?: return
        if (streaming != displayId) return
        // A slow receiver gets fewer frames, never stale ones: drop until the queue drains, then
        // restart from a keyframe so the decoder never sees a frame whose reference was skipped.
        if (l.queuedBytes > FRAME_QUEUE_LIMIT) {
            if (!needKeyframe) platform.requestKeyframe()
            needKeyframe = true
            return
        }
        if (needKeyframe && !f.keyframe) return
        needKeyframe = false
        if (!announcedLive) {
            announcedLive = true
            stream(StreamStatus(displayId, live = true))
        }
        stream(VideoFrame(displayId, sequence++, VideoCodec.H264, f.keyframe, f.width, f.height, f.micros), f.data)
    }

    private fun refreshDisplays() {
        val active = machine.state as? HostState.Active ?: return
        if (Capability.VIEW !in active.capabilities) return
        if (platform.displays() != sentDisplays) {
            sendDisplays()
            sync()
        }
    }

    private fun sendDisplays() {
        val displays = platform.displays()
        sentDisplays = displays
        stream(DisplayList(displays))
    }

    private fun stream(message: Message, payload: ByteArray = ByteArray(0)) {
        for (e in machine.sendStream(message, payload)) if (e is Effect.Send) link?.send(e.message, e.payload)
    }

    private fun publish() {
        val t = transfers
        _ui.value = _ui.value.copy(
            host = machine.state,
            displays = sentDisplays.orEmpty(),
            streaming = when {
                streaming == null -> null
                streamNote != null -> streamNote
                else -> platform.inputDenied?.takeIf { controlGranted() } ?: "Sharing display $streaming"
            },
            transfers = t?.transfers?.value ?: _ui.value.transfers,
        )
    }

    private fun controlGranted(): Boolean =
        (machine.state as? HostState.Active)?.let { Capability.CONTROL in it.capabilities } == true

    private companion object {
        const val FRAME_QUEUE_LIMIT = 4L * 1024 * 1024
        const val FILE_QUEUE_LIMIT = 2L * 1024 * 1024
    }
}
