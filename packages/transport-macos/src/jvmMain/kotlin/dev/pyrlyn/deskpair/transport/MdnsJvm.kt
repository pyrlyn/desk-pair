package dev.pyrlyn.deskpair.transport

import dev.pyrlyn.deskpair.session.Peer
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener
import kotlin.concurrent.thread

private const val SERVICE_TYPE = "$BONJOUR_SERVICE_TYPE.local."

/**
 * One responder per address: JmDNS binds to a single interface, and its default is the address of
 * the host name, which many Linux systems map to loopback. IPv4 only, like the Client's lookup.
 */
private fun openResponders(hostName: String): List<JmDNS> =
    NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.isUp && !it.isLoopback && it.supportsMulticast() }
        .flatMap { it.inetAddresses.asSequence() }
        .filterIsInstance<Inet4Address>()
        .mapNotNull { address: InetAddress ->
            try { JmDNS.create(address, hostName) } catch (_: IOException) { null }
        }
        .toList()

/** Publishes the Agent until [close]. Joining the network takes seconds, so it runs on its own thread. */
internal class MdnsAdvertisement(self: Peer, port: Int) : AutoCloseable {
    private val responders = mutableListOf<JmDNS>()
    private var closed = false

    init {
        thread(name = "deskpair-mdns", isDaemon = true) {
            // A name of our own, so the record never fights with the system's own mDNS responder.
            val opened = openResponders("deskpair-${self.id.fingerprint.take(12)}")
            synchronized(responders) { if (!closed) responders += opened }
            if (responders.isEmpty()) System.err.println("DeskPair: no network to publish on; connect by address")
            for (r in responders.toList()) {
                val info = ServiceInfo.create(SERVICE_TYPE, self.name, port, 0, 0, mapOf(TXT_VERSION_KEY to "$TRANSPORT_HANDSHAKE_VERSION"))
                try {
                    r.registerService(info)
                } catch (e: IOException) {
                    System.err.println("DeskPair: publish failed on ${r.inetAddress}: ${e.message}")
                } catch (_: IllegalStateException) {
                    // Sharing was turned off while the service was being announced.
                }
            }
            if (synchronized(responders) { closed }) opened.forEach { it.close() }
        }
    }

    override fun close() {
        val open = synchronized(responders) {
            closed = true
            responders.toList().also { responders.clear() }
        }
        // close() says goodbye to the network and waits for it; the caller is the UI thread.
        thread(name = "deskpair-mdns-close") { open.forEach { it.close() } }
    }
}

public actual class HostDiscovery actual constructor(private val onHosts: (List<DiscoveredHost>) -> Unit) {
    private var responders: List<JmDNS> = emptyList()
    private val hosts = linkedMapOf<String, DiscoveredHost>()

    private val listener = object : ServiceListener {
        override fun serviceAdded(event: ServiceEvent) = event.dns.requestServiceInfo(event.type, event.name)

        override fun serviceRemoved(event: ServiceEvent) = change { remove(event.name) }

        override fun serviceResolved(event: ServiceEvent) {
            val address = event.info.inet4Addresses.firstOrNull()?.hostAddress ?: return
            change { put(event.name, DiscoveredHost("bonjour:${event.name}", event.name, address, event.info.port)) }
        }
    }

    public actual fun start() {
        if (responders.isNotEmpty()) return
        responders = openResponders("deskpair-client").onEach { it.addServiceListener(SERVICE_TYPE, listener) }
    }

    public actual fun stop() {
        responders.forEach { it.close() }
        responders = emptyList()
        change { clear() }
    }

    private fun change(edit: MutableMap<String, DiscoveredHost>.() -> Unit) {
        onHosts(synchronized(hosts) { hosts.edit(); hosts.values.toList() })
    }
}
