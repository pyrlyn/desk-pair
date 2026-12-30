@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.transport

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.pointed
import kotlinx.cinterop.value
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
import platform.posix.SHUT_RDWR
import platform.posix.SO_NOSIGPIPE
import platform.posix.SO_REUSEADDR
import platform.posix.addrinfo
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.shutdown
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

    // shutdown wakes a thread blocked in accept; close alone does not on macOS.
    fun close() {
        shutdown(fd, SHUT_RDWR)
        platform.posix.close(fd)
    }
}

internal class TcpSocket(private val fd: Int) : ByteStream {
    override suspend fun read(max: Int): ByteArray? = withContext(Dispatchers.Default) {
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

    init {
        // A write to a socket the peer closed must fail the call, not kill the app with SIGPIPE.
        memScoped { setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, cValuesOf(1).ptr, sizeOf<IntVar>().convert()) }
    }

    // send may take only part of a large frame; keep going until all of it is out.
    override suspend fun write(bytes: ByteArray): Boolean = withContext(Dispatchers.Default) {
        if (bytes.isEmpty()) return@withContext true
        bytes.usePinned { pin ->
            var at = 0
            while (at < bytes.size) {
                val n = send(fd, pin.addressOf(at).reinterpret<ByteVar>(), (bytes.size - at).convert(), 0)
                if (n <= 0) return@usePinned false
                at += n.toInt()
            }
            true
        }
    }

    override fun close() {
        shutdown(fd, SHUT_RDWR)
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
            // getaddrinfo resolves Bonjour names such as studio.local. as well as dotted addresses.
            val hints = alloc<addrinfo>()
            hints.ai_family = AF_INET
            hints.ai_socktype = SOCK_STREAM
            val result = allocPointerTo<addrinfo>()
            if (getaddrinfo(host, port.toString(), hints.ptr, result.ptr) != 0 || result.value == null) {
                throw TransportException("cannot resolve $host")
            }
            try {
                val info = result.value!!.pointed
                val fd = socket(info.ai_family, info.ai_socktype, info.ai_protocol)
                if (fd < 0) throw TransportException("socket failed")
                if (connect(fd, info.ai_addr, info.ai_addrlen) < 0) {
                    platform.posix.close(fd)
                    throw TransportException("connect to $host:$port failed")
                }
                TcpSocket(fd)
            } finally {
                freeaddrinfo(result.value)
            }
        }
    }
}

private fun htons(port: Int): UShort {
    val p = port and 0xFFFF
    return (((p and 0xFF) shl 8) or ((p shr 8) and 0xFF)).toUShort()
}



