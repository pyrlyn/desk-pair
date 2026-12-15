@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package dev.pyrlyn.deskpair.transport

import kotlinx.cinterop.ObjCSignatureOverride
import platform.Foundation.NSNetService
import platform.Foundation.NSNetServiceBrowser
import platform.Foundation.NSNetServiceBrowserDelegateProtocol
import platform.Foundation.NSNetServiceDelegateProtocol
import platform.darwin.NSObject

/** Bonjour types are fully qualified with a trailing dot; publish and browse must use the same one. */
internal const val BONJOUR_TYPE_FQ: String = "$BONJOUR_SERVICE_TYPE."

private const val RESOLVE_TIMEOUT_SECONDS = 5.0

/**
 * Browses for Agents and resolves each one to a host name and port. Must run on a thread with a
 * run loop (the main thread in the apps), because NSNetService delivers its callbacks there.
 */
internal class BonjourBrowser(
    private val onHosts: (List<DiscoveredHost>) -> Unit,
) {
    private var browser: NSNetServiceBrowser? = null
    private val delegate = Delegate()

    // Services stay referenced while they resolve; NSNetService drops the request otherwise.
    private val pending = mutableMapOf<String, NSNetService>()
    private val resolved = linkedMapOf<String, DiscoveredHost>()

    fun start() {
        if (browser != null) return
        val b = NSNetServiceBrowser()
        b.delegate = delegate
        b.searchForServicesOfType(BONJOUR_TYPE_FQ, inDomain = "local.")
        browser = b
    }

    fun stop() {
        browser?.stop()
        browser = null
        pending.values.forEach { it.stop() }
        pending.clear()
        resolved.clear()
        onHosts(emptyList())
    }

    private fun found(service: NSNetService) {
        val name = service.name
        if (name in pending || name in resolved) return
        service.delegate = delegate
        pending[name] = service
        service.resolveWithTimeout(RESOLVE_TIMEOUT_SECONDS)
    }

    private fun removed(service: NSNetService) {
        pending.remove(service.name)?.stop()
        if (resolved.remove(service.name) != null) onHosts(resolved.values.toList())
    }

    private fun resolvedService(service: NSNetService) {
        val name = service.name
        pending.remove(name)
        val hostname = service.hostName ?: return
        if (service.port <= 0) return
        // The service name is chosen by the Agent's user, so it only labels the row; trust is pinned
        // to the identity the handshake proves, under this key.
        resolved[name] = DiscoveredHost("bonjour:$name", name, hostname.removeSuffix("."), service.port.toInt())
        onHosts(resolved.values.toList())
    }

    private inner class Delegate : NSObject(), NSNetServiceBrowserDelegateProtocol, NSNetServiceDelegateProtocol {
        @ObjCSignatureOverride
        override fun netServiceBrowser(browser: NSNetServiceBrowser, didFindService: NSNetService, moreComing: Boolean) {
            found(didFindService)
        }

        @ObjCSignatureOverride
        override fun netServiceBrowser(browser: NSNetServiceBrowser, didRemoveService: NSNetService, moreComing: Boolean) {
            removed(didRemoveService)
        }

        override fun netServiceDidResolveAddress(sender: NSNetService) {
            resolvedService(sender)
        }
    }
}
