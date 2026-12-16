package dev.pyrlyn.deskpair.transport

/** Length-prefixed AES-GCM ciphertext (nonce || ciphertext includes tag on the wire). */
public interface FrameCipher {
    public fun seal(plaintext: ByteArray, nonceCounter: Long): ByteArray
    public fun open(ciphertext: ByteArray, nonceCounter: Long): ByteArray?
}

public class LengthPrefixedFraming(
    private val maxFrame: Int = MAX_TRANSPORT_FRAME_BYTES,
) {
    private var sendBuf = byteArrayOf()
    private var recvBuf = byteArrayOf()

    public fun pack(plaintext: ByteArray): ByteArray {
        require(plaintext.size <= maxFrame) { "frame too large" }
        val len = plaintext.size
        return byteArrayOf(
            (len shr 24).toByte(),
            (len shr 16).toByte(),
            (len shr 8).toByte(),
            len.toByte(),
        ) + plaintext
    }

    public fun feed(bytes: ByteArray): List<ByteArray> {
        if (bytes.isEmpty()) return emptyList()
        recvBuf = recvBuf + bytes
        val out = mutableListOf<ByteArray>()
        while (recvBuf.size >= 4) {
            val len = ((recvBuf[0].toInt() and 0xFF) shl 24) or
                ((recvBuf[1].toInt() and 0xFF) shl 16) or
                ((recvBuf[2].toInt() and 0xFF) shl 8) or
                (recvBuf[3].toInt() and 0xFF)
            if (len < 0 || len > maxFrame) throw TransportException("bad frame length")
            if (recvBuf.size < 4 + len) break
            out += recvBuf.copyOfRange(4, 4 + len)
            recvBuf = recvBuf.copyOfRange(4 + len, recvBuf.size)
        }
        return out
    }
}