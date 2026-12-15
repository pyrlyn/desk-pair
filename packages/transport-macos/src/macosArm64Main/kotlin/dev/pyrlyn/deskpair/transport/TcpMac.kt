@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.transport

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.cValuesOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.posix.AF_INET
import platform.posix.INADDR_ANY
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_REUSEADDR
import platform.posix.accept
import platform.posix.bind
import platform.posix.connect
import platform.posix.listen
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.socket
import platform.posix.sockaddr_in

internal class TcpServer(private val fd: Int, val port: Int) {
    suspend fun accept(): TcpSocket = withContext(Dispatchers.Default) {
        val clientFd = accept(fd, null, null)
        if (clientFd < 0) throw TransportException("accept failed")
        TcpSocket(clientFd)
    }

    fun close() {
        platform.posix.close(fd)
    }
}

internal class TcpSocket(private val fd: Int) {
    suspend fun read(max: Int = 64 * 1024): ByteArray? = withContext(Dispatchers.Default) {
        memScoped {
            val buf = allocArray<ByteVar>(max)
            val n = recv(fd, buf, max.convert(), 0)
            when {
                n < 0 -> throw TransportException("recv failed")
                n == 0L -> null
                else -> ByteArray(n.toInt()) { i -> buf[i] }
            }
        }
    }

    suspend fun write(bytes: ByteArray): Boolean = withContext(Dispatchers.Default) {
        val sent = bytes.usePinned { pin ->
            send(fd, pin.addressOf(0).reinterpret<ByteVar>(), bytes.size.convert(), 0)
        }
        sent.toInt() == bytes.size
    }

    fun close() {
        platform.posix.close(fd)
    }
}

internal object TcpListen {
    fun start(port: Int = DEFAULT_LISTEN_PORT): TcpServer = memScoped {
        val fd = socket(AF_INET, SOCK_STREAM, 0)
        if (fd < 0) throw TransportException("socket failed")
        val reuse = cValuesOf(1)
        setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, reuse.ptr, sizeOf<IntVar>().convert())
        val addr = alloc<sockaddr_in>()
        addr.sin_family = AF_INET.convert()
        addr.sin_addr.s_addr = INADDR_ANY
        addr.sin_port = htons(port).convert()
        if (bind(fd, addr.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) < 0) {
            platform.posix.close(fd)
            throw TransportException("bind failed on port $port")
        }
        if (listen(fd, 4) < 0) {
            platform.posix.close(fd)
            throw TransportException("listen failed")
        }
        TcpServer(fd, port)
    }

    suspend fun connect(host: String, port: Int): TcpSocket = withContext(Dispatchers.Default) {
        memScoped {
            val fd = socket(AF_INET, SOCK_STREAM, 0)
            if (fd < 0) throw TransportException("socket failed")
            val addr = alloc<sockaddr_in>()
            addr.sin_family = AF_INET.convert()
            addr.sin_port = htons(port).convert()
            val dotted = if (host == "localhost") "127.0.0.1" else host.trimEnd('.')
            addr.sin_addr.s_addr = inetAddr(dotted)
            if (connect(fd, addr.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) < 0) {
                platform.posix.close(fd)
                throw TransportException("connect to $host:$port failed")
            }
            TcpSocket(fd)
        }
    }
}

private fun htons(port: Int): UShort {
    val p = port and 0xFFFF
    return (((p and 0xFF) shl 8) or ((p shr 8) and 0xFF)).toUShort()
}

private fun ntohs(value: UShort): Int {
    val p = value.toInt() and 0xFFFF
    return ((p and 0xFF) shl 8) or ((p shr 8) and 0xFF)
}

private fun inetAddr(dotted: String): UInt {
    val parts = dotted.split('.')
    require(parts.size == 4) { "invalid IPv4" }
    var addr = 0u
    for (part in parts) {
        val octet = part.toUInt()
        require(octet <= 255u)
        addr = (addr shl 8) or octet
    }
    return htonl(addr)
}

private fun htonl(hostOrder: UInt): UInt {
    val value = hostOrder and 0xFFFF_FFFFu
    return ((value and 0xFFu) shl 24) or
        ((value shr 8) and 0xFFu shl 16) or
        ((value shr 16) and 0xFFu shl 8) or
        (value shr 24)
}