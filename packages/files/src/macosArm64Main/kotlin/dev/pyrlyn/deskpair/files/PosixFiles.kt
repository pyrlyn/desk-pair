@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.files

import dev.pyrlyn.deskpair.protocol.FileOutcome
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256_CTX
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.CC_SHA256_Final
import platform.CoreCrypto.CC_SHA256_Init
import platform.CoreCrypto.CC_SHA256_Update
import platform.posix.EEXIST
import platform.posix.ESRCH
import platform.posix.FILE
import platform.posix.F_OK
import platform.posix.access
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite
import platform.posix.getpid
import platform.posix.kill
import platform.posix.link
import platform.posix.mkdir
import platform.posix.opendir
import platform.posix.readdir
import platform.posix.stat
import platform.osx.statfs
import platform.posix.unlink

/** SHA-256 from CommonCrypto, which ships with macOS. */
public class CommonCryptoHasher : Hasher {
    // Store CC_SHA256_CTX in a GC-managed, 8-byte-aligned array so abandoned transfers never leak native memory.
    private val ctxWords = LongArray(((sizeOf<CC_SHA256_CTX>().toInt() + 7) / 8)).also { words ->
        words.usePinned { CC_SHA256_Init(it.addressOf(0).reinterpret()) }
    }
    private var result: String? = null

    override fun update(bytes: ByteArray) {
        check(result == null) { "hash already finished" }
        if (bytes.isEmpty()) return
        ctxWords.usePinned { ctx ->
            bytes.usePinned { CC_SHA256_Update(ctx.addressOf(0).reinterpret(), it.addressOf(0), bytes.size.convert()) }
        }
    }

    override fun hex(): String = result ?: memScoped {
        val digest = allocArray<UByteVar>(CC_SHA256_DIGEST_LENGTH)
        ctxWords.usePinned { ctx -> CC_SHA256_Final(digest, ctx.addressOf(0).reinterpret()) }
        (0 until CC_SHA256_DIGEST_LENGTH).joinToString("") { digest[it].toString(16).padStart(2, '0') }
    }.also { result = it }
}

/** Reads a local file in chunks. */
public class PosixFileSource private constructor(
    override val name: String,
    override val size: Long,
    private var file: CPointer<FILE>?,
) : FileSource {
    override fun read(max: Int): ByteArray? {
        val f = file ?: return null
        val buf = ByteArray(max)
        val n = buf.usePinned { fread(it.addressOf(0), 1u, max.convert(), f) }.toInt()
        if (n == 0 && platform.posix.ferror(f) != 0) return null
        return if (n == max) buf else buf.copyOf(n)
    }

    override fun close() {
        file?.let { fclose(it) }
        file = null
    }

    public companion object {
        /** Null when the path is not a readable regular file. */
        public fun open(path: String): PosixFileSource? {
            val size = memScoped {
                val st = alloc<stat>()
                if (stat(path, st.ptr) != 0 || (st.st_mode.toInt() and 0xF000) != 0x8000) return null
                st.st_size
            }
            val f = fopen(path, "rb") ?: return null
            return PosixFileSource(path.substringAfterLast('/'), size, f)
        }
    }
}

/**
 * Receives into [directory]. Bytes go to a hidden part file first; [IncomingFile.publish] uses
 * link(2), which fails rather than replace a file that appeared under the same name meanwhile.
 */
public class DirectoryReceiveFolder(private val directory: String) : ReceiveFolder {
    init {
        mkdir(directory, 0x1EDu)
        sweepDeadParts()
    }

    /**
     * A receiver that is killed cannot discard its part, and the exclusive create would then refuse
     * that name for good. Parts carry their receiver's pid, so only those whose process is gone are
     * removed; the Client and the Agent may share this folder on one Mac.
     */
    private fun sweepDeadParts() {
        val dir = opendir(directory) ?: return
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val name = entry.pointed.d_name.toKString()
                if (!name.startsWith(".") || !name.endsWith(PART_SUFFIX)) continue
                val owner = name.removeSuffix(PART_SUFFIX).substringAfterLast('.').toIntOrNull()
                // A part without a pid comes from a build before pids were added and has no owner left.
                if (owner == null || owner <= 0 || (kill(owner, 0) != 0 && errno == ESRCH)) unlink("$directory/$name")
            }
        } finally {
            closedir(dir)
        }
    }

    override fun freeBytes(): Long = memScoped {
        val fs = alloc<statfs>()
        if (statfs(directory, fs.ptr) != 0) 0L else fs.f_bavail.toLong() * fs.f_bsize.toLong()
    }

    override fun exists(name: String): Boolean = access("$directory/$name", F_OK) == 0

    override fun create(name: String): IncomingFile? {
        // Keep staging names short so valid 255-byte file names never hit NAME_MAX.
        val part = "$directory/.part-${nextPartId++}.${getpid()}$PART_SUFFIX"
        val f = fopen(part, "wxb") ?: return null
        return PartFile(f, part, "$directory/$name")
    }

    private class PartFile(private var file: CPointer<FILE>?, private val part: String, private val final: String) : IncomingFile {
        override fun write(bytes: ByteArray): Boolean {
            val f = file ?: return false
            if (bytes.isEmpty()) return true
            return bytes.usePinned { fwrite(it.addressOf(0), 1u, bytes.size.convert(), f) }.toInt() == bytes.size
        }

        override fun publish(): FileOutcome {
            val f = file ?: return FileOutcome.FAILED
            file = null
            if (fclose(f) != 0) return FileOutcome.FAILED
            if (link(part, final) != 0) {
                val outcome = if (errno == EEXIST) FileOutcome.NAME_CONFLICT else FileOutcome.FAILED
                unlink(part)
                return outcome
            }
            unlink(part)
            return FileOutcome.COMPLETED
        }

        override fun discard() {
            file?.let { fclose(it) }
            file = null
            unlink(part)
        }
    }
}

private const val PART_SUFFIX = ".deskpair-part"
private var nextPartId = 0L
