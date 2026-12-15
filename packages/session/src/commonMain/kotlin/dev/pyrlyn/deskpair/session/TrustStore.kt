package dev.pyrlyn.deskpair.session

import dev.pyrlyn.deskpair.protocol.PeerId

/**
 * Pairings the client remembers, keyed by how the user picked the host (the discovery
 * instance name or a manually typed address). A later connection under the same key must
 * present the same key; a different one is refused until the user forgets the pairing.
 */
public interface TrustStore {
    public fun pinned(key: String): PeerId?
    public fun pin(key: String, id: PeerId)
    public fun forget(key: String)
}

public class InMemoryTrustStore : TrustStore {
    private val pins = mutableMapOf<String, PeerId>()
    override fun pinned(key: String): PeerId? = pins[key]
    override fun pin(key: String, id: PeerId) { pins[key] = id }
    override fun forget(key: String) { pins.remove(key) }
}
