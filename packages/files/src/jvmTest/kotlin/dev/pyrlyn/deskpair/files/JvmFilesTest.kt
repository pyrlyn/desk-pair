package dev.pyrlyn.deskpair.files

import dev.pyrlyn.deskpair.protocol.FileOffer
import dev.pyrlyn.deskpair.protocol.FileOutcome
import dev.pyrlyn.deskpair.protocol.Message
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmFilesTest {
    private val dir: Path = Files.createTempDirectory("deskpair-files-test")

    @OptIn(ExperimentalPathApi::class)
    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    @Test
    fun unicodeFileIsPublishedOnlyWhenFinished() {
        val folder = PathReceiveFolder(dir)
        val name = "Отчёт 📄.txt"
        val file = folder.create(name)!!
        assertTrue(file.write("hello ".encodeToByteArray()))
        assertFalse(folder.exists(name))
        assertTrue(file.write("world".encodeToByteArray()))
        assertEquals(FileOutcome.COMPLETED, file.publish())
        val source = PathFileSource.open(dir.resolve(name))!!
        assertEquals(11L, source.size)
        assertContentEquals("hello world".encodeToByteArray(), source.read(100))
        assertContentEquals(ByteArray(0), source.read(100))
        source.close()
        assertEquals(1, dir.listDirectoryEntries().size)
    }

    @Test
    fun hashIsLowercaseSha256() {
        val h = JdkHasher()
        h.update("hello world".encodeToByteArray())
        assertEquals("b94d27b9934d3e08a52e52d7da7dabfac484efe37a5380ee9088f7ace2efcde9", h.hex())
    }

    @Test
    fun publishNeverOverwrites() {
        val file = PathReceiveFolder(dir).create("a.txt")!!
        file.write(byteArrayOf(2))
        dir.resolve("a.txt").writeBytes(byteArrayOf(1))
        assertEquals(FileOutcome.NAME_CONFLICT, file.publish())
        assertContentEquals(byteArrayOf(1), dir.resolve("a.txt").readBytes())
        assertEquals(1, dir.listDirectoryEntries().size)
    }

    @Test
    fun discardLeavesNoPart() {
        val file = PathReceiveFolder(dir).create("c.txt")!!
        file.write(byteArrayOf(1))
        file.discard()
        assertFalse(file.write(byteArrayOf(2)))
        assertTrue(dir.listDirectoryEntries().isEmpty())
    }

    @Test
    fun onlyPartsOfDeadReceiversAreSwept() {
        // Linux and macOS pids stay far below this one.
        val dead = dir.resolve(".0.999999999.deskpair-part").apply { writeText("x") }
        val live = dir.resolve(".0.${ProcessHandle.current().pid()}.deskpair-part").apply { writeText("x") }
        PathReceiveFolder(dir)
        assertFalse(dead.exists())
        assertTrue(live.exists())
    }

    @Test
    fun directoriesAreNotSources() = assertNull(PathFileSource.open(dir))

    @Test
    fun windowsNamesThatMeanSomethingElseAreRefused() {
        for (bad in listOf("a\\..\\..\\x.txt", "\\\\host\\share", "NUL", "nul.txt", "com1.log", "LPT¹", "a.txt.", "a ", "a?b", "a<b", "x|y")) {
            assertFalse(isWindowsFileName(bad), bad)
        }
        for (good in listOf("Отчёт 📄.txt", "null.txt", "com10.log", "a b.c.d", "CONsole.txt")) {
            assertTrue(isWindowsFileName(good), good)
        }
        assertNull(PathReceiveFolder(dir, windows = true).create("a\\b"))
    }

    @Test
    fun offerWithANameThisDiskCannotHoldIsDeclined() {
        val sent = mutableListOf<Message>()
        val host = FileTransfers(false, { m, _ -> sent += m }, PathReceiveFolder(dir, windows = true), ::JdkHasher)
        host.onMessage(FileOffer(1, "a\\evil.exe", 1), ByteArray(0))
        assertEquals(FileOutcome.INVALID_NAME, host.transfers.value.single().outcome)
        assertEquals(1, sent.size)
    }
}
