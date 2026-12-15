package dev.pyrlyn.deskpair.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Rights the host grants one at a time; viewing never implies control. */
@Serializable
public enum class Capability {
    @SerialName("view") VIEW,
    @SerialName("control") CONTROL,
    @SerialName("files-to-host") FILES_TO_HOST,
    @SerialName("files-to-client") FILES_TO_CLIENT,
}

/** Why a session ended or a request was refused. Never carries secrets. */
@Serializable
public enum class ErrorCode {
    @SerialName("host-ended") HOST_ENDED,
    @SerialName("client-ended") CLIENT_ENDED,
    @SerialName("denied") DENIED,
    @SerialName("approval-expired") APPROVAL_EXPIRED,
    @SerialName("incompatible-version") INCOMPATIBLE_VERSION,
    @SerialName("revoked") REVOKED,
    @SerialName("busy") BUSY,
    @SerialName("timeout") TIMEOUT,
    @SerialName("protocol-error") PROTOCOL_ERROR,
}

/** Why the stream is not live; the client must not present the last frame as current. */
@Serializable
public enum class StreamPause {
    @SerialName("starting") STARTING,
    @SerialName("permission-denied") PERMISSION_DENIED,
    @SerialName("display-changed") DISPLAY_CHANGED,
    @SerialName("display-removed") DISPLAY_REMOVED,
    @SerialName("screen-locked") SCREEN_LOCKED,
    @SerialName("interrupted") INTERRUPTED,
}

@Serializable
public enum class VideoCodec {
    @SerialName("h264") H264,
    @SerialName("hevc") HEVC,
}

@Serializable
public enum class MouseButton {
    @SerialName("left") LEFT,
    @SerialName("right") RIGHT,
    @SerialName("middle") MIDDLE,
}

@Serializable
public enum class Modifier {
    @SerialName("shift") SHIFT,
    @SerialName("control") CONTROL,
    @SerialName("option") OPTION,
    @SerialName("command") COMMAND,
    @SerialName("caps-lock") CAPS_LOCK,
    @SerialName("function") FUNCTION,
}

/** Final state of a file transfer, reported by the receiver. */
@Serializable
public enum class FileOutcome {
    @SerialName("completed") COMPLETED,
    @SerialName("declined") DECLINED,
    @SerialName("cancelled") CANCELLED,
    @SerialName("name-conflict") NAME_CONFLICT,
    @SerialName("insufficient-space") INSUFFICIENT_SPACE,
    @SerialName("invalid-name") INVALID_NAME,
    @SerialName("too-large") TOO_LARGE,
    @SerialName("hash-mismatch") HASH_MISMATCH,
    @SerialName("failed") FAILED,
}
