package dev.pyrlyn.deskpair.transport

/** CTR-like keystream using SHA-256(sessionKey || counter); see ADR for upgrade path to AES-GCM. */
internal class StreamCipher(private val sessionKey: ByteArray) : FrameCipher {
    override fun seal(plaintext: ByteArray, nonceCounter: Long): ByteArray =
        xorKeystream(plaintext, nonceCounter)

    override fun open(ciphertext: ByteArray, nonceCounter: Long): ByteArray? =
        xorKeystream(ciphertext, nonceCounter)

    private fun xorKeystream(data: ByteArray, counter: Long): ByteArray {
        val out = ByteArray(data.size)
        var offset = 0
        var block = 0L
        while (offset < data.size) {
            val stream = Sha256.digest(sessionKey + counter.toBigEndianBytes() + block.toBigEndianBytes())
            val take = minOf(stream.size, data.size - offset)
            for (i in 0 until take) {
                out[offset + i] = (data[offset + i].toInt() xor stream[i].toInt()).toByte()
            }
            offset += take
            block++
        }
        return out
    }

    private fun Long.toBigEndianBytes(): ByteArray = ByteArray(8) { i ->
        ((this ushr (56 - 8 * i)) and 0xFF).toByte()
    }
}