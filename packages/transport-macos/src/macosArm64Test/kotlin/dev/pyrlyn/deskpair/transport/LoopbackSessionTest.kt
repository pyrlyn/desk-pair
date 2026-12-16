package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.protocol.Decoded
import dev.pyrlyn.deskpair.protocol.FrameReader
import dev.pyrlyn.deskpair.protocol.Wire
import dev.pyrlyn.deskpair.session.ClientMachine
import dev.pyrlyn.deskpair.session.ClientState
import dev.pyrlyn.deskpair.session.Connection
import dev.pyrlyn.deskpair.session.Effect
import dev.pyrlyn.deskpair.session.EndReason
import dev.pyrlyn.deskpair.session.HostMachine
import dev.pyrlyn.deskpair.session.HostState
import dev.pyrlyn.deskpair.session.HostTarget
import dev.pyrlyn.deskpair.session.InMemoryTrustStore
import dev.pyrlyn.deskpair.session.TrustStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking

/**
 * Single-machine loopback on TCP :9847. The **Agent role** is played by [HostEndpoint] plus an
 * in-process [HostMachine] harness (no separate Agent app yet).
 */
class LoopbackSessionTest {
  private class TestClock(var now: Long = 1_000) {
    fun advance(ms: Long = 1) {
      now += ms
    }
  }

  private suspend fun deliver(effects: List<Effect>, connection: Connection) {
    for (effect in effects) {
      when (effect) {
        is Effect.Send -> if (!connection.send(Wire.encode(effect.message, effect.payload))) return
        Effect.Close -> connection.close()
        else -> Unit
      }
    }
  }

  private suspend fun settleHandshake(
    clientConn: Connection,
    hostConn: Connection,
    client: ClientMachine,
    host: HostMachine,
    clientFrames: FrameReader,
    hostFrames: FrameReader,
  ) {
    hostConn.receive()?.let { bytes ->
      for (decoded in hostFrames.feed(bytes)) {
        when (decoded) {
          is Decoded.Frame -> deliver(host.onMessage(decoded.message, decoded.payload), hostConn)
          is Decoded.Invalid -> deliver(host.onProtocolViolation(decoded.reason), hostConn)
        }
      }
    }
    clientConn.receive()?.let { bytes ->
      for (decoded in clientFrames.feed(bytes)) {
        when (decoded) {
          is Decoded.Frame -> deliver(client.onMessage(decoded.message, decoded.payload), clientConn)
          is Decoded.Invalid -> deliver(client.onProtocolViolation(decoded.reason), clientConn)
        }
      }
    }
  }

  private suspend fun settleClient(
    clientConn: Connection,
    client: ClientMachine,
    clientFrames: FrameReader,
  ) {
    clientConn.receive()?.let { bytes ->
      for (decoded in clientFrames.feed(bytes)) {
        when (decoded) {
          is Decoded.Frame -> deliver(client.onMessage(decoded.message, decoded.payload), clientConn)
          is Decoded.Invalid -> deliver(client.onProtocolViolation(decoded.reason), clientConn)
        }
      }
    }
  }

  private suspend fun runLoopback(
    hostIdentity: TransportIdentity,
    clientIdentity: TransportIdentity,
    trust: TrustStore,
    target: HostTarget,
    hostScript: (HostMachine) -> List<Effect>,
    assertClient: (ClientMachine) -> Unit,
  ) {
    val clock = TestClock()
    val client = ClientMachine(clientIdentity.peer, trust, clock::now)
    val host = HostMachine(hostIdentity.peer, clock::now)
    val endpoint = HostEndpoint(hostIdentity)
    endpoint.setAdvertising(true)
    try {
      val (clientLink, hostLink) = coroutineScope {
        val hostAccept = async { endpoint.acceptHandshake() }
        val link = ClientEndpoint(clientIdentity).connectManual(ManualTarget("127.0.0.1", DEFAULT_LISTEN_PORT))
        Pair(link, hostAccept.await())
      }
      val clientConn = clientLink.connection
      val hostConn = hostLink.connection
      val clientFrames = FrameReader()
      val hostFrames = FrameReader()

      deliver(host.enable(), hostConn)
      deliver(host.onConnected(hostConn.peer), hostConn)
      client.connect(target)
      deliver(client.onConnected(clientConn.peer), clientConn)
      settleHandshake(clientConn, hostConn, client, host, clientFrames, hostFrames)

      assertIs<ClientState.AwaitingApproval>(client.state)
      assertIs<HostState.AwaitingApproval>(host.state)

      deliver(hostScript(host), hostConn)
      settleClient(clientConn, client, clientFrames)

      assertClient(client)
    } finally {
      endpoint.close()
    }
  }

  @Test
  fun approvedPairingOverTcp9847() = runBlocking {
    val dir = "/tmp/deskpair-loopback-approve-${kotlin.random.Random.nextInt()}"
    val hostId = TransportIdentity.loadOrCreate("$dir/host", "Loopback Host")
    val clientId = TransportIdentity.loadOrCreate("$dir/client", "Loopback Client")
    val trust = InMemoryTrustStore()
    val target = loopbackManualTarget()
    runLoopback(hostId, clientId, trust, target, hostScript = { it.approve() }) { client ->
      assertIs<ClientState.Active>(client.state)
      assertEquals(hostId.peer.id, trust.pinned(target.key))
    }
  }

  @Test
  fun rejectionOverTcp9847() = runBlocking {
    val dir = "/tmp/deskpair-loopback-deny-${kotlin.random.Random.nextInt()}"
    val hostId = TransportIdentity.loadOrCreate("$dir/host", "Loopback Host")
    val clientId = TransportIdentity.loadOrCreate("$dir/client", "Loopback Client")
    val trust = InMemoryTrustStore()
    val target = loopbackManualTarget()
    runLoopback(hostId, clientId, trust, target, hostScript = { it.deny() }) { client ->
      assertEquals(EndReason.Denied, (client.state as ClientState.Ended).reason)
      assertNull(trust.pinned(target.key))
    }
  }

  @Test
  fun identityChangeRefusalOverTcp9847() = runBlocking {
    val dir = "/tmp/deskpair-loopback-identity-${kotlin.random.Random.nextInt()}"
    val hostA = TransportIdentity.loadOrCreate("$dir/host-a", "Host A")
    val hostB = TransportIdentity.loadOrCreate("$dir/host-b", "Host B")
    val clientId = TransportIdentity.loadOrCreate("$dir/client", "Loopback Client")
    val trust = InMemoryTrustStore()
    val target = loopbackManualTarget()
    trust.pin(target.key, hostA.peer.id)

    val clock = TestClock()
    val client = ClientMachine(clientId.peer, trust, clock::now)
    val endpoint = HostEndpoint(hostB)
    endpoint.setAdvertising(true)
    try {
      coroutineScope {
        val (clientLink, _) = coroutineScope {
          val hostAccept = async { endpoint.acceptHandshake() }
          val link = ClientEndpoint(clientId).connectManual(ManualTarget("127.0.0.1", DEFAULT_LISTEN_PORT))
          Pair(link, hostAccept.await())
        }
        client.connect(target)
        val effects = client.onConnected(clientLink.connection.peer)
        assertEquals(listOf<Effect>(Effect.Close), effects)
        assertEquals(
          EndReason.IdentityChanged(hostA.peer.id, hostB.peer.id),
          (client.state as ClientState.Ended).reason,
        )
        assertEquals(hostA.peer.id, trust.pinned(target.key))
      }
    } finally {
      endpoint.close()
    }
  }
}

private fun loopbackManualTarget(): HostTarget =
  HostTarget("${MANUAL_TARGET_PREFIX}127.0.0.1:$DEFAULT_LISTEN_PORT", "Loopback Host")