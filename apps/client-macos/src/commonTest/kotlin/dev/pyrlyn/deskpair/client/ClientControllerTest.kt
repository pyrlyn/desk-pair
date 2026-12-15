package dev.pyrlyn.deskpair.client

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.PeerId
import dev.pyrlyn.deskpair.protocol.ProtocolVersion
import dev.pyrlyn.deskpair.session.ClientState
import dev.pyrlyn.deskpair.session.EndReason
import dev.pyrlyn.deskpair.session.InMemoryTrustStore
import dev.pyrlyn.deskpair.session.Peer
import dev.pyrlyn.deskpair.session.StreamView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Runs the controller against [SimulatedHost] on virtual time. Simulation only: no network. */
@OptIn(ExperimentalCoroutinesApi::class)
class ClientControllerTest {
    private val self = Peer(PeerId("c".repeat(64)), "Operator Mac")
    private val trust = InMemoryTrustStore()

    private fun TestScope.setup(): Pair<ClientController, Map<Scenario, HostEntry>> {
        val clock = { testScheduler.currentTime }
        val sim = SimulatedHost(backgroundScope, clock, self.id, thinkMillis = 1_000, holdMillis = 5_000)
        val entries = sim.entries()
        val controller = ClientController(backgroundScope, self, trust, clock, entries)
        return controller to Scenario.entries.zip(entries).toMap()
    }

    private fun ClientController.session() = ui.value.session

    @Test
    fun approvalThenViewOnly() = runTest {
        val (c, hosts) = setup()
        c.connect(hosts.getValue(Scenario.VIEW_ONLY))
        runCurrent()
        val waiting = assertIs<ClientState.AwaitingApproval>(c.session())
        assertTrue(waiting.firstPairing)
        advanceTimeBy(1_100)
        val active = assertIs<ClientState.Active>(c.session())
        assertTrue(active.canView && !active.canControl)
        assertEquals(listOf(SimulatedHost.SIMULATED_DISPLAY), active.displays)
        // The first display is selected without a click, so the stream starts right away.
        assertEquals(StreamView.Paused(SimulatedHost.SIMULATED_DISPLAY.id, dev.pyrlyn.deskpair.protocol.StreamPause.STARTING), active.stream)
        assertEquals("View only: input is not sent", modeLabel(active))

        c.request(Capability.CONTROL)
        runCurrent()
        assertEquals(setOf(Capability.CONTROL), c.ui.value.requested)
        advanceTimeBy(20_000)
        assertTrue(!(c.session() as ClientState.Active).canControl, "this host never grants control")
    }

    @Test
    fun controlIsGrantedOnRequestAndTheRequestClears() = runTest {
        val (c, hosts) = setup()
        c.connect(hosts.getValue(Scenario.FULL_CONTROL))
        advanceTimeBy(1_100)
        c.request(Capability.CONTROL)
        advanceTimeBy(1_100)
        assertTrue((c.session() as ClientState.Active).canControl)
        assertTrue(c.ui.value.requested.isEmpty())
    }

    @Test
    fun revokedControlFallsBackToViewOnly() = runTest {
        val (c, hosts) = setup()
        c.connect(hosts.getValue(Scenario.REVOKES_CONTROL))
        advanceTimeBy(1_100)
        assertTrue((c.session() as ClientState.Active).canControl)
        advanceTimeBy(5_000)
        val active = c.session() as ClientState.Active
        assertTrue(active.canView && !active.canControl)
    }

    @Test
    fun negativeOutcomesShowTheirReason() = runTest {
        val (c, hosts) = setup()
        val expected = mapOf(
            Scenario.DENIES to EndReason.Denied,
            Scenario.INCOMPATIBLE to EndReason.Incompatible(ProtocolVersion.CURRENT, ProtocolVersion(2, 0)),
            Scenario.DROPS_LINK to EndReason.ConnectionLost,
            Scenario.HOST_ENDS to EndReason.PeerEnded,
        )
        for ((scenario, reason) in expected) {
            c.connect(hosts.getValue(scenario))
            advanceTimeBy(7_000)
            assertEquals(reason, assertIs<ClientState.Ended>(c.session()).reason, scenario.name)
            c.dismiss()
            assertNull(c.session())
        }
    }

    @Test
    fun impostorIsRefusedUntilThePairingIsForgotten() = runTest {
        val (c, hosts) = setup()
        val real = hosts.getValue(Scenario.FULL_CONTROL)
        c.connect(real)
        advanceTimeBy(1_100)
        c.disconnect()
        runCurrent()
        assertEquals(EndReason.Local, (c.session() as ClientState.Ended).reason)
        c.dismiss()

        c.connect(hosts.getValue(Scenario.IMPOSTOR))
        runCurrent()
        assertIs<EndReason.IdentityChanged>((c.session() as ClientState.Ended).reason)
        assertEquals(SimulatedHost.idFor(real.target), trust.pinned(real.target.key), "pairing unchanged")

        c.forgetPairing()
        assertNull(trust.pinned(real.target.key))
        c.connect(hosts.getValue(Scenario.IMPOSTOR))
        runCurrent()
        assertTrue(assertIs<ClientState.AwaitingApproval>(c.session()).firstPairing, "a new pairing must be approved again")
    }

    @Test
    fun cancelWhileWaitingEndsLocally() = runTest {
        val (c, hosts) = setup()
        c.connect(hosts.getValue(Scenario.VIEW_ONLY))
        runCurrent()
        c.disconnect()
        runCurrent()
        assertEquals(EndReason.Local, (c.session() as ClientState.Ended).reason)
        advanceTimeBy(5_000)
        assertIs<ClientState.Ended>(c.session(), "a late approval does not revive the session")
    }

    @Test
    fun reasonsNeverLeakKeys() {
        val text = ClientController.describe(EndReason.IdentityChanged(PeerId("a".repeat(64)), PeerId("b".repeat(64))))
        assertTrue("aaaa" !in text && "bbbb" !in text)
    }

    @Test
    fun streamLabelNeverClaimsLiveWithoutTheHost() {
        assertEquals("No video yet · not live", streamLabel(StreamView.None))
        assertTrue(streamLabel(StreamView.Paused(1, null)).endsWith("not live"))
    }
}
