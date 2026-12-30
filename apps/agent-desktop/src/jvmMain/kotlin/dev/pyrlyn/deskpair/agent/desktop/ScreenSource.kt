package dev.pyrlyn.deskpair.agent.desktop

import dev.pyrlyn.deskpair.protocol.StreamPause
import org.bytedeco.javacpp.BytePointer

/** One BGRx picture. [data] is only valid until the next call to [ScreenSource.next]. */
internal class Picture(val data: BytePointer, val stride: Int, val width: Int, val height: Int)

/** Pictures of one display, read from one thread. */
internal interface ScreenSource : AutoCloseable {
    /** Waits a moment for the next picture; null when the screen did not change. */
    fun next(): Picture?
}

/** Capture ended. With [retry] it is worth opening again, for example after a lock screen. */
internal class CaptureStopped(val pause: StreamPause, val retry: Boolean, message: String) : Exception(message)

/** The display changed its size or place; the source has to be opened again for the new area. */
internal class DisplayChanged : Exception()

/** A display's area on the desktop, in physical pixels. */
internal data class Monitor(
    val id: Long,
    val name: String,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)
