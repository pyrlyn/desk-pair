package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.ClientHello
import dev.pyrlyn.deskpair.protocol.ErrorCode
import dev.pyrlyn.deskpair.protocol.HostHello
import dev.pyrlyn.deskpair.protocol.ProtocolVersion
import dev.pyrlyn.deskpair.protocol.SessionEnd
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ProtocolViolationTest {
    private val clock = Clock()

    @Test
    fun clientEndsOnBrokenFraming() {
        val client = ClientMachine(CLIENT, InMemoryTrustStore(), clock::now)
        client.connect(TARGET)
        client.onConnected(HOST.id)
        client.onMessage(HostHello(ProtocolVersion.CURRENT, HOST.id, HOST.name))
        assertEquals(listOf(SessionEnd(ErrorCode.PROTOCOL_ERROR)), sent(client.onProtocolViolation("bad frame length")))
        assertIs<EndReason.ProtocolError>((client.state as ClientState.Ended).reason)
    }

    @Test
    fun hostReleasesInputOnBrokenFraming() {
        val host = HostMachine(HOST, clock::now)
        host.enable()
        host.onConnected(CLIENT.id)
        host.onMessage(ClientHello(ProtocolVersion.CURRENT, CLIENT.id, CLIENT.name))
        host.approve()
        host.grant(Capability.CONTROL)
        assertEquals(Effect.ReleaseHeldInput, host.onProtocolViolation("unreadable message").first())
    }

    @Test
    fun hostKeepsAdvertisingWhenAStrayPeerSendsGarbage() {
        val host = HostMachine(HOST, clock::now)
        host.enable()
        host.onConnected(CLIENT.id)
        assertEquals(listOf<Effect>(Effect.Close), host.onProtocolViolation("bad frame length"))
        assertEquals(HostState.Advertising, host.state)
    }
}
