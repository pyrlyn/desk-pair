package dev.pyrlyn.deskpair.agent.desktop

import dev.pyrlyn.deskpair.protocol.StreamPause
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avdevice
import org.bytedeco.ffmpeg.global.avformat
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacpp.BytePointer
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val AREA_CHECK_NANOS = 1_000_000_000L
private const val BYTES_PER_PIXEL = 4
private const val BITMAP_HEADERS = 54
private const val BITMAP_PIXELS_AT = 10
private const val BITMAP_BITS_AT = 28

/** Reads one monitor through an FFmpeg screen grabber: `gdigrab` on Windows, `x11grab` on X11. */
internal class GrabSource(
    grabber: String,
    url: String,
    private val area: Monitor,
    private val options: Map<String, String>,
    private val currentArea: () -> Monitor?,
) : ScreenSource {
    private val context = AVFormatContext(null)
    private var current: AVPacket = avcodec.av_packet_alloc()
    private var previous: AVPacket = avcodec.av_packet_alloc()
    private var checkedAt = System.nanoTime()

    init {
        avdevice.avdevice_register_all()
        val format = avformat.av_find_input_format(grabber) ?: error("this FFmpeg has no $grabber")
        val dictionary = AVDictionary(null)
        val all = options + mapOf(
            "framerate" to "$FRAME_RATE",
            "video_size" to "${area.width}x${area.height}",
            "draw_mouse" to "1",
        )
        for ((k, v) in all) avutil.av_dict_set(dictionary, k, v, 0)
        val result = avformat.avformat_open_input(context, url, format, dictionary)
        avutil.av_dict_free(dictionary)
        if (result < 0) {
            close()
            throw CaptureStopped(StreamPause.INTERRUPTED, retry = true, "$grabber cannot open the screen: ${reason(result)}")
        }
    }

    override fun next(): Picture? {
        val now = System.nanoTime()
        if (now - checkedAt > AREA_CHECK_NANOS) {
            checkedAt = now
            val seen = currentArea() ?: throw CaptureStopped(StreamPause.DISPLAY_REMOVED, retry = true, "the display is gone")
            if (seen != area) throw DisplayChanged()
        }
        val swap = previous
        previous = current
        current = swap
        avcodec.av_packet_unref(current)
        val result = avformat.av_read_frame(context, current)
        if (result == avutil.AVERROR_EAGAIN()) return null
        if (result < 0) throw CaptureStopped(StreamPause.INTERRUPTED, retry = true, "reading the screen failed: ${reason(result)}")
        val stride = area.width * BYTES_PER_PIXEL
        val header = pixelOffset()
        check(current.size() >= header + stride * area.height) { "the screen picture is too short" }
        if (same(current, previous)) return null
        return Picture(BytePointer(current.data()).position(header.toLong()), stride, area.width, area.height)
    }

    override fun close() {
        avformat.avformat_close_input(context)
        avcodec.av_packet_free(current)
        avcodec.av_packet_free(previous)
    }

    private fun pixelOffset(): Int {
        val stream = context.streams(0).codecpar()
        if (stream.codec_id() == avcodec.AV_CODEC_ID_BMP) {
            return bitmapPixelOffset(BytePointer(current.data()).capacity(current.size().toLong()).asBuffer())
        }
        check(stream.format() == avutil.AV_PIX_FMT_BGR0) { "the screen does not use 32-bit color, which DeskPair needs" }
        return 0
    }

    private fun same(a: AVPacket, b: AVPacket): Boolean {
        if (a.size() != b.size() || b.data() == null) return false
        fun view(p: AVPacket) = BytePointer(p.data()).capacity(p.size().toLong()).asBuffer()
        return view(a) == view(b)
    }
}

/** `gdigrab` sends bitmap files, and only their headers tell where the pixels start and how wide they are. */
internal fun bitmapPixelOffset(file: ByteBuffer): Int {
    check(file.remaining() >= BITMAP_HEADERS) { "the screen picture is too short" }
    val header = file.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    val bits = header.getShort(BITMAP_BITS_AT).toInt()
    check(bits == BYTES_PER_PIXEL * 8) { "the screen uses $bits-bit color; DeskPair needs 32-bit" }
    return header.getInt(BITMAP_PIXELS_AT).also { check(it >= BITMAP_HEADERS) { "the screen picture has a broken header" } }
}

private fun reason(code: Int): String {
    val text = ByteArray(avutil.AV_ERROR_MAX_STRING_SIZE)
    avutil.av_strerror(code, text, text.size.toLong())
    return text.decodeToString().trimEnd('\u0000')
}
