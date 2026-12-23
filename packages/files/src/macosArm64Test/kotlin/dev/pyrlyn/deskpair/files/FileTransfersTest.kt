package dev.pyrlyn.deskpair.files

import dev.pyrlyn.deskpair.protocol.FileCancel
import dev.pyrlyn.deskpair.protocol.FileDecline
import dev.pyrlyn.deskpair.protocol.FileOffer
import dev.pyrlyn.deskpair.protocol.FileOutcome
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.FileResult
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Two [FileTransfers] wired back to back over an in-memory queue, with an in-memory folder. */
class FileTransfersTest {
    private class MemoryFolder(var free: Long = Long.MAX_VALUE / 2) : ReceiveFolder {
        val files = mutableMapOf<String, ByteArray>()
        val parts = mutableSetOf<String>()
        override fun freeBytes() = free
        override fun exists(name: String) = name in files
        override fun create(name: String): IncomingFile {
            parts += name
            var data = ByteArray(0)
            return object : IncomingFile {
                override fun write(bytes: ByteArray): Boolean { data += bytes; return true }
                override fun publish(): FileOutcome {
                    parts -= name
                    if (name in files) return FileOutcome.NAME_CONFLICT
                    files[name] = data
                    return FileOutcome.COMPLETED
                }
                override fun discard() { parts -= name }
            }
        }
    }

    private class MemorySource(override val name: String, private val data: ByteArray, var failAt: Int = -1) : FileSource {
        private var at = 0
        var closed = false
        override val size: Long = data.size.toLong()
        override fun read(max: Int): ByteArray? {
            if (failAt in 0..at) return null
            val n = minOf(max, data.size - at)
            return data.copyOfRange(at, at + n).also { at += n }
        }
        override fun close() { closed = true }
    }

    private val wire = ArrayDeque<Pair<Boolean, Pair<Message, ByteArray>>>()
    private val clientFolder = MemoryFolder()
    private val hostFolder = MemoryFolder()
    private val client = FileTransfers(true, { m, p -> wire.addLast(true to (m to p)) }, clientFolder, ::CommonCryptoHasher, chunkBytes = 1000)
    private val host = FileTransfers(false, { m, p -> wire.addLast(false to (m to p)) }, hostFolder, ::CommonCryptoHasher, chunkBytes = 1000)
    private val sent = mutableListOf<Message>()

    private fun flush() {
        while (true) {
            val (fromClient, mp) = wire.removeFirstOrNull() ?: run {
                if (!client.pump() && !host.pump()) return
                continue
            }
            sent += mp.first
            (if (fromClient) host else client).onMessage(mp.first, mp.second)
        }
    }

    /** Delivers what is already queued, without sending more chunks. */
    private fun deliver() {
        while (true) {
            val (fromClient, mp) = wire.removeFirstOrNull() ?: return
            sent += mp.first
            (if (fromClient) host else client).onMessage(mp.first, mp.second)
        }
    }

    private fun bytes(n: Int) = ByteArray(n) { (it * 31 + 7).toByte() }

    @Test
    fun largeUnicodeFileArrivesIntactAfterTheRecipientAccepts() {
        val data = bytes(1_000_003)
        val name = "Отчёт 📄 – résumé.bin"
        val id = client.offer(MemorySource(name, data))!!
        flush()
        assertEquals(Stage.WAITING_FOR_YOU, host.transfers.value.single().stage)
        assertTrue(hostFolder.files.isEmpty())
        host.accept(id)
        flush()
        assertContentEquals(data, hostFolder.files[name])
        assertEquals(Stage.DONE, client.transfers.value.single().stage)
        assertEquals(Stage.DONE, host.transfers.value.single().stage)
    }

    @Test
    fun hostToClientWorksToo() {
        val id = host.offer(MemorySource("a.txt", bytes(10)))!!
        assertEquals(0L, id % 2)
        flush()
        client.accept(id)
        flush()
        assertContentEquals(bytes(10), clientFolder.files["a.txt"])
    }

    @Test
    fun nameConflictIsDeclinedWithAClearOutcome() {
        hostFolder.files["a.txt"] = byteArrayOf(1)
        client.offer(MemorySource("a.txt", bytes(10)))
        flush()
        assertEquals(FileOutcome.NAME_CONFLICT, client.transfers.value.single().outcome)
        assertContentEquals(byteArrayOf(1), hostFolder.files["a.txt"])
    }

    @Test
    fun lowSpaceIsDeclined() {
        hostFolder.free = 1000
        client.offer(MemorySource("big.bin", bytes(10)))
        flush()
        assertEquals(FileOutcome.INSUFFICIENT_SPACE, client.transfers.value.single().outcome)
    }

    @Test
    fun declineLeavesNothingBehind() {
        val id = client.offer(MemorySource("a.txt", bytes(10)))!!
        flush()
        host.decline(id)
        flush()
        assertEquals(FileOutcome.DECLINED, client.transfers.value.single().outcome)
        assertTrue(sent.any { it is FileDecline })
    }

    @Test
    fun cancelMidwayRemovesThePartialFile() {
        val src = MemorySource("a.bin", bytes(5000))
        val id = client.offer(src)!!
        flush()
        host.accept(id)
        deliver()
        client.pump()
        client.pump()
        deliver()
        client.cancel(id)
        flush()
        assertTrue(src.closed)
        assertTrue(hostFolder.parts.isEmpty())
        assertTrue(hostFolder.files.isEmpty())
        assertEquals(FileOutcome.CANCELLED, host.transfers.value.single().outcome)
        assertTrue(sent.any { it is FileCancel })
    }

    @Test
    fun brokenLinkFailsEverythingAndKeepsNoPartialFile() {
        val id = client.offer(MemorySource("a.bin", bytes(5000)))!!
        flush()
        host.accept(id)
        deliver()
        client.pump()
        deliver()
        client.connectionLost()
        host.connectionLost()
        assertTrue(hostFolder.parts.isEmpty())
        assertTrue(hostFolder.files.isEmpty())
        assertEquals(Stage.FAILED, client.transfers.value.single().stage)
        assertEquals(Stage.FAILED, host.transfers.value.single().stage)
    }

    @Test
    fun unreadableSourceCancels() {
        val id = client.offer(MemorySource("a.bin", bytes(5000), failAt = 0))!!
        flush()
        host.accept(id)
        flush()
        assertEquals(FileOutcome.FAILED, client.transfers.value.single().outcome)
        assertEquals(FileOutcome.CANCELLED, host.transfers.value.single().outcome)
        assertTrue(hostFolder.parts.isEmpty())
    }

    @Test
    fun offersWithTheWrongParityAreIgnored() {
        client.onMessage(FileOffer(1, "a.txt", 1), ByteArray(0))
        assertTrue(client.transfers.value.isEmpty())
    }

    @Test
    fun unsafeNamesAreNeverOffered() {
        assertEquals(null, client.offer(MemorySource("../x", bytes(1))))
        assertEquals(null, client.offer(MemorySource(".hidden", bytes(1))))
    }

    @Test
    fun prematureCompletedResultIsIgnoredAndDoesNotLeakSource() {
        val src = MemorySource("a.bin", bytes(5000))
        val id = client.offer(src)!!
        flush()

        // Receiver sends FileResult(COMPLETED) before accepting or receiving chunks.
        client.onMessage(FileResult(id, FileOutcome.COMPLETED), ByteArray(0))
        assertEquals(Stage.WAITING_FOR_PEER, client.transfers.value.single().stage)
        assertFalse(src.closed)

        host.accept(id)
        deliver()
        client.pump()
        deliver()

        // Premature FileResult(COMPLETED) mid-transfer must also be ignored.
        client.onMessage(FileResult(id, FileOutcome.COMPLETED), ByteArray(0))
        assertEquals(Stage.MOVING, client.transfers.value.single().stage)
        assertFalse(src.closed)

        // Finishing normally still works and closes the source.
        flush()
        assertTrue(src.closed)
        assertEquals(Stage.DONE, client.transfers.value.single().stage)
    }
}
