package dev.pyrlyn.deskpair.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Every control message on the wire. The JSON `type` field names the subclass.
 * [VideoFrame] and [FileChunk] travel with a binary payload in the same frame; no other
 * message may carry one.
 */
@Serializable
public sealed interface Message

// Handshake and approval.

/** First message of the client. The host answers with [HostHello] or [SessionEnd]. */
@Serializable
@SerialName("client-hello")
public data class ClientHello(val version: ProtocolVersion, val clientId: PeerId, val clientName: String) : Message

/** The host's identity; it then waits for its local user to approve or deny the session. */
@Serializable
@SerialName("host-hello")
public data class HostHello(val version: ProtocolVersion, val hostId: PeerId, val hostName: String) : Message

/** The host's user approved the session. No capability is granted yet. */
@Serializable
@SerialName("session-accepted")
public data class SessionAccepted(val session: Long) : Message

/** Either side ends the session. After it, nothing from that session is honored. */
@Serializable
@SerialName("session-end")
public data class SessionEnd(val code: ErrorCode, val detail: String? = null) : Message

// Capabilities.

@Serializable
@SerialName("capability-request")
public data class CapabilityRequest(val capability: Capability) : Message

/** The host grants or revokes one capability, possibly mid-session and unprompted. */
@Serializable
@SerialName("capability-changed")
public data class CapabilityChanged(val capability: Capability, val granted: Boolean) : Message

// Displays and video.

/** One host display. Input coordinates are in points of this display, origin top-left. */
@Serializable
public data class DisplayInfo(
    val id: Long,
    val name: String,
    val widthPoints: Int,
    val heightPoints: Int,
    val pixelWidth: Int,
    val pixelHeight: Int,
)

@Serializable
@SerialName("display-list")
public data class DisplayList(val displays: List<DisplayInfo>) : Message

@Serializable
@SerialName("select-display")
public data class SelectDisplay(val displayId: Long) : Message

/** Stream liveness. While [live] is false the client shows the stream as paused, never as current. */
@Serializable
@SerialName("stream-status")
public data class StreamStatus(val displayId: Long, val live: Boolean, val pause: StreamPause? = null) : Message

/** Header of one encoded video frame; the frame's binary payload is the encoded data. */
@Serializable
@SerialName("video-frame")
public data class VideoFrame(
    val displayId: Long,
    val sequence: Long,
    val codec: VideoCodec,
    val keyframe: Boolean,
    val pixelWidth: Int,
    val pixelHeight: Int,
    val timestampMicros: Long,
) : Message

// Input. Every input message names its session, so input queued for an old session is dropped.

@Serializable
@SerialName("pointer-move")
public data class PointerMove(val session: Long, val displayId: Long, val x: Double, val y: Double) : Message

@Serializable
@SerialName("pointer-button")
public data class PointerButton(
    val session: Long,
    val displayId: Long,
    val x: Double,
    val y: Double,
    val button: MouseButton,
    val pressed: Boolean,
    val clickCount: Int = 1,
) : Message

@Serializable
@SerialName("scroll")
public data class Scroll(val session: Long, val deltaX: Double, val deltaY: Double, val precise: Boolean) : Message

/** [keyCode] is the macOS virtual key code, so physical keys map the same under any layout. */
@Serializable
@SerialName("key")
public data class KeyEvent(
    val session: Long,
    val keyCode: Int,
    val pressed: Boolean,
    val modifiers: Set<Modifier> = emptySet(),
) : Message

/** Release every key and button the host holds for this session. */
@Serializable
@SerialName("release-all-input")
public data class ReleaseAllInput(val session: Long) : Message

// Files. The side that offers is the sender; the receiver chooses the destination.

@Serializable
@SerialName("file-offer")
public data class FileOffer(val transferId: Long, val name: String, val size: Long) : Message

@Serializable
@SerialName("file-accept")
public data class FileAccept(val transferId: Long) : Message

@Serializable
@SerialName("file-decline")
public data class FileDecline(val transferId: Long, val outcome: FileOutcome) : Message

/** Header of one chunk; the frame's binary payload is the data at [offset]. */
@Serializable
@SerialName("file-chunk")
public data class FileChunk(val transferId: Long, val offset: Long) : Message

/** All chunks sent; [sha256] is the lowercase hex digest of the whole file. */
@Serializable
@SerialName("file-end")
public data class FileEnd(val transferId: Long, val sha256: String) : Message

@Serializable
@SerialName("file-cancel")
public data class FileCancel(val transferId: Long) : Message

/** The receiver's verdict; only [FileOutcome.COMPLETED] means the file was published. */
@Serializable
@SerialName("file-result")
public data class FileResult(val transferId: Long, val outcome: FileOutcome) : Message

// Liveness.

@Serializable
@SerialName("ping")
public data class Ping(val nonce: Long) : Message

@Serializable
@SerialName("pong")
public data class Pong(val nonce: Long) : Message
