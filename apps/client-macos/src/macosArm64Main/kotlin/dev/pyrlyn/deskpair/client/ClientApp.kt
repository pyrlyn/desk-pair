@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.client

import deskpair.client.media.DPKeyboard
import dev.pyrlyn.deskpair.desktop.FileActions
import dev.pyrlyn.deskpair.desktop.diskTransfers
import dev.pyrlyn.deskpair.desktop.offerPaths
import dev.pyrlyn.deskpair.desktop.receiveDirectory
import dev.pyrlyn.deskpair.transport.ClientEndpoint
import dev.pyrlyn.deskpair.transport.DEFAULT_LISTEN_PORT
import dev.pyrlyn.deskpair.transport.DiscoveredHost
import dev.pyrlyn.deskpair.transport.FileTrustStore
import dev.pyrlyn.deskpair.transport.HostDiscovery
import dev.pyrlyn.deskpair.transport.ManualTarget
import dev.pyrlyn.deskpair.transport.TransportIdentity
import dev.pyrlyn.deskpair.transport.discoveredTarget
import kotlinx.coroutines.CoroutineScope
import platform.Foundation.NSFileManager
import platform.Foundation.NSHost
import platform.posix.getenv
import kotlinx.cinterop.toKString

/** The running Client: its controller and what the screens need from this Mac. */
public class ClientRuntime(public val controller: ClientController, public val deps: ClientDeps)

public fun startClient(scope: CoroutineScope, clock: () -> Long): ClientRuntime {
    val support = appSupportDir()
    val deviceName = NSHost.currentHost().localizedName ?: "This Mac"
    val identity = TransportIdentity.loadOrCreate("$support/identity", deviceName)
    val trust = FileTrustStore("$support/trust.tsv")
    val sim = SimulatedHost(scope, clock, identity.peer.id)
    val transport = ClientEndpoint(identity)
    val video = VideoView()
    var discovered = emptyList<DiscoveredHost>()
    fun merge(): List<HostEntry> = discovered.map { host ->
        HostEntry(discoveredTarget(host), "Found on the local network") {
            transport.connectDiscovered(host).connection
        }
    } + sim.entries()
    val controller = ClientController(
        scope, identity.peer, trust, clock, merge(),
        onVideo = video::onFrame,
        onStreamReset = video::reset,
        newTransfers = { send -> diskTransfers(isClient = true, send) },
    )
    HostDiscovery { hosts ->
        discovered = hosts
        controller.updateHosts(merge())
    }.start()

    val input = InputForwarder(controller, clock)
    DPKeyboard.installHandler { keyCode, pressed, flags -> input.key(keyCode.toInt(), pressed, flags.toLong()) }
    DPKeyboard.onResignActive { input.leave() }

    val files = object : FileActions {
        override fun send(paths: List<String>) = controller.sendFiles { offerPaths(it, paths) }
        override fun accept(id: Long) = controller.acceptFile(id)
        override fun decline(id: Long) = controller.declineFile(id)
        override fun cancel(id: Long) = controller.cancelFile(id)
    }
    val connectAddress = { text: String ->
        manualTarget(text)?.let { target ->
            controller.connect(
                HostEntry(target.toHostTarget(target.hostname), "Typed address") {
                    transport.connectManual(target).connection
                },
            )
        }
        Unit
    }
    return ClientRuntime(controller, ClientDeps(video.picture, input, files, receiveDirectory(), connectAddress))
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