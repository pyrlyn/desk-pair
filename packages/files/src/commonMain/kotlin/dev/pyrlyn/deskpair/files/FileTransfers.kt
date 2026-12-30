package dev.pyrlyn.deskpair.files

import dev.pyrlyn.deskpair.protocol.Bounds
import dev.pyrlyn.deskpair.protocol.FileAccept
import dev.pyrlyn.deskpair.protocol.FileCancel
import dev.pyrlyn.deskpair.protocol.FileChunk
import dev.pyrlyn.deskpair.protocol.FileDecline
import dev.pyrlyn.deskpair.protocol.FileEnd
import dev.pyrlyn.deskpair.protocol.FileOffer
import dev.pyrlyn.deskpair.protocol.FileOutcome
import dev.pyrlyn.deskpair.protocol.FileResult
import dev.pyrlyn.deskpair.protocol.Message
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

public enum class Direction { OUTGOING, INCOMING }

public enum class Stage {
    /** Outgoing: the other side has not answered the offer yet. */
    WAITING_FOR_PEER,

    /** Incoming: the local user has not accepted or declined yet. */
    WAITING_FOR_YOU,
    MOVING,
    DONE,
    FAILED,
}

public data class Transfer(
    val id: Long,
    val direction: Direction,
    val name: String,
    val size: Long,
    val moved: Long,
    val stage: Stage,
    val outcome: FileOutcome? = null,
) {
    val finished: Boolean get() = stage == Stage.DONE || stage == Stage.FAILED
}

/** A local file being sent. */
public interface FileSource {
    public val name: String
    public val size: Long

    /** Up to [max] bytes; empty at the end; null when the file cannot be read any more. */
    public fun read(max: Int): ByteArray?
    public fun close()
}

/** A received file under construction; nothing is visible under its real name before [publish]. */
public interface IncomingFile {
    public fun write(bytes: ByteArray): Boolean

    /** Moves the finished file into place without overwriting anything. */
    public fun publish(): FileOutcome
    public fun discard()
}

/** Where received files land. */
public interface ReceiveFolder {
    public fun freeBytes(): Long
    public fun exists(name: String): Boolean
    public fun create(name: String): IncomingFile?

    /** Whether this file system can hold [name] as is; the protocol only refuses what no system allows. */
    public fun accepts(name: String): Boolean = true
}

public interface Hasher {
    public fun update(bytes: ByteArray)

    /** Lowercase hex SHA-256 of everything passed to [update]. */
    public fun hex(): String
}

/**
 * Both directions of file transfer for one session. Ids are odd on the client and even on the
 * host, so an offer from each side can never share an id. Every outcome the receiver can hit
 * (name conflict, low space, bad hash, cancel, lost link) ends in a visible [Stage.FAILED] with
 * the reason, and a partial file is never published.
 */
public class FileTransfers(
    isClient: Boolean,
    private val send: (Message, ByteArray) -> Unit,
    private val folder: ReceiveFolder,
    private val newHasher: () -> Hasher,
    private val chunkBytes: Int = 256 * 1024,
) {
    private val ownParity = if (isClient) 1L else 0L
    private var nextId = if (isClient) 1L else 2L
    private val outgoing = mutableMapOf<Long, Pair<FileSource, Hasher>>()
    private val incoming = mutableMapOf<Long, Pair<IncomingFile, Hasher>>()
    private val _transfers = MutableStateFlow<List<Transfer>>(emptyList())
    public val transfers: StateFlow<List<Transfer>> = _transfers.asStateFlow()

    /** Offers one file; the peer's user decides. */
    public fun offer(source: FileSource): Long? {
        if (!Bounds.isSafeFileName(source.name) || source.size !in 0..Bounds.MAX_FILE_SIZE) {
            source.close()
            return null
        }
        val id = nextId
        nextId += 2
        outgoing[id] = source to newHasher()
        put(Transfer(id, Direction.OUTGOING, source.name, source.size, 0, Stage.WAITING_FOR_PEER))
        send(FileOffer(id, source.name, source.size), ByteArray(0))
        return id
    }

    public fun accept(id: Long) {
        val t = find(id)?.takeIf { it.direction == Direction.INCOMING && it.stage == Stage.WAITING_FOR_YOU } ?: return
        // The folder may have changed while the prompt was open.
        refusal(t.name, t.size)?.let { decline(id, it); return }
        val file = folder.create(t.name) ?: run { decline(id, FileOutcome.FAILED); return }
        incoming[id] = file to newHasher()
        put(t.copy(stage = Stage.MOVING))
        send(FileAccept(id), ByteArray(0))
    }

    public fun decline(id: Long, outcome: FileOutcome = FileOutcome.DECLINED) {
        val t = find(id)?.takeIf { it.direction == Direction.INCOMING && it.stage == Stage.WAITING_FOR_YOU } ?: return
        put(t.copy(stage = Stage.FAILED, outcome = outcome))
        send(FileDecline(id, outcome), ByteArray(0))
    }

    /** Either side may cancel a transfer that has not finished. */
    public fun cancel(id: Long) {
        val t = find(id)?.takeIf { !it.finished } ?: return
        send(FileCancel(id), ByteArray(0))
        fail(t.id, FileOutcome.CANCELLED)
    }

    /** Sends one chunk of some accepted outgoing file. Returns false when nothing is waiting. */
    public fun pump(): Boolean {
        // A sent file stays MOVING until the receiver's result, but its source is already closed.
        val t = _transfers.value.firstOrNull { it.stage == Stage.MOVING && it.id in outgoing } ?: return false
        val (source, hasher) = outgoing.getValue(t.id)
        val bytes = source.read(chunkBytes)
        when {
            bytes == null -> {
                send(FileCancel(t.id), ByteArray(0))
                fail(t.id, FileOutcome.FAILED)
            }
            bytes.isEmpty() || t.moved + bytes.size > t.size -> {
                // The file changed size while it was being sent; the receiver would reject it anyway.
                if (bytes.isNotEmpty() || t.moved != t.size) {
                    send(FileCancel(t.id), ByteArray(0))
                    fail(t.id, FileOutcome.FAILED)
                } else {
                    send(FileEnd(t.id, hasher.hex()), ByteArray(0))
                    source.close()
                    outgoing.remove(t.id)
                }
            }
            else -> {
                hasher.update(bytes)
                send(FileChunk(t.id, t.moved), bytes)
                put(t.copy(moved = t.moved + bytes.size))
            }
        }
        return true
    }

    /** Handles a file message from the peer. */
    public fun onMessage(message: Message, payload: ByteArray) {
        when (message) {
            is FileOffer -> onOffer(message)
            is FileAccept -> outgoingIn(message.transferId, Stage.WAITING_FOR_PEER)?.let { put(it.copy(stage = Stage.MOVING)) }
            is FileDecline -> outgoingIn(message.transferId, Stage.WAITING_FOR_PEER)?.let { fail(it.id, message.outcome) }
            is FileChunk -> onChunk(message, payload)
            is FileEnd -> onEnd(message)
            is FileCancel -> find(message.transferId)?.takeIf { !it.finished }?.let { fail(it.id, FileOutcome.CANCELLED) }
            is FileResult -> {
                val t = find(message.transferId)?.takeIf { it.direction == Direction.OUTGOING && !it.finished } ?: return
                if (message.outcome == FileOutcome.COMPLETED) {
                    // Only accept completion after all chunks and FileEnd have been sent (source closed).
                    if (t.stage == Stage.MOVING && t.id !in outgoing) {
                        put(t.copy(stage = Stage.DONE, outcome = FileOutcome.COMPLETED))
                    }
                } else {
                    fail(t.id, message.outcome)
                }
            }
            else -> Unit
        }
    }

    /** The session is gone: nothing unfinished can complete, and partial files are removed. */
    public fun connectionLost() {
        _transfers.value.filter { !it.finished }.forEach { fail(it.id, FileOutcome.FAILED) }
    }

    private fun onOffer(m: FileOffer) {
        if (m.transferId % 2 == ownParity || find(m.transferId) != null) return
        val refusal = refusal(m.name, m.size)
        put(Transfer(m.transferId, Direction.INCOMING, m.name, m.size, 0, if (refusal == null) Stage.WAITING_FOR_YOU else Stage.FAILED, refusal))
        if (refusal != null) send(FileDecline(m.transferId, refusal), ByteArray(0))
    }

    private fun refusal(name: String, size: Long): FileOutcome? = when {
        !Bounds.isSafeFileName(name) || !folder.accepts(name) -> FileOutcome.INVALID_NAME
        size > Bounds.MAX_FILE_SIZE -> FileOutcome.TOO_LARGE
        folder.exists(name) -> FileOutcome.NAME_CONFLICT
        folder.freeBytes() < size + SPACE_MARGIN -> FileOutcome.INSUFFICIENT_SPACE
        else -> null
    }

    private fun onChunk(m: FileChunk, payload: ByteArray) {
        val t = find(m.transferId)?.takeIf { it.direction == Direction.INCOMING && it.stage == Stage.MOVING } ?: return
        val (file, hasher) = incoming[t.id] ?: return
        if (m.offset != t.moved || t.moved + payload.size > t.size || !file.write(payload)) {
            send(FileCancel(t.id), ByteArray(0))
            fail(t.id, FileOutcome.FAILED)
            return
        }
        hasher.update(payload)
        put(t.copy(moved = t.moved + payload.size))
    }

    private fun onEnd(m: FileEnd) {
        val t = find(m.transferId)?.takeIf { it.direction == Direction.INCOMING && it.stage == Stage.MOVING } ?: return
        val (file, hasher) = incoming.remove(t.id) ?: return
        val outcome = when {
            t.moved != t.size -> FileOutcome.FAILED
            hasher.hex() != m.sha256.lowercase() -> FileOutcome.HASH_MISMATCH
            else -> file.publish()
        }
        if (outcome != FileOutcome.COMPLETED) file.discard()
        put(t.copy(stage = if (outcome == FileOutcome.COMPLETED) Stage.DONE else Stage.FAILED, outcome = outcome))
        send(FileResult(t.id, outcome), ByteArray(0))
    }

    private fun outgoingIn(id: Long, stage: Stage): Transfer? =
        find(id)?.takeIf { it.direction == Direction.OUTGOING && it.stage == stage }

    private fun fail(id: Long, outcome: FileOutcome) {
        outgoing.remove(id)?.first?.close()
        incoming.remove(id)?.first?.discard()
        find(id)?.let { put(it.copy(stage = Stage.FAILED, outcome = outcome)) }
    }

    private fun find(id: Long): Transfer? = _transfers.value.firstOrNull { it.id == id }

    private fun put(t: Transfer) {
        val list = _transfers.value
        _transfers.value = if (list.any { it.id == t.id }) list.map { if (it.id == t.id) t else it } else list + t
    }

    public companion object {
        /** Room left on the disk after a file, so a transfer cannot fill the volume. */
        public const val SPACE_MARGIN: Long = 64L * 1024 * 1024
    }
}
