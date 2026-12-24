package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.ClientHello
import dev.pyrlyn.deskpair.protocol.ErrorCode
import dev.pyrlyn.deskpair.protocol.FileDecline
import dev.pyrlyn.deskpair.protocol.FileOffer
import dev.pyrlyn.deskpair.protocol.FileOutcome
import dev.pyrlyn.deskpair.protocol.HostHello
import dev.pyrlyn.deskpair.protocol.KeyEvent
import dev.pyrlyn.deskpair.protocol.MouseButton
import dev.pyrlyn.deskpair.protocol.PointerButton
import dev.pyrlyn.deskpair.protocol.ProtocolVersion
import dev.pyrlyn.deskpair.protocol.ReleaseAllInput
import dev.pyrlyn.deskpair.protocol.SessionAccepted
import dev.pyrlyn.deskpair.protocol.SessionEnd
import dev.pyrlyn.deskpair.protocol.PeerId
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HostMachineTest {
    private val clock = Clock()
    private val host = HostMachine(HOST, clock::now)

    private fun waiting() {
        host.enable()
        host.onConnected(CLIENT.id)
        host.onMessage(ClientHello(ProtocolVersion.CURRENT, CLIENT.id, CLIENT.name))
    }

    private fun active(vararg caps: Capability): Long {
        waiting()
        val session = (sent(host.approve()).single() as SessionAccepted).session
        caps.forEach { host.grant(it) }
        return session
    }

    @Test
    fun offAcceptsNothing() {
        assertEquals(listOf(SessionEnd(ErrorCode.BUSY)), sent(host.onConnected(CLIENT.id)))
    }

    @Test
    fun helloIsAnsweredAndWaitsForTheLocalUser() {
        host.enable()
        host.onConnected(CLIENT.id)
        val out = sent(host.onMessage(ClientHello(ProtocolVersion.CURRENT, CLIENT.id, CLIENT.name)))
        assertEquals(listOf(HostHello(ProtocolVersion.CURRENT, HOST.id, HOST.name)), out)
        assertEquals(HostState.AwaitingApproval(CLIENT), host.state)
    }

    @Test
    fun forgedOrIncompatibleHelloKeepsAdvertising() {
        host.enable()
        host.onConnected(CLIENT.id)
        host.onMessage(ClientHello(ProtocolVersion.CURRENT, IMPOSTOR, "Operator Mac"))
        assertEquals(HostState.Advertising, host.state)
        host.onConnected(CLIENT.id)
        val out = sent(host.onMessage(ClientHello(ProtocolVersion(9, 0), CLIENT.id, CLIENT.name)))
        assertEquals(ErrorCode.INCOMPATIBLE_VERSION, (out.last() as SessionEnd).code)
        assertEquals(HostState.Advertising, host.state)
    }

    @Test
    fun secondClientIsRefusedWhileBusy() {
        waiting()
        assertTrue(!host.acceptsConnection())
        assertEquals(listOf(SessionEnd(ErrorCode.BUSY)), sent(host.refuseExtraConnection()))
    }

    @Test
    fun denyEndsTheRequest() {
        waiting()
        assertEquals(listOf(SessionEnd(ErrorCode.DENIED)), sent(host.deny()))
        assertEquals(EndReason.Denied, (host.state as HostState.Ended).reason)
    }

    @Test
    fun endingAWaitingRequestDeclinesIt() {
        waiting()
        assertEquals(listOf(SessionEnd(ErrorCode.DENIED)), sent(host.endSession()))
        assertEquals(EndReason.Denied, (host.state as HostState.Ended).reason)
    }

    @Test
    fun approvalExpires() {
        waiting()
        clock.advance(7_000)
        host.onMessage(dev.pyrlyn.deskpair.protocol.Ping(1))
        clock.advance(53_000)
        assertEquals(listOf(SessionEnd(ErrorCode.APPROVAL_EXPIRED)), sent(host.onTick()))
    }

    @Test
    fun inputNeedsControlAndTheCurrentSession() {
        val session = active(Capability.VIEW)
        assertTrue(host.onMessage(KeyEvent(session, 0, true)).isEmpty(), "view-only")
        host.grant(Capability.CONTROL)
        assertIs<Effect.InjectInput>(host.onMessage(KeyEvent(session, 0, true)).single())
        assertTrue(host.onMessage(KeyEvent(session + 1, 0, true)).isEmpty(), "other session")
        assertEquals(listOf<Effect>(Effect.ReleaseHeldInput), host.onMessage(ReleaseAllInput(session)))
    }

    @Test
    fun inputQueuedFromAnOldSessionIsIgnored() {
        val old = active(Capability.CONTROL)
        host.endSession()
        host.enable()
        host.onConnected(CLIENT.id)
        host.onMessage(ClientHello(ProtocolVersion.CURRENT, CLIENT.id, CLIENT.name))
        host.approve()
        host.grant(Capability.CONTROL)
        assertTrue(host.onMessage(PointerButton(old, 1, 0.0, 0.0, MouseButton.LEFT, true)).isEmpty())
    }

    @Test
    fun losingTheLinkMidDragReleasesInput() {
        val session = active(Capability.CONTROL)
        host.onMessage(PointerButton(session, 1, 0.0, 0.0, MouseButton.LEFT, true))
        assertEquals(listOf(Effect.ReleaseHeldInput, Effect.Close), host.onConnectionLost())
        assertEquals(EndReason.ConnectionLost, (host.state as HostState.Ended).reason)
    }

    @Test
    fun silentClientIsDroppedAndInputReleased() {
        active(Capability.CONTROL)
        clock.advance(8_000)
        assertEquals(Effect.ReleaseHeldInput, host.onTick().first())
    }

    @Test
    fun disableEndsTheSessionImmediately() {
        active(Capability.VIEW)
        assertEquals(listOf(SessionEnd(ErrorCode.HOST_ENDED)), sent(host.disable()))
        assertEquals(HostState.Off, host.state)
    }

    @Test
    fun fileOffersNeedTheirCapability() {
        active(Capability.VIEW)
        assertEquals(listOf(FileDecline(1, FileOutcome.DECLINED)), sent(host.onMessage(FileOffer(1, "a.txt", 1))))
        host.grant(Capability.FILES_TO_HOST)
        assertIs<Effect.FileMessage>(host.onMessage(FileOffer(2, "a.txt", 1)).single())
        assertTrue(host.sendFileMessage(FileOffer(3, "b.txt", 1)).isEmpty(), "files-to-client not granted")
    }

    @Test
    fun secondConnectionBeforeClientHelloIsRefusedAsBusy() {
        host.enable()
        assertTrue(host.acceptsConnection())
        assertTrue(host.onConnected(CLIENT.id).isEmpty())
        assertFalse(host.acceptsConnection(), "an authenticated peer is already handshaking")

        val other = PeerId("e".repeat(64))
        assertEquals(listOf(SessionEnd(ErrorCode.BUSY)), sent(host.onConnected(other)))
        // The first peer's hello must still succeed.
        assertIs<HostHello>(sent(host.onMessage(ClientHello(ProtocolVersion.CURRENT, CLIENT.id, CLIENT.name))).single())
        assertIs<HostState.AwaitingApproval>(host.state)
    }

    @Test
    fun sessionEndBeforeClientHelloKeepsHostAdvertising() {
        host.enable()
        host.onConnected(CLIENT.id)
        val effects = host.onMessage(SessionEnd(ErrorCode.CLIENT_ENDED))
        assertEquals(listOf<Effect>(Effect.Close), effects)
        assertEquals(HostState.Advertising, host.state)
        assertTrue(host.acceptsConnection())
    }

    @Test
    fun aConnectionThatNeverSaysHelloIsDroppedAfterTheSilenceLimit() {
        host.enable()
        host.onConnected(CLIENT.id)
        assertFalse(host.acceptsConnection())
        clock.advance(7_999)
        assertTrue(host.onTick().isEmpty())
        clock.advance(1)
        assertEquals(listOf<Effect>(Effect.Close), host.onTick())
        assertEquals(HostState.Advertising, host.state)
        assertTrue(host.acceptsConnection())
    }

    @Test
    fun disablingClosesAConnectionThatHasNotSaidHello() {
        host.enable()
        host.onConnected(CLIENT.id)
        assertEquals(listOf<Effect>(Effect.Close), host.disable())
        host.enable()
        assertTrue(host.acceptsConnection())
    }
}
