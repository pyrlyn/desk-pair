@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package dev.pyrlyn.deskpair.client

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import deskpair.client.media.DPVideoDecoder
import dev.pyrlyn.deskpair.protocol.VideoCodec
import dev.pyrlyn.deskpair.protocol.VideoFrame
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import platform.Foundation.NSData
import platform.Foundation.NSLog
import platform.Foundation.create
import platform.posix.memcpy

/**
 * Turns the Agent's H.264 frames into pictures for the viewport. Runs on the main thread: decoding
 * without the asynchronous flag returns each picture before decode() does.
 */
public class VideoView {
    private val _picture = MutableStateFlow<ImageBitmap?>(null)
    public val picture: StateFlow<ImageBitmap?> = _picture.asStateFlow()

    private var waitingForKeyframe = true
    private val decoder = DPVideoDecoder { bgra, width, height ->
        if (bgra != null && width > 0 && height > 0) _picture.value = toImage(bgra, width, height)
    }

    private var received = 0L
    private var failed = 0L

    public fun onFrame(frame: VideoFrame, payload: ByteArray) {
        received++
        if (received == 1L) NSLog("DeskPair: first video frame, keyframe=%d bytes=%d", if (frame.keyframe) 1 else 0, payload.size)
        if (frame.codec != VideoCodec.H264) return
        // A delta frame without its keyframe would decode into garbage or nothing.
        if (waitingForKeyframe && !frame.keyframe) return
        waitingForKeyframe = false
        val ok = decoder.decode(payload.toNSData())
        if (!ok) {
            // Logged sparsely: a broken stream fails on every frame.
            if (failed++ % 300 == 0L) NSLog("DeskPair: video decode failed (%ld so far)", failed)
            if (frame.keyframe) waitingForKeyframe = true
        }
    }

    /** A new stream or session: the old picture must not be shown as the current screen. */
    public fun reset() {
        decoder.reset()
        waitingForKeyframe = true
        _picture.value = null
    }

    private fun toImage(bgra: NSData, width: Int, height: Int): ImageBitmap {
        val bytes = ByteArray(bgra.length.toInt())
        bytes.usePinned { memcpy(it.addressOf(0), bgra.bytes, bgra.length) }
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
        return Image.makeRaster(info, bytes, width * 4).toComposeImageBitmap()
    }
}

private fun ByteArray.toNSData(): NSData = usePinned {
    NSData.create(bytes = it.addressOf(0), length = size.toULong())
}
