package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.ClientHello
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.DisplayList
import dev.pyrlyn.deskpair.protocol.ProtocolVersion
import dev.pyrlyn.deskpair.protocol.SelectDisplay
import dev.pyrlyn.deskpair.protocol.VideoCodec
import dev.pyrlyn.deskpair.protocol.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StreamTest {
    private val clock = Clock()
    private val host = HostMachine(HOST, clock::now)
    private val display = DisplayInfo(1, "Built-in", 1440, 900, 2880, 1800)
    private val frame = VideoFrame(1, 0, VideoCodec.H264, true, 2880, 1800, 0)

    private fun active() {
        host.enable()
        host.onConnected(CLIENT.id)
        host.onMessage(ClientHello(ProtocolVersion.CURRENT, CLIENT.id, CLIENT.name))
        host.approve()
    }

    @Test
    fun nothingLeavesWithoutView() {
        active()
        assertTrue(host.sendStream(DisplayList(listOf(display))).isEmpty())
        assertTrue(host.sendStream(frame, byteArrayOf(1)).isEmpty())
    }

    @Test
    fun framesGoOnlyForTheSelectedDisplay() {
        active()
        host.grant(Capability.VIEW)
        assertEquals(1, host.sendStream(DisplayList(listOf(display))).size)
        assertTrue(host.sendStream(frame, byteArrayOf(1)).isEmpty())
        host.onMessage(SelectDisplay(1))
        assertEquals(listOf<Effect>(Effect.Send(frame, byteArrayOf(1))), host.sendStream(frame, byteArrayOf(1)))
        assertTrue(host.sendStream(frame.copy(displayId = 2), byteArrayOf(1)).isEmpty())
    }

    @Test
    fun revokingViewStopsFrames() {
        active()
        host.grant(Capability.VIEW)
        host.onMessage(SelectDisplay(1))
        host.revoke(Capability.VIEW)
        assertTrue(host.sendStream(frame, byteArrayOf(1)).isEmpty())
    }

    @Test
    fun onlyStreamMessagesAreAccepted() {
        active()
        assertFailsWith<IllegalArgumentException> { host.sendStream(SelectDisplay(1)) }
    }
}
