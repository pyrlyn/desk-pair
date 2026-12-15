package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.Decoded
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.DisplayList
import dev.pyrlyn.deskpair.protocol.FrameReader
import dev.pyrlyn.deskpair.protocol.KeyEvent
import dev.pyrlyn.deskpair.protocol.Modifier
import dev.pyrlyn.deskpair.protocol.MouseButton
import dev.pyrlyn.deskpair.protocol.PointerButton
import dev.pyrlyn.deskpair.protocol.StreamStatus
import dev.pyrlyn.deskpair.protocol.VideoCodec
import dev.pyrlyn.deskpair.protocol.VideoFrame
import dev.pyrlyn.deskpair.protocol.Wire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * Drives both machines over [FakeTransport] through the real frame codec. This is a simulation:
 * it proves the contract and state rules, not discovery, encryption or a live LAN.
 */
class EndToEndTest {
    private val clock = Clock()
    private val trust = InMemoryTrustStore()
    private val client = ClientMachine(CLIENT, trust, clock::now)
    private val host = HostMachine(HOST, clock::now)
    private val hostEffects = mutableListOf<Effect>()
    private val clientEffects = mutableListOf<Effect>()

    private suspend fun deliver(effects: List<Effect>, from: FakeConnection) {
        for (e in effects) when (e) {
            is Effect.Send -> from.send(Wire.encode(e.message, e.payload))
            Effect.Close -> from.close()
            else -> Unit
        }
    }

    /** Moves every pending byte both ways until both sides are quiet. */
    private suspend fun settle(c: FakeConnection, h: FakeConnection, cr: FrameReader, hr: FrameReader) {
        var moved = true
        while (moved) {
            moved = false
            h.poll()?.let { bytes ->
                moved = true
                for (d in hr.feed(bytes)) {
                    val f = d as Decoded.Frame
                    val out = host.onMessage(f.message, f.payload)
                    hostEffects += out
                    deliver(out, h)
                }
            }
            c.poll()?.let { bytes ->
                moved = true
                for (d in cr.feed(bytes)) {
                    val f = d as Decoded.Frame
                    val out = client.onMessage(f.message, f.payload)
                    clientEffects += out
                    deliver(out, c)
                }
            }
        }
    }

    @Test
    fun fullSessionOverFakeTransport() = runTest {
        val (c, h) = FakeTransport().connect(CLIENT.id, HOST.id)
        val cr = FrameReader()
        val hr = FrameReader()
        suspend fun hostDoes(e: List<Effect>) { hostEffects += e; deliver(e, h); settle(c, h, cr, hr) }
        suspend fun clientDoes(e: List<Effect>) { clientEffects += e; deliver(e, c); settle(c, h, cr, hr) }

        host.enable()
        client.connect(TARGET)
        host.onConnected(h.peer)
        clientDoes(client.onConnected(c.peer))
        val waiting = assertIs<ClientState.AwaitingApproval>(client.state)
        assertEquals(HOST, waiting.host)
        assertTrue(waiting.firstPairing)
        assertIs<HostState.AwaitingApproval>(host.state)

        hostDoes(host.approve())
        val active = assertIs<ClientState.Active>(client.state)
        assertTrue(!active.canView && !active.canControl, "approval alone grants nothing")
        assertEquals(HOST.id, trust.pinned(TARGET.key))

        clientDoes(client.requestCapability(Capability.VIEW))
        assertEquals(setOf(Capability.VIEW), (host.state as HostState.Active).requested)
        hostDoes(host.grant(Capability.VIEW))
        val display = DisplayInfo(1, "Built-in", 1512, 982, 3024, 1964)
        hostDoes(listOf(Effect.Send(DisplayList(listOf(display)))))
        clientDoes(client.selectDisplay(1))
        assertEquals(1L, (host.state as HostState.Active).selectedDisplay)
        hostDoes(listOf(Effect.Send(StreamStatus(1, live = true))))
        val frame = VideoFrame(1, 1, VideoCodec.HEVC, true, 3024, 1964, 0)
        hostDoes(listOf(Effect.Send(frame, byteArrayOf(9))))
        assertEquals(Effect.Frame(frame, byteArrayOf(9)), clientEffects.last())

        // View-only: the client refuses to build input at all.
        assertTrue(client.input { KeyEvent(it, 0, true) }.isEmpty())

        hostDoes(host.grant(Capability.CONTROL))
        clientDoes(client.input { PointerButton(it, 1, 10.0, 10.0, MouseButton.LEFT, pressed = true) })
        clientDoes(client.input { KeyEvent(it, 56, pressed = true, modifiers = setOf(Modifier.SHIFT)) })
        assertEquals(2, hostEffects.filterIsInstance<Effect.InjectInput>().size)

        // Revoking control mid-drag releases held input on the host before anything else.
        val revoke = host.revoke(Capability.CONTROL)
        assertEquals(Effect.ReleaseHeldInput, revoke.first())
        hostDoes(revoke)
        assertTrue(!(client.state as ClientState.Active).canControl)
        assertTrue(client.input { KeyEvent(it, 0, true) }.isEmpty())

        hostDoes(host.endSession())
        assertEquals(EndReason.PeerEnded, (client.state as ClientState.Ended).reason)
        assertEquals(EndReason.Local, (host.state as HostState.Ended).reason)
    }
}
