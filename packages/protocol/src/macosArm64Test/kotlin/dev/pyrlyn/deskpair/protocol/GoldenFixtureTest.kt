package dev.pyrlyn.deskpair.protocol

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.addressOf
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite
import platform.posix.getenv
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.fail

/**
 * Golden fixtures pin the wire format: a changed encoding fails here and needs a version
 * decision. Set DESKPAIR_RECORD_FIXTURES=1 to rewrite them after an intended change.
 */
@OptIn(ExperimentalForeignApi::class)
class GoldenFixtureTest {
    private val dir = assertNotNull(getenv("DESKPAIR_PROTOCOL_FIXTURES")?.toKString(), "fixture dir not set")
    private val record = getenv("DESKPAIR_RECORD_FIXTURES")?.toKString() == "1"

    @Test
    fun encodingMatchesFixtures() {
        SAMPLES.forEach { (name, message) ->
            val path = "$dir/$name.json"
            val encoded = Wire.encodeJson(message) + "\n"
            if (record) write(path, encoded)
            assertEquals(read(path), encoded, name)
            assertEquals(message, Wire.decodeJson(encoded.trim()), name)
        }
    }

    private fun read(path: String): String {
        val f = fopen(path, "rb") ?: fail("missing fixture $path")
        try {
            val chunks = mutableListOf<ByteArray>()
            while (true) {
                val buf = ByteArray(4096)
                val n = buf.usePinned { fread(it.addressOf(0), 1u, buf.size.toULong(), f) }.toInt()
                if (n <= 0) break
                chunks += buf.copyOf(n)
            }
            return chunks.fold(ByteArray(0), ByteArray::plus).decodeToString()
        } finally {
            fclose(f)
        }
    }

    private fun write(path: String, text: String) {
        val f = fopen(path, "wb") ?: fail("cannot write $path")
        try {
            val bytes = text.encodeToByteArray()
            bytes.usePinned { fwrite(it.addressOf(0), 1u, bytes.size.toULong(), f) }
        } finally {
            fclose(f)
        }
    }
}
