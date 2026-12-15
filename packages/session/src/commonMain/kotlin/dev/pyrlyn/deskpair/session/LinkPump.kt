package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.Decoded
import dev.pyrlyn.deskpair.protocol.FrameReader
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.Wire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Moves session frames over one [Connection]: a single writer keeps messages in order, and a
 * reader turns bytes back into frames. Both apps use it, so ordering, shutdown and back-pressure
 * behave the same on either side. Callbacks run in [scope], which should be single-threaded
 * because the session machines are not thread-safe.
 */
public class LinkPump(
    private val scope: CoroutineScope,
    private val connection: Connection,
    private val onFrame: (Message, ByteArray) -> Unit,
    private val onViolation: (String) -> Unit,
    private val onClosed: () -> Unit,
) {
    private val outbox = Channel<ByteArray>(Channel.UNLIMITED)
    private var jobs = emptyList<Job>()
    private var closing = false

    /** Bytes queued and not yet handed to the connection; senders of bulk data watch this. */
    public var queuedBytes: Long = 0
        private set

    public fun start() {
        val writer = scope.launch {
            for (bytes in outbox) {
                val ok = connection.send(bytes)
                queuedBytes -= bytes.size
                if (!ok) break
            }
            connection.close()
        }
        val reader = scope.launch {
            val frames = FrameReader()
            while (isActive) {
                val bytes = try {
                    connection.receive()
                } catch (e: Exception) {
                    null
                } ?: break
                for (d in frames.feed(bytes)) when (d) {
                    is Decoded.Frame -> onFrame(d.message, d.payload)
                    is Decoded.Invalid -> onViolation(d.reason)
                }
            }
            onClosed()
        }
        jobs = listOf(writer, reader)
    }

    /** Queues one frame. Returns false once the link is closing. */
    public fun send(message: Message, payload: ByteArray = ByteArray(0)): Boolean {
        val bytes = Wire.encode(message, payload)
        if (outbox.trySend(bytes).isFailure) return false
        queuedBytes += bytes.size
        return true
    }

    /** Suspends while more than [limit] bytes wait, so bulk senders cannot fill memory. */
    public suspend fun awaitRoom(limit: Long) {
        while (queuedBytes > limit && !closing) delay(5)
    }

    /** Sends what is already queued, then closes the connection. */
    public fun close() {
        closing = true
        outbox.close()
        jobs.lastOrNull()?.cancel()
    }
}
