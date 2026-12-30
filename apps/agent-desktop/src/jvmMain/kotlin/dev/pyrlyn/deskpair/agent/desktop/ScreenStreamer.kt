package dev.pyrlyn.deskpair.agent.desktop

import dev.pyrlyn.deskpair.agent.EncodedFrame
import dev.pyrlyn.deskpair.protocol.StreamPause
import kotlin.concurrent.thread

private const val RETRY_MILLIS = 500L

/**
 * A still screen sends a full picture this often. The controller drops frames while the network is
 * slow, and on a still screen nothing else would ever replace what it dropped.
 */
private const val STILL_REFRESH_NANOS = 2_000_000_000L

/** Reads one display on its own thread and hands out H.264 until [stop]. */
internal class ScreenStreamer(
    private val open: () -> ScreenSource,
    private val onFrame: (EncodedFrame) -> Unit,
    private val onStatus: (StreamPause?) -> Unit,
) {
    @Volatile
    private var running = true

    @Volatile
    private var keyframeWanted = true
    private val started = System.nanoTime()
    private val worker = thread(name = "deskpair-capture", isDaemon = true) { run() }

    fun requestKeyframe() {
        keyframeWanted = true
    }

    /** Returns at once; the thread closes the capture itself, because closing may take a while. */
    fun stop() {
        running = false
        worker.interrupt()
    }

    private fun run() {
        var reported: StreamPause? = null
        while (running) {
            val stopped = try {
                open().use { stream(it) { if (reported != null) { reported = null; report(null) } } }
                return
            } catch (_: DisplayChanged) {
                keyframeWanted = true
                continue
            } catch (_: InterruptedException) {
                return
            } catch (e: CaptureStopped) {
                e
            } catch (e: Exception) {
                CaptureStopped(StreamPause.INTERRUPTED, retry = true, e.toString())
            } catch (e: LinkageError) {
                // A missing system library will still be missing on the next try, and the loader's message
                // names the library that needed it, not the missing one.
                CaptureStopped(StreamPause.INTERRUPTED, retry = false, "$e; a system library from the README may be missing")
            }
            if (!running) return
            if (reported != stopped.pause) {
                System.err.println("DeskPair: screen capture stopped: ${stopped.message}")
                reported = stopped.pause
                report(stopped.pause)
            }
            if (!stopped.retry) return
            keyframeWanted = true
            try { Thread.sleep(RETRY_MILLIS) } catch (_: InterruptedException) { return }
        }
    }

    private fun report(pause: StreamPause?) {
        if (running) onStatus(pause)
    }

    private fun stream(source: ScreenSource, onLive: () -> Unit) {
        var encoder: H264Encoder? = null
        var sentAt = 0L
        try {
            while (running) {
                val picture = source.next()
                val now = System.nanoTime()
                val refresh = keyframeWanted || now - sentAt > STILL_REFRESH_NANOS
                if (picture == null && !(encoder != null && refresh)) continue
                val micros = (now - started) / 1000
                // Cleared before encoding, so a request that arrives meanwhile is not lost.
                val keyframe = keyframeWanted || picture == null
                keyframeWanted = false
                val frame = if (picture == null) {
                    encoder!!.encodeAgain(keyframe, micros)
                } else {
                    if (encoder?.sourceWidth != picture.width || encoder.sourceHeight != picture.height) {
                        encoder?.close()
                        encoder = null
                        encoder = H264Encoder(picture.width, picture.height)
                    }
                    encoder.encode(picture, keyframe, micros)
                }
                if (frame == null) {
                    keyframeWanted = keyframeWanted || keyframe
                    continue
                }
                onLive()
                sentAt = now
                if (running) onFrame(frame)
            }
        } finally {
            encoder?.close()
        }
    }
}
