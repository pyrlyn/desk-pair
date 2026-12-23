package dev.pyrlyn.deskpair.agent

import dev.pyrlyn.deskpair.files.FileTransfers
import dev.pyrlyn.deskpair.files.Hasher
import dev.pyrlyn.deskpair.files.IncomingFile
import dev.pyrlyn.deskpair.files.ReceiveFolder
import dev.pyrlyn.deskpair.files.Stage
import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.ClientHello
import dev.pyrlyn.deskpair.protocol.Decoded
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.DisplayList
import dev.pyrlyn.deskpair.protocol.ErrorCode
import dev.pyrlyn.deskpair.protocol.FileOffer
import dev.pyrlyn.deskpair.protocol.FileOutcome
import dev.pyrlyn.deskpair.protocol.FrameReader
import dev.pyrlyn.deskpair.protocol.Message
import dev.pyrlyn.deskpair.protocol.PeerId
import dev.pyrlyn.deskpair.protocol.PointerMove
import dev.pyrlyn.deskpair.protocol.ProtocolVersion
import dev.pyrlyn.deskpair.protocol.SelectDisplay
import dev.pyrlyn.deskpair.protocol.SessionAccepted
import dev.pyrlyn.deskpair.protocol.SessionEnd
import dev.pyrlyn.deskpair.protocol.StreamPause
import dev.pyrlyn.deskpair.protocol.StreamStatus
import dev.pyrlyn.deskpair.protocol.VideoFrame
import dev.pyrlyn.deskpair.protocol.Wire
import dev.pyrlyn.deskpair.session.FakeConnection
import dev.pyrlyn.deskpair.session.FakeTransport
import dev.pyrlyn.deskpair.session.HostState
import dev.pyrlyn.deskpair.session.Peer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The Agent controller over the fake transport with a fake platform. Simulation only. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentControllerTest {
    private val host = Peer(PeerId("a".repeat(64)), "Studio Mac")
    private val client = Peer(PeerId("b".repeat(64)), "Operator Mac")
    private val display = DisplayInfo(7, "Built-in", 1440, 900, 2880, 1800)

    private class FakePlatform(var displays: List<DisplayInfo>) : AgentPlatform {
        val injected = mutableListOf<Message>()
        var releases = 0
        var streaming: Long? = null
        var keyframeRequests = 0
        var onFrame: ((EncodedFrame) -> Unit)? = null
        override fun displays() = displays
        override fun screenRecordingAllowed() = true
        override fun accessibilityAllowed() = true
        override var inputDenied: String? = null
        override fun startStream(displayId: Long, onFrame: (EncodedFrame) -> Unit, onStatus: (StreamPause?) -> Unit) {
            streaming = displayId
            this.onFrame = onFrame
            onStatus(null)
        }
        override fun stopStream() { streaming = null; onFrame = null }
        override fun requestKeyframe() { keyframeRequests++ }
        override fun inject(message: Message) { injected += message }
        override fun releaseInput() { releases++ }
    }

    private object NoHash : Hasher {
        override fun update(bytes: ByteArray) = Unit
        override fun hex() = "0".repeat(64)
    }

    private object EmptyFolder : ReceiveFolder {
        override fun freeBytes() = Long.MAX_VALUE / 2
        override fun exists(name: String) = false
        override fun create(name: String): IncomingFile? = null
    }

    private class Harness(val agent: AgentController, val platform: FakePlatform, val link: FakeConnection) {
        private val reader = FrameReader()
        val received = mutableListOf<Pair<Message, ByteArray>>()

        fun drain(): List<Message> {
            while (true) {
                val bytes = link.poll() ?: break
                for (d in reader.feed(bytes)) if (d is Decoded.Frame) received += d.message to d.payload
            }
            return received.map { it.first }
        }
    }

    private fun TestScope.harness(): Harness {
        val platform = FakePlatform(listOf(display))
        val agent = AgentController(
            backgroundScope, host, { testScheduler.currentTime }, platform,
            { send -> FileTransfers(false, send, EmptyFolder, { NoHash }) },
        )
        agent.setSharing(true)
        val (clientEnd, hostEnd) = FakeTransport().connect(client.id, host.id)
        agent.attach(hostEnd)
        return Harness(agent, platform, clientEnd)
    }

    private suspend fun TestScope.say(h: Harness, m: Message) {
        h.link.send(Wire.encode(m))
        runCurrent()
    }

    private suspend fun TestScope.activeSession(h: Harness): Long {
        say(h, ClientHello(ProtocolVersion.CURRENT, client.id, client.name))
        assertIs<HostState.AwaitingApproval>(h.agent.ui.value.host)
        h.agent.approve()
        runCurrent()
        return h.drain().filterIsInstance<SessionAccepted>().single().session
    }

    @Test
    fun nothingIsSharedUntilViewIsGrantedAndADisplayChosen() = runTest {
        val h = harness()
        activeSession(h)
        assertTrue(h.drain().none { it is DisplayList })
        h.agent.grant(Capability.VIEW)
        runCurrent()
        assertEquals(listOf(display), h.drain().filterIsInstance<DisplayList>().single().displays)
        assertEquals(null, h.platform.streaming)
        say(h, SelectDisplay(7))
        assertEquals(7L, h.platform.streaming)
        val statuses = h.drain().filterIsInstance<StreamStatus>()
        assertEquals(listOf(StreamPause.STARTING), statuses.map { it.pause }, "capture alone does not make the stream live")
        assertTrue(!statuses.last().live)
    }

    @Test
    fun aSystemThatRefusesInputIsReportedOnceControlIsGranted() = runTest {
        val h = harness()
        activeSession(h)
        h.platform.inputDenied = "no input"
        h.agent.grant(Capability.VIEW)
        say(h, SelectDisplay(7))
        assertEquals("Sharing display 7", h.agent.ui.value.streaming)
        h.agent.grant(Capability.CONTROL)
        runCurrent()
        assertEquals("no input", h.agent.ui.value.streaming)
        h.agent.revoke(Capability.CONTROL)
        runCurrent()
        assertEquals("Sharing display 7", h.agent.ui.value.streaming)
    }

    @Test
    fun framesStartAtAKeyframeAndStopWhenViewIsRevoked() = runTest {
        val h = harness()
        activeSession(h)
        h.agent.grant(Capability.VIEW)
        say(h, SelectDisplay(7))
        h.platform.onFrame!!(EncodedFrame(byteArrayOf(9), keyframe = false, 1440, 900, 1))
        h.platform.onFrame!!(EncodedFrame(byteArrayOf(1, 2), keyframe = true, 1440, 900, 2))
        h.platform.onFrame!!(EncodedFrame(byteArrayOf(3), keyframe = false, 1440, 900, 3))
        runCurrent()
        h.drain()
        val frames = h.received.filter { it.first is VideoFrame }
        assertEquals(listOf(true, false), frames.map { (it.first as VideoFrame).keyframe })
        // The Client drops frames until the stream is live, so "live" must come right before the keyframe.
        val firstFrame = h.received.indexOfFirst { it.first is VideoFrame }
        assertEquals(StreamStatus(7, live = true), h.received[firstFrame - 1].first)
        assertContentEquals(byteArrayOf(1, 2), frames.first().second)
        h.agent.revoke(Capability.VIEW)
        runCurrent()
        assertEquals(null, h.platform.streaming)
    }

    @Test
    fun inputNeedsControlAndRevokingControlReleasesHeldInput() = runTest {
        val h = harness()
        val session = activeSession(h)
        say(h, PointerMove(session, 7, 10.0, 10.0))
        assertTrue(h.platform.injected.isEmpty())
        h.agent.grant(Capability.CONTROL)
        say(h, PointerMove(session, 7, 10.0, 10.0))
        assertEquals(1, h.platform.injected.size)
        h.agent.revoke(Capability.CONTROL)
        runCurrent()
        assertEquals(1, h.platform.releases)
        say(h, PointerMove(session, 7, 11.0, 11.0))
        assertEquals(1, h.platform.injected.size)
    }

    @Test
    fun aLostLinkReleasesInputAndStopsCapture() = runTest {
        val h = harness()
        activeSession(h)
        h.agent.grant(Capability.VIEW)
        h.agent.grant(Capability.CONTROL)
        say(h, SelectDisplay(7))
        h.link.close()
        runCurrent()
        assertIs<HostState.Ended>(h.agent.ui.value.host)
        assertEquals(null, h.platform.streaming)
        assertTrue(h.platform.releases >= 1)
    }

    @Test
    fun aSecondMacIsToldTheHostIsBusy() = runTest {
        val h = harness()
        activeSession(h)
        val (other, otherHostEnd) = FakeTransport().connect(PeerId("d".repeat(64)), host.id)
        h.agent.attach(otherHostEnd)
        runCurrent()
        val frames = FrameReader().feed(other.poll()!!)
        assertEquals(SessionEnd(ErrorCode.BUSY), (frames.single() as Decoded.Frame).message)
        assertIs<HostState.Active>(h.agent.ui.value.host)
    }

    @Test
    fun incomingFilesWaitForTheLocalUserOnlyWhenAllowed() = runTest {
        val h = harness()
        activeSession(h)
        say(h, FileOffer(1, "a.txt", 3))
        assertTrue(h.agent.ui.value.transfers.isEmpty())
        h.agent.grant(Capability.FILES_TO_HOST)
        say(h, FileOffer(3, "a.txt", 3))
        assertEquals(Stage.WAITING_FOR_YOU, h.agent.ui.value.transfers.single().stage)
        h.agent.declineFile(3)
        runCurrent()
        assertEquals(FileOutcome.DECLINED, h.agent.ui.value.transfers.single().outcome)
    }

    @Test
    fun aNewMacCanConnectAfterTheLastSessionEnded() = runTest {
        val h = harness()
        activeSession(h)
        h.agent.endSession()
        runCurrent()
        val (_, nextHostEnd) = FakeTransport().connect(client.id, host.id)
        h.agent.attach(nextHostEnd)
        runCurrent()
        assertIs<HostState.Advertising>(h.agent.ui.value.host)
    }
}
