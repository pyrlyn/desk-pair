package dev.pyrlyn.deskpair.files

import dev.pyrlyn.deskpair.protocol.FileOutcome
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.inputStream
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

private val WINDOWS = System.getProperty("os.name").startsWith("Windows")
private const val PART_SUFFIX = ".deskpair-part"

/** SHA-256 from the JDK. */
public class JdkHasher : Hasher {
    private val digest = MessageDigest.getInstance("SHA-256")
    private var result: String? = null

    override fun update(bytes: ByteArray) {
        check(result == null) { "hash already finished" }
        digest.update(bytes)
    }

    override fun hex(): String = result ?: digest.digest().joinToString("") { "%02x".format(it) }.also { result = it }
}

/** Reads a local file in chunks. */
public class PathFileSource private constructor(
    override val name: String,
    override val size: Long,
    private val input: InputStream,
) : FileSource {
    override fun read(max: Int): ByteArray? = try { input.readNBytes(max) } catch (_: IOException) { null }

    override fun close(): Unit = input.close()

    public companion object {
        /** Null when the path is not a readable regular file. */
        public fun open(path: Path): PathFileSource? = try {
            if (path.isRegularFile()) PathFileSource(path.name, path.fileSize(), path.inputStream()) else null
        } catch (_: IOException) {
            null
        }
    }
}

/**
 * Receives into [directory] with the guards of the macOS folder: bytes go to a part file first, and
 * publishing fails rather than replace a file that appeared under the same name meanwhile.
 */
public class PathReceiveFolder(
    private val directory: Path,
    private val windows: Boolean = WINDOWS,
) : ReceiveFolder {
    init {
        Files.createDirectories(directory)
        sweepDeadParts()
    }

    /** Parts carry their receiver's pid; only those whose process is gone are removed. */
    private fun sweepDeadParts() {
        for (part in directory.listDirectoryEntries(".*$PART_SUFFIX")) {
            val owner = part.name.removeSuffix(PART_SUFFIX).substringAfterLast('.').toLongOrNull()
            val alive = owner != null && owner > 0 && ProcessHandle.of(owner).isPresent
            if (!alive) deleteQuietly(part)
        }
    }

    override fun freeBytes(): Long = try { Files.getFileStore(directory).usableSpace } catch (_: IOException) { 0 }

    override fun accepts(name: String): Boolean = !windows || isWindowsFileName(name)

    override fun exists(name: String): Boolean = directory.resolve(name).exists(LinkOption.NOFOLLOW_LINKS)

    override fun create(name: String): IncomingFile? {
        if (!accepts(name)) return null
        val target = directory.resolve(name)
        // Whatever the name rules miss, a received file never leaves this folder.
        if (target.parent != directory || target.name != name) return null
        // The part has its own short name: the real one may already be as long as the disk allows.
        val part = directory.resolve(".${nextPart.getAndIncrement()}.${ProcessHandle.current().pid()}$PART_SUFFIX")
        val output = try {
            Files.newOutputStream(part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        } catch (_: IOException) {
            return null
        }
        return PartFile(output, part, target)
    }

    private class PartFile(private var output: OutputStream?, private val part: Path, private val target: Path) : IncomingFile {
        override fun write(bytes: ByteArray): Boolean = try {
            output?.write(bytes) != null
        } catch (_: IOException) {
            false
        }

        override fun publish(): FileOutcome {
            val open = output ?: return FileOutcome.FAILED
            output = null
            return try {
                open.close()
                // On Windows a move without REPLACE_EXISTING is atomic and works on any volume. On Linux
                // it checks and then renames, which could overwrite; a hard link cannot.
                if (WINDOWS) Files.move(part, target) else Files.createLink(target, part)
                FileOutcome.COMPLETED
            } catch (_: FileAlreadyExistsException) {
                FileOutcome.NAME_CONFLICT
            } catch (_: IOException) {
                FileOutcome.FAILED
            } finally {
                deleteQuietly(part)
            }
        }

        override fun discard() {
            try { output?.close() } catch (_: IOException) { }
            output = null
            deleteQuietly(part)
        }
    }

    private companion object {
        val nextPart = AtomicLong()
    }
}

/**
 * Windows treats a backslash as a separator, drops trailing dots and spaces, and opens a device for
 * names such as `NUL.txt`; a name from the peer must not reach any of that.
 */
internal fun isWindowsFileName(name: String): Boolean =
    name.none { it in "\\/:*?\"<>|" || it < ' ' } &&
        !name.endsWith('.') && !name.endsWith(' ') &&
        name.substringBefore('.').trimEnd().uppercase() !in WINDOWS_DEVICES

private val WINDOWS_DEVICES: Set<String> =
    setOf("CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$") +
        (listOf("COM", "LPT").flatMap { port -> "0123456789¹²³".map { "$port$it" } })

private fun deleteQuietly(path: Path) {
    try { Files.deleteIfExists(path) } catch (_: IOException) { }
}
