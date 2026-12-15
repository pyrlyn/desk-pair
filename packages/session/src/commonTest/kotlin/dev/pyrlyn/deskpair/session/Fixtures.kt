package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.PeerId

internal val HOST = Peer(PeerId("a".repeat(64)), "Studio Mac")
internal val CLIENT = Peer(PeerId("b".repeat(64)), "Operator Mac")
internal val IMPOSTOR = PeerId("c".repeat(64))
internal val TARGET = HostTarget("Studio Mac._deskpair._tcp.local.", "Studio Mac")

internal class Clock(var now: Long = 1_000) {
    fun advance(ms: Long) { now += ms }
}

internal fun sent(effects: List<Effect>) = effects.filterIsInstance<Effect.Send>().map { it.message }
