package dev.pyrlyn.deskpair.client

import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.CapabilityRequest
import dev.pyrlyn.deskpair.protocol.Decoded
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.DisplayList
import dev.pyrlyn.deskpair.protocol.FrameReader
import dev.pyrlyn.deskpair.protocol.PeerId
import dev.pyrlyn.deskpair.protocol.ProtocolVersion
import dev.pyrlyn.deskpair.protocol.Wire
import dev.pyrlyn.deskpair.session.Connection
import dev.pyrlyn.deskpair.session.Effect
import dev.pyrlyn.deskpair.session.FakeConnection
import dev.pyrlyn.deskpair.session.FakeTransport
import dev.pyrlyn.deskpair.session.HostMachine
import dev.pyrlyn.deskpair.session.HostState
import dev.pyrlyn.deskpair.session.HostTarget
import dev.pyrlyn.deskpair.session.Peer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Scripted host behaviours the shell can be exercised against. */
public enum class Scenario(public val label: String) {
    VIEW_ONLY("approves, view only"),
    FULL_CONTROL("approves, grants control on request"),
    REVOKES_CONTROL("grants control, then revokes it"),
    DENIES("declines the request"),
    INCOMPATIBLE("runs protocol 2.0"),
    IMPOSTOR("same name as Studio Mac, different key"),
    DROPS_LINK("drops the connection after a while"),
    HOST_ENDS("ends the session after a while"),
}

/**
 * An in-process stand-in for DeskPair Agent until the real transport exists. It runs the
 * shared [HostMachine] over [FakeTransport], so the client talks the real contract, but no
 * network, discovery or encryption is involved and the "local user" is a script.
 */
public class SimulatedHost(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val client: PeerId,
    /** How long the scripted host user takes to react, and how long timed scenarios run. */
    private val thinkMillis: Long = 1_500,
    private val holdMillis: Long = 6_000,
) {
    public fun entries(): List<HostEntry> = Scenario.entries.map { scenario ->
        val target = when (scenario) {
            // Shares the pairing key with FULL_CONTROL to show the identity-change refusal.
            Scenario.IMPOSTOR, Scenario.FULL_CONTROL -> HostTarget("sim:studio", "Studio Mac")
            else -> HostTarget("sim:${scenario.name.lowercase()}", "Test Mac · ${scenario.label}")
        }
        HostEntry(target, "Simulated: ${scenario.label}") { open(scenario, target) }
    }

    public fun open(scenario: Scenario, target: HostTarget): Connection {
        val id = if (scenario == Scenario.IMPOSTOR) IMPOSTOR_ID else idFor(target)
        val version = if (scenario == Scenario.INCOMPATIBLE) ProtocolVersion(2, 0) else ProtocolVersion.CURRENT
        val host = HostMachine(Peer(id, target.displayName), clock, version = version)
        val (clientEnd, hostEnd) = FakeTransport().connect(client, id)
        run(scenario, host, hostEnd)
        return clientEnd
    }

    private fun run(scenario: Scenario, host: HostMachine, link: FakeConnection) {
        val out = Channel<Effect>(Channel.UNLIMITED)
        fun apply(effects: List<Effect>) = effects.forEach { out.trySend(it) }
        scope.launch {
            for (e in out) when (e) {
                is Effect.Send -> if (!link.send(Wire.encode(e.message, e.payload))) break
                Effect.Close -> break
                else -> Unit
            }
            link.close()
        }
        host.enable()
        apply(host.onConnected(client))
        var scripted = false
        scope.launch {
            val frames = FrameReader()
            while (isActive) {
                val bytes = link.receive() ?: break
                for (d in frames.feed(bytes)) {
                    when (d) {
                        is Decoded.Frame -> {
                            apply(host.onMessage(d.message, d.payload))
                            val m = d.message
                            if (m is CapabilityRequest && m.capability == Capability.CONTROL && scenario.grantsControl()) {
                                scope.launch {
                                    delay(thinkMillis)
                                    apply(host.grant(Capability.CONTROL))
                                }
                            }
                            if (!scripted && host.state is HostState.AwaitingApproval) {
                                scripted = true
                                script(scenario, host, ::apply)
                            }
                        }
                        is Decoded.Invalid -> apply(host.onProtocolViolation(d.reason))
                    }
                }
            }
            apply(host.onConnectionLost())
            out.close()
        }
    }

    private fun script(scenario: Scenario, host: HostMachine, apply: (List<Effect>) -> Unit) {
        scope.launch {
            delay(thinkMillis)
            if (scenario == Scenario.DENIES) {
                apply(host.deny())
                return@launch
            }
            apply(host.approve())
            apply(host.grant(Capability.VIEW))
            apply(listOf(Effect.Send(DisplayList(listOf(SIMULATED_DISPLAY)))))
            if (scenario == Scenario.REVOKES_CONTROL) apply(host.grant(Capability.CONTROL))
            when (scenario) {
                Scenario.REVOKES_CONTROL -> { delay(holdMillis); apply(host.revoke(Capability.CONTROL)) }
                Scenario.DROPS_LINK -> { delay(holdMillis); apply(listOf(Effect.Close)) }
                Scenario.HOST_ENDS -> { delay(holdMillis); apply(host.endSession()) }
                else -> Unit
            }
        }
    }

    private fun Scenario.grantsControl() = this == Scenario.FULL_CONTROL

    public companion object {
        public val SIMULATED_DISPLAY: DisplayInfo = DisplayInfo(1, "Simulated Retina Display", 1512, 982, 3024, 1964)
        internal val IMPOSTOR_ID = PeerId("f".repeat(64))

        /** Stable fake key per target so pairings survive app restarts within the simulation. */
        internal fun idFor(target: HostTarget): PeerId {
            val seed = target.key.encodeToByteArray().fold(17L) { acc, b -> acc * 31 + b }
            val hex = (0 until 8).joinToString("") { i -> ((seed ushr (i * 7)) and 0xFF).toString(16).padStart(2, '0') }
            return PeerId(hex.repeat(4))
        }
    }
}
