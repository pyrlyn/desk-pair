package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.CapabilityChanged
import dev.pyrlyn.deskpair.protocol.ClientHello
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.DisplayList
import dev.pyrlyn.deskpair.protocol.ErrorCode
import dev.pyrlyn.deskpair.protocol.HostHello
import dev.pyrlyn.deskpair.protocol.Ping
import dev.pyrlyn.deskpair.protocol.ProtocolVersion
import dev.pyrlyn.deskpair.protocol.ReleaseAllInput
import dev.pyrlyn.deskpair.protocol.SessionAccepted
import dev.pyrlyn.deskpair.protocol.SessionEnd
import dev.pyrlyn.deskpair.protocol.StreamPause
import dev.pyrlyn.deskpair.protocol.StreamStatus
import dev.pyrlyn.deskpair.protocol.VideoCodec
import dev.pyrlyn.deskpair.protocol.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClientMachineTest {
    private val clock = Clock()
    private val trust = InMemoryTrustStore()
    private val client = ClientMachine(CLIENT, trust, clock::now)

    private fun active(vararg caps: Capability): ClientState.Active {
        client.connect(TARGET)
        client.onConnected(HOST.id)
        client.onMessage(HostHello(ProtocolVersion.CURRENT, HOST.id, HOST.name))
        client.onMessage(SessionAccepted(5))
        caps.forEach { client.onMessage(CapabilityChanged(it, true)) }
        return client.state as ClientState.Active
    }

    @Test
    fun helloCarriesOurIdentity() {
        client.connect(TARGET)
        assertEquals(listOf(ClientHello(ProtocolVersion.CURRENT, CLIENT.id, CLIENT.name)), sent(client.onConnected(HOST.id)))
    }

    @Test
    fun changedIdentityUnderAPairingIsRefusedBeforeAnythingIsSent() {
        trust.pin(TARGET.key, HOST.id)
        client.connect(TARGET)
        val effects = client.onConnected(IMPOSTOR)
        assertEquals(listOf<Effect>(Effect.Close), effects)
        assertEquals(EndReason.IdentityChanged(HOST.id, IMPOSTOR), (client.state as ClientState.Ended).reason)
        assertEquals(HOST.id, trust.pinned(TARGET.key), "the old pairing stays")
    }

    @Test
    fun helloThatDisagreesWithTheAuthenticatedKeyIsAProtocolError() {
        client.connect(TARGET)
        client.onConnected(HOST.id)
        client.onMessage(HostHello(ProtocolVersion.CURRENT, IMPOSTOR, "Studio Mac"))
        assertIs<EndReason.ProtocolError>((client.state as ClientState.Ended).reason)
    }

    @Test
    fun knownHostIsNotAFirstPairing() {
        trust.pin(TARGET.key, HOST.id)
        client.connect(TARGET)
        client.onConnected(HOST.id)
        client.onMessage(HostHello(ProtocolVersion.CURRENT, HOST.id, HOST.name))
        assertEquals(false, (client.state as ClientState.AwaitingApproval).firstPairing)
    }

    @Test
    fun denialEndsWithoutPinning() {
        client.connect(TARGET)
        client.onConnected(HOST.id)
        client.onMessage(HostHello(ProtocolVersion.CURRENT, HOST.id, HOST.name))
        client.onMessage(SessionEnd(ErrorCode.DENIED))
        assertEquals(EndReason.Denied, (client.state as ClientState.Ended).reason)
        assertNull(trust.pinned(TARGET.key))
    }

    @Test
    fun incompatibleHostVersionEnds() {
        client.connect(TARGET)
        client.onConnected(HOST.id)
        client.onMessage(HostHello(ProtocolVersion(2, 0), HOST.id, HOST.name))
        assertEquals(
            EndReason.Incompatible(ProtocolVersion.CURRENT, ProtocolVersion(2, 0)),
            (client.state as ClientState.Ended).reason,
        )
    }

    @Test
    fun framesAreShownOnlyWhileLiveForTheSelectedDisplay() {
        active(Capability.VIEW)
        client.onMessage(DisplayList(listOf(DisplayInfo(1, "A", 10, 10, 20, 20), DisplayInfo(2, "B", 10, 10, 10, 10))))
        val frame = VideoFrame(1, 1, VideoCodec.H264, true, 20, 20, 0)
        assertTrue(client.onMessage(frame, byteArrayOf(1)).isEmpty(), "no stream selected yet")
        client.selectDisplay(1)
        assertTrue(client.onMessage(frame, byteArrayOf(1)).isEmpty(), "starting is not live")
        client.onMessage(StreamStatus(1, live = true))
        assertEquals(1, client.onMessage(frame, byteArrayOf(1)).size)
        assertTrue(client.onMessage(frame.copy(displayId = 2), byteArrayOf(1)).isEmpty())
        client.onMessage(StreamStatus(1, live = false, pause = StreamPause.SCREEN_LOCKED))
        assertEquals(StreamView.Paused(1, StreamPause.SCREEN_LOCKED), (client.state as ClientState.Active).stream)
        assertTrue(client.onMessage(frame, byteArrayOf(1)).isEmpty())
    }

    @Test
    fun removedDisplayPausesTheStream() {
        active(Capability.VIEW)
        client.onMessage(DisplayList(listOf(DisplayInfo(1, "A", 10, 10, 20, 20))))
        client.selectDisplay(1)
        client.onMessage(StreamStatus(1, live = true))
        client.onMessage(DisplayList(emptyList()))
        assertEquals(StreamView.Paused(1, StreamPause.DISPLAY_REMOVED), (client.state as ClientState.Active).stream)
    }

    @Test
    fun losingViewDropsTheStream() {
        active(Capability.VIEW)
        client.onMessage(DisplayList(listOf(DisplayInfo(1, "A", 10, 10, 20, 20))))
        client.selectDisplay(1)
        client.onMessage(StreamStatus(1, live = true))
        client.onMessage(CapabilityChanged(Capability.VIEW, false))
        assertEquals(StreamView.None, (client.state as ClientState.Active).stream)
    }

    @Test
    fun focusLossReleasesInputOnlyWithControl() {
        active(Capability.VIEW)
        assertTrue(client.focusLost().isEmpty())
        client.onMessage(CapabilityChanged(Capability.CONTROL, true))
        assertEquals(listOf(ReleaseAllInput(5)), sent(client.focusLost()))
    }

    @Test
    fun silentLinkEndsTheSession() {
        active()
        clock.advance(2_000)
        assertIs<Ping>(sent(client.onTick()).single())
        clock.advance(6_000)
        client.onTick()
        assertEquals(EndReason.ConnectionLost, (client.state as ClientState.Ended).reason)
    }

    @Test
    fun hostThatNeverAnswersTheHelloEndsTheAttempt() {
        client.connect(TARGET)
        client.onConnected(HOST.id)
        clock.advance(2_000)
        assertTrue(client.onTick().isEmpty(), "no keep-alive before the host's hello")
        clock.advance(6_000)
        assertEquals(listOf<Effect>(Effect.Close), client.onTick())
        assertEquals(EndReason.ConnectionLost, (client.state as ClientState.Ended).reason)
    }

    @Test
    fun connectingBeforeTheHandshakeDoesNotTimeOut() {
        client.connect(TARGET)
        clock.advance(60_000)
        assertTrue(client.onTick().isEmpty())
        assertIs<ClientState.Connecting>(client.state)
    }

    @Test
    fun nothingIsHonoredAfterTheEnd() {
        active(Capability.CONTROL)
        client.onConnectionLost()
        assertTrue(client.onMessage(Ping(1)).isEmpty())
        assertTrue(client.onMessage(CapabilityChanged(Capability.VIEW, true)).isEmpty())
        assertIs<ClientState.Ended>(client.state)
    }
}
