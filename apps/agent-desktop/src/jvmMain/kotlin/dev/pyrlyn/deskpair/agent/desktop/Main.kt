package dev.pyrlyn.deskpair.agent.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.pyrlyn.deskpair.agent.AgentApp
import dev.pyrlyn.deskpair.agent.AgentController
import dev.pyrlyn.deskpair.desktop.FileActions
import dev.pyrlyn.deskpair.desktop.acceptFileDrops
import dev.pyrlyn.deskpair.desktop.diskTransfers
import dev.pyrlyn.deskpair.desktop.offerPaths
import dev.pyrlyn.deskpair.desktop.receiveDirectory
import dev.pyrlyn.deskpair.protocol.Bounds
import dev.pyrlyn.deskpair.transport.HostEndpoint
import dev.pyrlyn.deskpair.transport.TransportException
import dev.pyrlyn.deskpair.transport.TransportIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.time.TimeSource

fun main() {
    val platform = currentPlatform()
    val scope = MainScope()
    val started = TimeSource.Monotonic.markNow()
    val identity = TransportIdentity.loadOrCreate(dataDirectory().resolve("identity").toString(), computerName())
    val controller = AgentController(
        scope,
        identity.peer,
        clock = { started.elapsedNow().inWholeMilliseconds },
        platform,
        newTransfers = { send -> diskTransfers(isClient = false, send) },
    )
    val sharing = Sharing(scope, controller, HostEndpoint(identity))
    val files = object : FileActions {
        override fun send(paths: List<String>) = controller.sendFiles { offerPaths(it, paths) }
        override fun accept(id: Long) = controller.acceptFile(id)
        override fun decline(id: Long) = controller.declineFile(id)
        override fun cancel(id: Long) = controller.cancelFile(id)
    }
    application {
        Window(
            title = "DeskPair Agent",
            state = rememberWindowState(width = 720.dp, height = 720.dp),
            onCloseRequest = {
                // Ends the session properly: held keys go up and the Client learns that it is over.
                sharing.set(false)
                exitApplication()
            },
        ) {
            LaunchedEffect(window) { acceptFileDrops(window) { files.send(it) } }
            AgentApp(
                controller,
                identity.peer,
                permissions = null,
                files,
                receiveDirectory().toString(),
                onSharing = sharing::set,
                computer = "computer",
            )
        }
    }
}

/** Listens for clients while the switch is on. */
private class Sharing(
    private val scope: CoroutineScope,
    private val controller: AgentController,
    private val endpoint: HostEndpoint,
) {
    private var accepting = false

    fun set(enabled: Boolean) {
        try {
            endpoint.setAdvertising(enabled)
        } catch (e: TransportException) {
            // Another program holds the port. The switch stays off, which is the truth.
            System.err.println("DeskPair: cannot share: ${e.message}")
            return
        }
        controller.setSharing(enabled)
        if (!enabled || accepting) return
        accepting = true
        scope.launch(Dispatchers.Default) {
            while (isActive && endpoint.localPort() != null) {
                // A failed handshake (a stranger, a wrong key) only drops that connection.
                val link = try {
                    endpoint.acceptHandshake()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (link != null) withContext(Dispatchers.Main) { controller.attach(link.connection) }
            }
            withContext(Dispatchers.Main) { accepting = false }
        }
    }
}

private fun dataDirectory(): Path {
    val home = Path(System.getProperty("user.home"))
    System.getenv("APPDATA")?.let { return Path(it, "DeskPair Agent") }
    val data = System.getenv("XDG_DATA_HOME")?.takeIf(String::isNotEmpty)?.let(::Path) ?: home.resolve(".local/share")
    return data.resolve("deskpair-agent")
}

private fun computerName(): String {
    val name = System.getenv("COMPUTERNAME") ?: try {
        InetAddress.getLocalHost().hostName
    } catch (_: UnknownHostException) {
        null
    }
    return name.orEmpty().filterNot(Char::isISOControl).take(Bounds.MAX_DEVICE_NAME_CHARS).ifBlank { "This computer" }
}
