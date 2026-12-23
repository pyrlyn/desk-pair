@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.files

import dev.pyrlyn.deskpair.protocol.Bounds
import dev.pyrlyn.deskpair.protocol.FileOutcome
import kotlinx.cinterop.toKString
import platform.posix.getpid
import platform.posix.getenv
import platform.posix.system
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PosixFilesTest {
    private val dir = "${getenv("TMPDIR")?.toKString()?.trimEnd('/') ?: "/tmp"}/deskpair-files-test-${getpid()}"

    @AfterTest
    fun cleanUp() {
        system("rm -rf '$dir'")
    }

    @Test
    fun unicodeFileIsPublishedOnlyWhenFinishedAndHashMatchesShasum() {
        val folder = DirectoryReceiveFolder(dir)
        val name = "Отчёт 📄.txt"
        val file = folder.create(name)!!
        assertTrue(file.write("hello ".encodeToByteArray()))
        assertFalse(folder.exists(name))
        assertTrue(file.write("world".encodeToByteArray()))
        assertEquals(FileOutcome.COMPLETED, file.publish())
        assertTrue(folder.exists(name))
        val source = PosixFileSource.open("$dir/$name")!!
        assertEquals(11L, source.size)
        assertContentEquals("hello world".encodeToByteArray(), source.read(100))
        assertContentEquals(ByteArray(0), source.read(100))
        source.close()
        val h = CommonCryptoHasher()
        h.update("hello world".encodeToByteArray())
        assertEquals("b94d27b9934d3e08a52e52d7da7dabfac484efe37a5380ee9088f7ace2efcde9", h.hex())
    }

    @Test
    fun publishNeverOverwrites() {
        val folder = DirectoryReceiveFolder(dir)
        val first = folder.create("a.txt")!!
        val second = folder.create("b.txt")!!
        first.write(byteArrayOf(1))
        assertEquals(FileOutcome.COMPLETED, first.publish())
        second.write(byteArrayOf(2))
        system("cp '$dir/a.txt' '$dir/b.txt'")
        assertEquals(FileOutcome.NAME_CONFLICT, second.publish())
        assertContentEquals(byteArrayOf(1), PosixFileSource.open("$dir/b.txt")!!.read(10))
    }

    @Test
    fun discardLeavesNoPartFile() {
        val folder = DirectoryReceiveFolder(dir)
        val f = folder.create("c.txt")!!
        f.write(byteArrayOf(1, 2, 3))
        f.discard()
        assertEquals(0, system("test -z \"$(ls -A '$dir')\""))
    }

    @Test
    fun partLeftByACrashedReceiverDoesNotBlockTheName() {
        DirectoryReceiveFolder(dir)
        // A receiver killed mid-transfer leaves its part behind: the old fixed name and a dead pid.
        system("printf x > '$dir/.d.txt.deskpair-part'")
        system("printf x > '$dir/.e.txt.$DEAD_PID.deskpair-part'")
        val live = ".f.txt.${getpid()}.deskpair-part"
        system("printf x > '$dir/$live'")
        val folder = DirectoryReceiveFolder(dir)
        assertEquals(0, system("test ! -e '$dir/.d.txt.deskpair-part' && test ! -e '$dir/.e.txt.$DEAD_PID.deskpair-part'"))
        assertEquals(0, system("test -e '$dir/$live'"), "a running receiver's part is kept")
        val file = folder.create("e.txt")!!
        file.write(byteArrayOf(7))
        assertEquals(FileOutcome.COMPLETED, file.publish())
    }

    @Test
    fun directoriesAreNotSources() {
        DirectoryReceiveFolder(dir)
        assertEquals(null, PosixFileSource.open(dir))
    }

    private companion object {
        // macOS pids stay below PID_MAX (99999), so no process can hold this one.
        const val DEAD_PID = 999_999
    }

    @Test
    fun maxLengthFileNameCanBeReceivedAndPublished() {
        val folder = DirectoryReceiveFolder(dir)
        val name = "a".repeat(Bounds.MAX_FILE_NAME_UTF8_BYTES - 4) + ".txt"
        assertTrue(Bounds.isSafeFileName(name))
        val file = folder.create(name)
        assertTrue(file != null, "valid 255-byte file name must be accepted by DirectoryReceiveFolder")
        assertTrue(file.write("ok".encodeToByteArray()))
        assertEquals(FileOutcome.COMPLETED, file.publish())
        assertTrue(folder.exists(name))
    }

    @Test
    fun nonPositivePartPidIsSwept() {
        DirectoryReceiveFolder(dir)
        system("printf x > '$dir/.g.txt.0.deskpair-part'")
        system("printf x > '$dir/.h.txt.-1.deskpair-part'")
        DirectoryReceiveFolder(dir)
        assertEquals(0, system("test ! -e '$dir/.g.txt.0.deskpair-part' && test ! -e '$dir/.h.txt.-1.deskpair-part'"))
    }
}
