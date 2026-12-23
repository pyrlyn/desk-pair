package dev.pyrlyn.deskpair.protocol

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The JVM build must produce the exact bytes the macOS build is pinned to. */
class GoldenFixtureJvmTest {
    @Test
    fun encodingMatchesFixtures() {
        val dir = File(System.getenv("DESKPAIR_PROTOCOL_FIXTURES"))
        SAMPLES.forEach { (name, message) ->
            val golden = File(dir, "$name.json").readText()
            assertEquals(golden, Wire.encodeJson(message) + "\n", name)
            assertEquals(message, Wire.decodeJson(golden.trim()), name)
        }
    }
}
