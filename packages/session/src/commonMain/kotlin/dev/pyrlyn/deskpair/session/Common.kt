package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.ErrorCode
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.PeerId
import dev.pyrlyn.deskpair.protocol.ProtocolVersion

/** A peer as the transport authenticated it, with the name it gave (a hint, not identity). */
public data class Peer(val id: PeerId, val name: String) {
    /** Short form for people to compare on both screens when pairing. */
    public val shortCode: String get() = id.fingerprint.take(16).chunked(4).joinToString("-")
}

/** Something the app must do after a machine handled an event. */
public sealed interface Effect {
    public data class Send(val message: Message, val payload: ByteArray = ByteArray(0)) : Effect {
        override fun equals(other: Any?): Boolean =
            other is Send && message == other.message && payload.contentEquals(other.payload)

        override fun hashCode(): Int = 31 * message.hashCode() + payload.contentHashCode()
    }

    /** Close the connection; nothing more is sent or honored on it. */
    public data object Close : Effect

    /** Host only: inject this input event; emitted only while control is granted. */
    public data class InjectInput(val message: Message) : Effect

    /** Host only: release every key and button held on behalf of the remote side. */
    public data object ReleaseHeldInput : Effect

    /** A file message for the transfer layer, emitted only in an active session. */
    public data class FileMessage(val message: Message, val payload: ByteArray) : Effect {
        override fun equals(other: Any?): Boolean =
            other is FileMessage && message == other.message && payload.contentEquals(other.payload)

        override fun hashCode(): Int = 31 * message.hashCode() + payload.contentHashCode()
    }

    /** Client only: an encoded video frame for the decoder. */
    public data class Frame(val message: Message, val payload: ByteArray) : Effect {
        override fun equals(other: Any?): Boolean =
            other is Frame && message == other.message && payload.contentEquals(other.payload)

        override fun hashCode(): Int = 31 * message.hashCode() + payload.contentHashCode()
    }
}

/** Why a session ended, as both apps show it to people. */
public sealed interface EndReason {
    /** This side ended it. */
    public data object Local : EndReason
    public data object PeerEnded : EndReason

    /** The request was declined: by this side on the host, by the host on the client. */
    public data object Denied : EndReason
    public data object ApprovalExpired : EndReason
    public data object Busy : EndReason
    public data object Revoked : EndReason
    public data object ConnectionLost : EndReason
    public data class Incompatible(val local: ProtocolVersion, val remote: ProtocolVersion?) : EndReason

    /** The host presented a different key than the one paired under this name. */
    public data class IdentityChanged(val expected: PeerId, val actual: PeerId) : EndReason
    public data class ProtocolError(val detail: String) : EndReason

    public companion object {
        internal fun fromCode(code: ErrorCode): EndReason = when (code) {
            ErrorCode.HOST_ENDED, ErrorCode.CLIENT_ENDED -> PeerEnded
            ErrorCode.DENIED -> Denied
            ErrorCode.APPROVAL_EXPIRED -> ApprovalExpired
            ErrorCode.INCOMPATIBLE_VERSION -> Incompatible(ProtocolVersion.CURRENT, null)
            ErrorCode.REVOKED -> Revoked
            ErrorCode.BUSY -> Busy
            ErrorCode.TIMEOUT -> ConnectionLost
            ErrorCode.PROTOCOL_ERROR -> ProtocolError("reported by peer")
        }
    }
}

/** Timing rules shared by both machines. */
public data class Timing(
    val pingEveryMillis: Long = 2_000,
    /** No message at all for this long means the link is gone. */
    val silenceLimitMillis: Long = 8_000,
    val approvalLimitMillis: Long = 60_000,
)

internal fun isInput(message: Message): Boolean = inputSession(message) != null

internal fun inputSession(message: Message): Long? = when (message) {
    is dev.pyrlyn.deskpair.protocol.PointerMove -> message.session
    is dev.pyrlyn.deskpair.protocol.PointerButton -> message.session
    is dev.pyrlyn.deskpair.protocol.Scroll -> message.session
    is dev.pyrlyn.deskpair.protocol.KeyEvent -> message.session
    is dev.pyrlyn.deskpair.protocol.ReleaseAllInput -> message.session
    else -> null
}

internal fun isFileMessage(message: Message): Boolean = when (message) {
    is dev.pyrlyn.deskpair.protocol.FileOffer, is dev.pyrlyn.deskpair.protocol.FileAccept,
    is dev.pyrlyn.deskpair.protocol.FileDecline, is dev.pyrlyn.deskpair.protocol.FileChunk,
    is dev.pyrlyn.deskpair.protocol.FileEnd, is dev.pyrlyn.deskpair.protocol.FileCancel,
    is dev.pyrlyn.deskpair.protocol.FileResult,
    -> true
    else -> false
}
