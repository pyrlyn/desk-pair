@file:Suppress("FunctionName")

package dev.pyrlyn.deskpair.agent.desktop

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import dev.pyrlyn.deskpair.protocol.StreamPause
import org.bytedeco.javacpp.BytePointer

private const val STATE_NULL = 1
private const val STATE_PLAYING = 4
private const val WAIT_NANOS = 100_000_000L
private const val BYTES_PER_PIXEL = 4

/**
 * The few GStreamer calls this needs. The published Java binding (gst1-java-core) has had no
 * release since 2021, and FFmpeg cannot read PipeWire.
 */
internal interface GStreamer : Library {
    fun gst_init_check(argc: Pointer?, argv: Pointer?, error: PointerByReference?): Boolean
    fun gst_parse_launch(description: String, error: PointerByReference): Pointer?
    fun gst_bin_get_by_name(bin: Pointer, name: String): Pointer?
    fun gst_element_set_state(element: Pointer, state: Int): Int
    fun gst_object_unref(target: Pointer)
    fun gst_mini_object_unref(target: Pointer)
    fun gst_sample_get_buffer(sample: Pointer): Pointer?
    fun gst_sample_get_caps(sample: Pointer): Pointer?
    fun gst_caps_get_structure(caps: Pointer, index: Int): Pointer
    fun gst_structure_get_int(structure: Pointer, field: String, value: IntByReference): Boolean
    fun gst_buffer_extract(buffer: Pointer, offset: NativeLong, target: Pointer, size: NativeLong): NativeLong
}

internal interface GStreamerApp : Library {
    fun gst_app_sink_try_pull_sample(sink: Pointer, timeoutNanos: Long): Pointer?
    fun gst_app_sink_is_eos(sink: Pointer): Boolean
}

internal interface GLibError : Library {
    fun g_error_free(error: Pointer)
}

internal interface LibC : Library {
    fun close(descriptor: Int): Int
}

/** The picture a portal session shares, read from PipeWire. */
internal class PipeWireSource(private val session: PortalSession, private val onClose: () -> Unit) : ScreenSource {
    private val gst = Native.load("gstreamer-1.0", GStreamer::class.java)
    private val app = Native.load("gstapp-1.0", GStreamerApp::class.java)
    private val pipeline: Pointer
    private val sink: Pointer
    private var pixels: Memory? = null

    init {
        check(gst.gst_init_check(null, null, null)) { "GStreamer does not start" }
        val fd = session.openPipeWire()
        try {
            pipeline = launch(
                "pipewiresrc fd=$fd path=${session.node} do-timestamp=true ! videoconvert ! " +
                    "video/x-raw,format=BGRx ! appsink name=sink max-buffers=1 drop=true sync=false",
            )
            sink = gst.gst_bin_get_by_name(pipeline, "sink") ?: error("the GStreamer pipeline has no sink")
            gst.gst_element_set_state(pipeline, STATE_PLAYING)
        } finally {
            // pipewiresrc works on a duplicate, which it makes when it starts playing.
            Native.load("c", LibC::class.java).close(fd)
        }
    }

    private fun launch(description: String): Pointer {
        val error = PointerByReference()
        val made = gst.gst_parse_launch(description, error)
        // A pipeline with a missing element is returned together with an error; it would never play.
        error.value?.let { e ->
            // GError: a 32-bit domain and a 32-bit code, then the message.
            val message = e.getPointer(8).getString(0)
            Native.load("glib-2.0", GLibError::class.java).g_error_free(e)
            made?.let(gst::gst_object_unref)
            throw CaptureStopped(StreamPause.INTERRUPTED, retry = false, "GStreamer: $message (is its PipeWire plugin installed?)")
        }
        return made ?: error("GStreamer made no pipeline")
    }

    override fun next(): Picture? {
        if (session.closedBySystem) {
            throw CaptureStopped(StreamPause.PERMISSION_DENIED, retry = false, "sharing was stopped from the desktop")
        }
        val sample = app.gst_app_sink_try_pull_sample(sink, WAIT_NANOS)
        if (sample == null) {
            if (app.gst_app_sink_is_eos(sink)) throw CaptureStopped(StreamPause.INTERRUPTED, retry = false, "the PipeWire stream ended")
            return null
        }
        try {
            val buffer = gst.gst_sample_get_buffer(sample) ?: return null
            val structure = gst.gst_caps_get_structure(gst.gst_sample_get_caps(sample) ?: return null, 0)
            val width = field(structure, "width")
            val height = field(structure, "height")
            val stride = width * BYTES_PER_PIXEL
            val bytes = stride.toLong() * height
            val target = pixels?.takeIf { it.size() == bytes } ?: Memory(bytes).also { pixels = it }
            if (gst.gst_buffer_extract(buffer, NativeLong(0), target, NativeLong(bytes)).toLong() != bytes) return null
            return Picture(BytePointer(target.getByteBuffer(0, bytes)), stride, width, height)
        } finally {
            gst.gst_mini_object_unref(sample)
        }
    }

    private fun field(structure: Pointer, name: String): Int {
        val value = IntByReference()
        check(gst.gst_structure_get_int(structure, name, value)) { "the screen picture has no $name" }
        return value.value
    }

    override fun close() {
        gst.gst_element_set_state(pipeline, STATE_NULL)
        gst.gst_object_unref(sink)
        gst.gst_object_unref(pipeline)
        onClose()
    }
}
