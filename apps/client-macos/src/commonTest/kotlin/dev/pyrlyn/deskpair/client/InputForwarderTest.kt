package dev.pyrlyn.deskpair.client

import dev.pyrlyn.deskpair.protocol.Bounds
import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.DisplayList
import dev.pyrlyn.deskpair.protocol.KeyEvent
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.Modifier
import dev.pyrlyn.deskpair.protocol.MouseButton
import dev.pyrlyn.deskpair.protocol.PeerId
import dev.pyrlyn.deskpair.protocol.PointerButton
import dev.pyrlyn.deskpair.protocol.PointerMove
import dev.pyrlyn.deskpair.protocol.Scroll
import dev.pyrlyn.deskpair.protocol.SelectDisplay
import dev.pyrlyn.deskpair.protocol.StreamStatus
import dev.pyrlyn.deskpair.protocol.VideoCodec
import dev.pyrlyn.deskpair.protocol.VideoFrame
import dev.pyrlyn.deskpair.session.ClientState
import dev.pyrlyn.deskpair.session.Effect
import dev.pyrlyn.deskpair.session.FakeTransport
import dev.pyrlyn.deskpair.session.HostMachine
import dev.pyrlyn.deskpair.session.HostTarget
import dev.pyrlyn.deskpair.session.InMemoryTrustStore
import dev.pyrlyn.deskpair.session.LinkPump
import dev.pyrlyn.deskpair.session.Peer
import dev.pyrlyn.deskpair.session.StreamView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Client against a real [HostMachine] over the fake transport. Simulation only: no network. */
@OptIn(ExperimentalCoroutinesApi::class)
class InputForwarderTest {
    private val clientPeer = Peer(PeerId("c".repeat(64)), "Operator Mac")
    private val hostPeer = Peer(PeerId("d".repeat(64)), "Studio Mac")
    private val display = DisplayInfo(7, "Built-in", 1440, 900, 2880, 1800)

    private class Rig(
        val client: ClientController,
        val host: HostMachine,
        val hostApply: (List<Effect>) -> Unit,
        val injected: MutableList<Message>,
        val released: () -> Int,
        val selected: MutableList<Long>,
        val frames: MutableList<VideoFrame>,
        var resets: Int = 0,
    )

    private fun TestScope.rig(): Rig {
        val clock = { testScheduler.currentTime }
        val (clientConn, hostConn) = FakeTransport().connect(clientPeer.id, hostPeer.id)
        val host = HostMachine(hostPeer, clock)
        val injected = mutableListOf<Message>()
        val selected = mutableListOf<Long>()
        var released = 0
        lateinit var pump: LinkPump
        fun apply(effects: List<Effect>) {
            for (e in effects) when (e) {
                is Effect.Send -> pump.send(e.message, e.payload)
                is Effect.InjectInput -> injected += e.message
                Effect.ReleaseHeldInput -> released++
                is Effect.Close -> pump.close()
                else -> Unit
            }
        }
        pump = LinkPump(
            backgroundScope, hostConn,
            onFrame = { m, p ->
                if (m is SelectDisplay) selected += m.displayId
                apply(host.onMessage(m, p))
            },
            onViolation = {}, onClosed = {},
        )
        val frames = mutableListOf<VideoFrame>()
        lateinit var rig: Rig
        val client = ClientController(
            backgroundScope, clientPeer, InMemoryTrustStore(), clock, emptyList(),
            onVideo = { f, _ -> frames += f },
            onStreamReset = { rig.resets++ },
        )
        rig = Rig(client, host, ::apply, injected, { released }, selected, frames)
        host.enable()
        pump.start()
        apply(host.onConnected(clientPeer.id))
        client.connect(HostEntry(HostTarget("test:studio", "Studio Mac"), null) { clientConn })
        runCurrent()
        apply(host.approve())
        apply(host.grant(Capability.VIEW))
        apply(host.sendStream(DisplayList(listOf(display))))
        runCurrent()
        return rig
    }

    @Test
    fun theFirstDisplayIsShownAndFramesReachTheDecoder() = runTest {
        val r = rig()
        assertEquals(listOf(display.id), r.selected, "selected without a click")
        r.hostApply(r.host.sendStream(StreamStatus(display.id, live = true)))
        r.hostApply(r.host.sendStream(VideoFrame(display.id, 1, VideoCodec.H264, true, 2880, 1800, 0), byteArrayOf(0, 0, 0, 1, 0x65)))
        runCurrent()
        assertEquals(StreamView.Live(display.id), (r.client.ui.value.session as ClientState.Active).stream)
        assertEquals(1, r.frames.size)
        assertTrue(r.resets >= 1, "a new stream clears the old picture")
    }

    @Test
    fun viewOnlySendsNoInputWhateverThePointerDoes() = runTest {
        val r = rig()
        val input = InputForwarder(r.client) { testScheduler.currentTime }
        input.enter(display.id, 10.0, 10.0)
        input.button(display.id, 10.0, 10.0, MouseButton.LEFT, true)
        assertFalse(input.key(0, true, 0))
        runCurrent()
        assertTrue(r.injected.isEmpty())
    }

    @Test
    fun pointerAndKeysGoToTheHostWhileInsideAndStopAtTheEdge() = runTest {
        val r = rig()
        r.hostApply(r.host.grant(Capability.CONTROL))
        runCurrent()
        val input = InputForwarder(r.client) { testScheduler.currentTime }

        input.enter(display.id, 100.0, 200.0)
        input.button(display.id, 100.0, 200.0, MouseButton.LEFT, true)
        input.button(display.id, 100.0, 200.0, MouseButton.LEFT, false)
        input.button(display.id, 101.0, 200.0, MouseButton.LEFT, true)
        input.button(display.id, 101.0, 200.0, MouseButton.LEFT, false)
        input.scroll(0.0, -3.0, precise = false)
        // Shift + Command + A, flags as NSEvent reports them.
        assertTrue(input.key(0, true, (1L shl 17) or (1L shl 20)))
        input.button(display.id, 120.0, 220.0, MouseButton.RIGHT, true)
        runCurrent()

        assertEquals(PointerMove(1, display.id, 100.0, 200.0), r.injected[0])
        val clicks = r.injected.filterIsInstance<PointerButton>()
        assertEquals(listOf(1, 1, 2, 2), clicks.take(4).map { it.clickCount }, "second click is a double click")
        assertIs<Scroll>(r.injected.first { it is Scroll })
        assertEquals(setOf(Modifier.SHIFT, Modifier.COMMAND), r.injected.filterIsInstance<KeyEvent>().single().modifiers)

        // Leaving the picture: the host lets go of the held right button and the keyboard comes back.
        input.leave()
        runCurrent()
        assertEquals(1, r.released())
        val before = r.injected.size
        assertFalse(input.key(1, true, 0))
        input.move(display.id, 5.0, 5.0)
        runCurrent()
        assertEquals(before, r.injected.size, "nothing is forwarded after the edge")
    }

    @Test
    fun addressesAreParsedStrictly() {
        assertEquals(dev.pyrlyn.deskpair.transport.ManualTarget("192.0.2.10", 9847), manualTarget("192.0.2.10"))
        assertEquals(dev.pyrlyn.deskpair.transport.ManualTarget("studio.local", 1234), manualTarget(" studio.local:1234 "))
        assertEquals(null, manualTarget("studio.local:99999"))
        assertEquals(null, manualTarget("two words"))
        assertEquals(null, manualTarget(":80"))
    }

    @Test
    fun quadrupleClickClampsClickCountAndOutOfRangeKeyCodeIsIgnored() = runTest {
        val r = rig()
        r.hostApply(r.host.grant(Capability.CONTROL))
        runCurrent()
        val input = InputForwarder(r.client) { testScheduler.currentTime }

        input.enter(display.id, 50.0, 50.0)
        repeat(4) {
            input.button(display.id, 50.0, 50.0, MouseButton.LEFT, true)
            input.button(display.id, 50.0, 50.0, MouseButton.LEFT, false)
        }
        assertFalse(input.key(Bounds.MAX_KEY_CODE + 1, true, 0))
        assertFalse(input.key(-1, true, 0))
        runCurrent()

        val clicks = r.injected.filterIsInstance<PointerButton>()
        assertEquals(8, clicks.size)
        assertEquals(listOf(1, 1, 2, 2, 3, 3, 3, 3), clicks.map { it.clickCount })
        assertTrue(r.injected.filterIsInstance<KeyEvent>().isEmpty())
    }
}
