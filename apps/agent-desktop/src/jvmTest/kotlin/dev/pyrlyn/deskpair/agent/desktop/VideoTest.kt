package dev.pyrlyn.deskpair.agent.desktop

import dev.pyrlyn.deskpair.agent.EncodedFrame
import dev.pyrlyn.deskpair.protocol.StreamPause
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.PointerPointer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val SPS = 7
private const val PPS = 8
private const val IDR = 5
private const val SLICE = 1

/** The NAL unit types in an Annex B frame, read the way the Client reads them. */
private fun nalTypes(data: ByteArray): List<Int> =
    (0..data.size - 4).filter { data[it] == 0.toByte() && data[it + 1] == 0.toByte() && data[it + 2] == 1.toByte() }
        .map { data[it + 3].toInt() and 0x1F }

private class Pattern(val width: Int, val height: Int) {
    private val bytes = ByteArray(width * height * 4)
    private val native = BytePointer(bytes.size.toLong())

    fun picture(shift: Int): Picture {
        for (i in bytes.indices) bytes[i] = ((i / 4 % width) + (i / 4 / width) * 3 + shift * 9 + i % 4 * 40).toByte()
        native.position(0).put(bytes, 0, bytes.size)
        return Picture(native, width * 4, width, height)
    }
}

class VideoTest {
    @Test
    fun streamSizeIsBoundedAndEven() {
        assertEquals(1920 to 1080, streamSize(3840, 2160))
        assertEquals(1080 to 1920, streamSize(2160, 3840))
        assertEquals(1366 to 768, streamSize(1367, 769))
        assertEquals(2 to 2, streamSize(1, 1))
    }

    @Test
    fun keyframesStandOnTheirOwn() {
        val pattern = Pattern(1367, 769)
        H264Encoder(pattern.width, pattern.height).use { encoder ->
            val first = assertNotNull(encoder.encode(pattern.picture(0), keyframe = true, micros = 0))
            assertTrue(first.keyframe)
            assertEquals(1366 to 768, first.width to first.height)
            assertEquals(listOf(SPS, PPS, IDR), nalTypes(first.data))
            val second = assertNotNull(encoder.encode(pattern.picture(1), keyframe = false, micros = 33_000))
            assertEquals(false, second.keyframe)
            assertEquals(listOf(SLICE), nalTypes(second.data))
            val forced = assertNotNull(encoder.encodeAgain(keyframe = true, micros = 33_100))
            assertTrue(forced.keyframe)
            assertEquals(listOf(SPS, PPS, IDR), nalTypes(forced.data))
        }
    }

    /** Decodes a keyframe and returns Y, Cb and Cr in the middle of its left and right halves. */
    private fun decodeHalves(frame: EncodedFrame): List<List<Int>> {
        val context = avcodec.avcodec_alloc_context3(avcodec.avcodec_find_decoder(avcodec.AV_CODEC_ID_H264))
        val packet = avcodec.av_packet_alloc()
        val picture = avutil.av_frame_alloc()
        try {
            check(avcodec.avcodec_open2(context, null, null as PointerPointer<*>?) >= 0)
            check(avcodec.av_new_packet(packet, frame.data.size) >= 0)
            packet.data().put(frame.data, 0, frame.data.size)
            check(avcodec.avcodec_send_packet(context, packet) >= 0)
            avcodec.avcodec_send_packet(context, null)
            check(avcodec.avcodec_receive_frame(context, picture) >= 0)
            assertEquals(avutil.AVCOL_SPC_BT709, picture.colorspace())
            return listOf(1, 3).map { quarter ->
                List(3) { plane ->
                    val sub = if (plane == 0) 1 else 2
                    val x = frame.width * quarter / 4 / sub
                    val y = frame.height / 2 / sub
                    picture.data(plane).get(y.toLong() * picture.linesize(plane) + x).toInt() and 0xFF
                }
            }
        } finally {
            avutil.av_frame_free(picture)
            avcodec.av_packet_free(packet)
            avcodec.avcodec_free_context(context)
        }
    }

    @Test
    fun colorsSurviveEncoding() {
        val (width, height) = 640 to 360
        val pixels = ByteArray(width * height * 4)
        for (i in 0 until width * height) {
            // Left half red, right half blue, in BGRx.
            if (i % width < width / 2) pixels[i * 4 + 2] = -1 else pixels[i * 4] = -1
        }
        val native = BytePointer(pixels.size.toLong()).put(pixels, 0, pixels.size)
        val frame = H264Encoder(width, height).use {
            assertNotNull(it.encode(Picture(native, width * 4, width, height), keyframe = true, micros = 0))
        }
        // BT.709 limited range values for pure red and pure blue.
        val expected = listOf(listOf(63, 102, 240), listOf(32, 240, 118))
        decodeHalves(frame).flatten().zip(expected.flatten()).forEach { (seen, wanted) ->
            assertTrue(abs(seen - wanted) <= 4, "decoded $seen instead of $wanted")
        }
    }

    private class FakeSource(private val pictures: LinkedBlockingQueue<() -> Picture?>) : ScreenSource {
        @Volatile var closed = false
        override fun next(): Picture? = pictures.poll(10, TimeUnit.MILLISECONDS)?.invoke()
        override fun close() { closed = true }
    }

    @Test
    fun streamerRecoversAndAnswersKeyframeRequestsOnAStillScreen() {
        val pictures = LinkedBlockingQueue<() -> Picture?>()
        val frames = LinkedBlockingQueue<EncodedFrame>()
        val statuses = LinkedBlockingQueue<Any>()
        val sources = LinkedBlockingQueue<FakeSource>()
        val streamer = ScreenStreamer(
            { FakeSource(pictures).also(sources::add) },
            frames::add,
            { statuses.add(it ?: "live") },
        )
        fun frame() = assertNotNull(frames.poll(5, TimeUnit.SECONDS))
        try {
            pictures.add { Pattern(320, 200).picture(0) }
            assertTrue(frame().keyframe)
            streamer.requestKeyframe()
            assertTrue(frame().keyframe)

            // The screen changes its size.
            pictures.add { Pattern(200, 320).picture(0) }
            frame().let { assertEquals(Triple(200, 320, true), Triple(it.width, it.height, it.keyframe)) }

            pictures.add { throw CaptureStopped(StreamPause.INTERRUPTED, retry = true, "lock screen") }
            assertEquals(StreamPause.INTERRUPTED, statuses.poll(5, TimeUnit.SECONDS))
            assertTrue(sources.take().closed)
            pictures.add { Pattern(320, 200).picture(2) }
            assertTrue(frame().keyframe)
            assertEquals("live", statuses.poll(5, TimeUnit.SECONDS))
        } finally {
            streamer.stop()
        }
    }

    @Test
    fun aRefusalIsReportedOnceAndNotRepeated() {
        var opened = 0
        val statuses = LinkedBlockingQueue<Any>()
        ScreenStreamer(
            { opened++; throw CaptureStopped(StreamPause.PERMISSION_DENIED, retry = false, "declined") },
            {},
            { statuses.add(it ?: "live") },
        )
        assertEquals(StreamPause.PERMISSION_DENIED, statuses.poll(5, TimeUnit.SECONDS))
        assertEquals(null, statuses.poll(700, TimeUnit.MILLISECONDS))
        assertEquals(1, opened)
    }

    @Test
    fun pointsLandInsideTheirMonitor() {
        val second = Monitor(2, "Display 2", -1920, 100, 1920, 1080)
        assertEquals(-1920 to 100, second.toDesktop(0.0, 0.0))
        assertEquals(-1 to 1179, second.toDesktop(5000.0, 5000.0))
        assertEquals(0, absoluteCoordinate(0, 3840))
        assertEquals(65535, absoluteCoordinate(3839, 3840))
    }

    @Test
    fun windowsPictureSaysWhereItsPixelsStart() {
        fun file(bits: Short) = ByteBuffer.allocate(66).order(ByteOrder.LITTLE_ENDIAN).putInt(10, 66).putShort(28, bits)
        assertEquals(66, bitmapPixelOffset(file(32)))
        assertFailsWith<IllegalStateException> { bitmapPixelOffset(file(24)) }
        assertFailsWith<IllegalStateException> { bitmapPixelOffset(ByteBuffer.allocate(20)) }
    }
}
