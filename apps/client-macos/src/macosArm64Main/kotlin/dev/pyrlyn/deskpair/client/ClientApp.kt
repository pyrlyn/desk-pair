@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.client

import dev.pyrlyn.deskpair.transport.ClientEndpoint
import dev.pyrlyn.deskpair.transport.DEFAULT_LISTEN_PORT
import dev.pyrlyn.deskpair.transport.DiscoveredHost
import dev.pyrlyn.deskpair.transport.FileTrustStore
import dev.pyrlyn.deskpair.transport.HostDiscovery
import dev.pyrlyn.deskpair.transport.ManualTarget
import dev.pyrlyn.deskpair.transport.TransportIdentity
import dev.pyrlyn.deskpair.transport.discoveredTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import platform.Foundation.NSFileManager
import platform.Foundation.NSHost
import platform.posix.getenv
import kotlinx.cinterop.toKString

public fun startClient(scope: CoroutineScope, clock: () -> Long): ClientController {
    val support = appSupportDir()
    val deviceName = NSHost.currentHost().localizedName ?: "This Mac"
    val identity = TransportIdentity.loadOrCreate("$support/identity", deviceName)
    val trust = FileTrustStore("$support/trust.tsv")
    val sim = SimulatedHost(scope, clock, identity.peer.id)
    val transport = ClientEndpoint(identity)
    var simulated = sim.entries()
    var discovered = emptyList<DiscoveredHost>()
    fun merge(): List<HostEntry> {
        val net = discovered.map { host ->
            val target = discoveredTarget(host)
            HostEntry(target, "Bonjour on the local network") {
                transport.connectDiscovered(host).connection
            }
        }
        return net + simulated
    }
    val controller = ClientController(scope, identity.peer, trust, clock, merge())
    val discovery = HostDiscovery { hosts ->
        discovered = hosts
        controller.updateHosts(merge())
    }
    discovery.start()
    scope.launch {
        // Optional loopback row for a local Agent test harness on this Mac.
        val loopback = HostEntry(
            dev.pyrlyn.deskpair.session.HostTarget(
                "manual:127.0.0.1:$DEFAULT_LISTEN_PORT",
                "Local Agent (127.0.0.1)",
            ),
            "Manual · same Mac only",
        ) {
            transport.connectManual(ManualTarget("127.0.0.1", DEFAULT_LISTEN_PORT)).connection
        }
        controller.updateHosts(listOf(loopback) + merge())
    }
    return controller
}

private fun appSupportDir(): String {
    val home = getenv("HOME")?.toKString() ?: "/tmp"
    val dir = "$home/Library/Application Support/DeskPair Client"
    val fm = NSFileManager.defaultManager
    if (!fm.fileExistsAtPath(dir)) {
        fm.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
    }
    return dir
}