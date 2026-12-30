package dev.pyrlyn.deskpair.agent.desktop

import dev.pyrlyn.deskpair.agent.EncodedFrame
import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.ffmpeg.global.swscale
import org.bytedeco.ffmpeg.swscale.SwsContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.DoublePointer
import org.bytedeco.javacpp.IntPointer
import org.bytedeco.javacpp.PointerPointer
import kotlin.math.max

/** Longest side of the encoded image, as on macOS; bounds bandwidth on high-density displays. */
private const val MAX_STREAM_PIXELS = 1920
private const val BIT_RATE = 8_000_000L
private const val FRAMES_PER_KEYFRAME = 240
internal const val FRAME_RATE = 30

/** Scales the picture down to the stream limit. H.264 with 4:2:0 color needs even sides. */
internal fun streamSize(width: Int, height: Int): Pair<Int, Int> {
    val longest = max(width, height)
    val scale = if (longest > MAX_STREAM_PIXELS) MAX_STREAM_PIXELS.toDouble() / longest else 1.0
    fun side(n: Int) = max(2, (n * scale).toInt() / 2 * 2)
    return side(width) to side(height)
}

/** Encodes BGRx pictures of one size to Annex B H.264 that carries its parameter sets in keyframes. */
internal class H264Encoder(val sourceWidth: Int, val sourceHeight: Int) : AutoCloseable {
    private val size = streamSize(sourceWidth, sourceHeight)
    private val context: AVCodecContext
    private val scaler: SwsContext
    private val frame: AVFrame = avutil.av_frame_alloc()
    private val packet: AVPacket = avcodec.av_packet_alloc()
    private var lastPts = -1L

    // The converter always reads four planes, although this format has one.
    private val planes = PointerPointer<BytePointer>(PLANES)
    private val strides = IntPointer(PLANES)

    init {
        for (i in 0 until PLANES) {
            planes.put(i, null as BytePointer?)
            strides.put(i, 0)
        }
        avutil.av_log_set_level(avutil.AV_LOG_ERROR)
        val (width, height) = size
        // By name: the other H.264 encoders in FFmpeg are GPL or need particular hardware.
        val codec = avcodec.avcodec_find_encoder_by_name("libopenh264") ?: error("this FFmpeg has no libopenh264")
        context = avcodec.avcodec_alloc_context3(codec)
            .width(width).height(height)
            .pix_fmt(avutil.AV_PIX_FMT_YUV420P)
            .bit_rate(BIT_RATE)
            .gop_size(FRAMES_PER_KEYFRAME)
            .max_b_frames(0)
            .thread_count(1)
            .slices(1)
            .color_range(avutil.AVCOL_RANGE_MPEG)
            .colorspace(avutil.AVCOL_SPC_BT709)
            .color_primaries(avutil.AVCOL_PRI_BT709)
            .color_trc(avutil.AVCOL_TRC_BT709)
        context.time_base(avutil.av_make_q(1, MILLIS_PER_SECOND))
        context.framerate(avutil.av_make_q(FRAME_RATE, 1))
        check(avcodec.avcodec_open2(context, codec, null as PointerPointer<*>?) >= 0) { "cannot open the H.264 encoder" }

        frame.width(width).height(height).format(avutil.AV_PIX_FMT_YUV420P)
            .color_range(avutil.AVCOL_RANGE_MPEG).colorspace(avutil.AVCOL_SPC_BT709)
        check(avutil.av_frame_get_buffer(frame, 0) >= 0) { "no memory for a video frame" }

        scaler = swscale.sws_getContext(
            sourceWidth, sourceHeight, avutil.AV_PIX_FMT_BGR0,
            width, height, avutil.AV_PIX_FMT_YUV420P,
            swscale.SWS_BILINEAR, null, null, null as DoublePointer?,
        ) ?: error("cannot convert screen pictures")
        val rgb = swscale.sws_getCoefficients(swscale.SWS_CS_DEFAULT)
        val bt709 = swscale.sws_getCoefficients(swscale.SWS_CS_ITU709)
        swscale.sws_setColorspaceDetails(scaler, rgb, 1, bt709, 0, 0, 1 shl 16, 1 shl 16)
    }

    fun encode(picture: Picture, keyframe: Boolean, micros: Long): EncodedFrame? {
        // The encoder may still hold a reference to the last picture's buffer.
        check(avutil.av_frame_make_writable(frame) >= 0) { "no memory for a video frame" }
        planes.put(0L, picture.data)
        strides.put(0L, picture.stride)
        val rows = swscale.sws_scale(scaler, planes, strides, 0, sourceHeight, frame.data(), frame.linesize())
        check(rows == size.second) { "converting the screen picture failed" }
        return encodeAgain(keyframe, micros)
    }

    /** Encodes the last picture once more, for a receiver that needs a fresh start. */
    fun encodeAgain(keyframe: Boolean, micros: Long): EncodedFrame? {
        // Two pictures may share a millisecond, but the encoder needs growing timestamps.
        lastPts = max(lastPts + 1, micros / 1000)
        frame.pts(lastPts)
        frame.pict_type(if (keyframe) avutil.AV_PICTURE_TYPE_I else avutil.AV_PICTURE_TYPE_NONE)
        check(avcodec.avcodec_send_frame(context, frame) >= 0) { "H.264 encoding failed" }
        if (avcodec.avcodec_receive_packet(context, packet) < 0) return null
        val bytes = ByteArray(packet.size())
        packet.data().position(0).get(bytes)
        val key = packet.flags() and avcodec.AV_PKT_FLAG_KEY != 0
        avcodec.av_packet_unref(packet)
        return EncodedFrame(bytes, key, size.first, size.second, micros)
    }

    override fun close() {
        planes.close()
        strides.close()
        swscale.sws_freeContext(scaler)
        avcodec.av_packet_free(packet)
        avutil.av_frame_free(frame)
        avcodec.avcodec_free_context(context)
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1000
        const val PLANES = 4L
    }
}
