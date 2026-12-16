package dev.pyrlyn.deskpair.transport

/**
 * Bonjour browse wrapper. T3 uses [NSNetService] for publish on the host; browse delegates are still
 * being wired to Kotlin/Native Objective-C names, so [start] is a no-op until resolved.
 */
internal class BonjourBrowser(
    private val onHosts: (List<DiscoveredHost>) -> Unit,
) {
    fun start() {
        onHosts(emptyList())
    }

    fun stop() {
        onHosts(emptyList())
    }
}