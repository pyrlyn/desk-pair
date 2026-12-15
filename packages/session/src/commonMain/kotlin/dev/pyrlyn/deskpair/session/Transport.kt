package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.PeerId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException

/**
 * An authenticated, encrypted byte stream to one peer. The real implementation lives in
 * `packages/transport-macos`; [FakeTransport] stands in for tests and for app work before it exists.
 */
public interface Connection {
    /** The key the transport authenticated during its handshake. */
    public val peer: PeerId

    /** Returns false when the connection is already closed. */
    public suspend fun send(bytes: ByteArray): Boolean

    /** The next chunk of bytes, or null once the connection is closed. */
    public suspend fun receive(): ByteArray?

    public fun close()
}

/** In-memory connections for deterministic tests; no network, no permissions. */
public class FakeTransport {
    /** A connected pair: the first end is the client's, the second the host's. */
    public fun connect(clientId: PeerId, hostId: PeerId): Pair<FakeConnection, FakeConnection> {
        val toHost = Channel<ByteArray>(Channel.UNLIMITED)
        val toClient = Channel<ByteArray>(Channel.UNLIMITED)
        val client = FakeConnection(peer = hostId, outgoing = toHost, incoming = toClient)
        val host = FakeConnection(peer = clientId, outgoing = toClient, incoming = toHost)
        return client to host
    }
}

public class FakeConnection internal constructor(
    override val peer: PeerId,
    private val outgoing: Channel<ByteArray>,
    private val incoming: Channel<ByteArray>,
) : Connection {
    override suspend fun send(bytes: ByteArray): Boolean = try {
        outgoing.send(bytes)
        true
    } catch (e: ClosedSendChannelException) {
        false
    }

    override suspend fun receive(): ByteArray? = incoming.receiveCatching().getOrNull()

    /** The next pending chunk without waiting, so tests can step both sides deterministically. */
    public fun poll(): ByteArray? = incoming.tryReceive().getOrNull()

    /** Closes both directions, like a dropped link. */
    override fun close() {
        outgoing.close()
        incoming.close()
    }
}
