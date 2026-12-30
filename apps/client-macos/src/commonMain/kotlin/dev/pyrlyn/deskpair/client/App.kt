package dev.pyrlyn.deskpair.client

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.pyrlyn.deskpair.desktop.FileActions
import dev.pyrlyn.deskpair.desktop.TransfersPanel
import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.protocol.DisplayInfo
import dev.pyrlyn.deskpair.protocol.MouseButton
import dev.pyrlyn.deskpair.session.ClientState
import dev.pyrlyn.deskpair.session.EndReason
import dev.pyrlyn.deskpair.session.Peer
import dev.pyrlyn.deskpair.session.StreamView
import kotlinx.coroutines.flow.StateFlow

/** Everything the screens need from the platform: decoded video, input routing and files. */
public class ClientDeps(
    public val picture: StateFlow<ImageBitmap?>,
    public val input: InputForwarder,
    public val files: FileActions,
    public val receivedInto: String,
    /** Connects to "host" or "host:port" typed by the user. */
    public val connectAddress: (String) -> Unit,
)

@Composable
public fun App(controller: ClientController, deps: ClientDeps) {
    val ui by controller.ui.collectAsState()
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when (val s = ui.session) {
                    null -> HostList(ui.hosts, controller::connect, deps.connectAddress)
                    is ClientState.Idle, is ClientState.Connecting -> Waiting(
                        title = "Connecting to ${(s as? ClientState.Connecting)?.target?.displayName.orEmpty()}…",
                        body = "Setting up an encrypted link.",
                        onCancel = controller::disconnect,
                    )
                    is ClientState.AwaitingApproval -> Approval(s, onCancel = controller::disconnect)
                    is ClientState.Active -> ActiveSession(s, ui, controller, deps)
                    is ClientState.Ended -> Ended(s, controller)
                }
            }
        }
    }
}

@Composable
private fun HostList(hosts: List<HostEntry>, onConnect: (HostEntry) -> Unit, onAddress: (String) -> Unit) {
    Text("Hosts", style = MaterialTheme.typography.headlineSmall)
    Text(
        "Computers sharing with DeskPair Agent on this network appear here. Simulated hosts stay on this Mac.",
        style = MaterialTheme.typography.bodyMedium,
    )
    var address by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            address,
            onValueChange = { address = it.trim() },
            label = { Text("Address, if the computer is not listed") },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = { onAddress(address) }, enabled = address.isNotEmpty()) { Text("Connect") }
    }
    if (hosts.isEmpty()) {
        Text("No hosts found. Make sure DeskPair Agent is sharing on the other computer.")
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(hosts) { host ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(host.target.displayName, fontWeight = FontWeight.SemiBold)
                        host.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    Button(onClick = { onConnect(host) }) { Text("Connect") }
                }
            }
        }
    }
}

@Composable
private fun Waiting(title: String, body: String, onCancel: () -> Unit) {
    Text(title, style = MaterialTheme.typography.headlineSmall)
    Spinner(body)
    OutlinedButton(onClick = onCancel) { Text("Cancel") }
}

@Composable
private fun Spinner(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator()
        Text(text)
    }
}

@Composable
private fun Identity(host: Peer) {
    Text(host.name, style = MaterialTheme.typography.titleMedium)
    Text("Identity code  ${host.shortCode}", fontFamily = FontFamily.Monospace)
}

@Composable
private fun Approval(s: ClientState.AwaitingApproval, onCancel: () -> Unit) {
    Text("Waiting for approval", style = MaterialTheme.typography.headlineSmall)
    Identity(s.host)
    Text(
        if (s.firstPairing) {
            "First connection to this computer. Check that the host shows the same identity code before it approves."
        } else {
            "Paired before: the identity matches the earlier pairing."
        },
    )
    Spinner("Someone at ${s.host.name} has to approve this request.")
    OutlinedButton(onClick = onCancel) { Text("Cancel") }
}

@Composable
private fun ColumnScope.ActiveSession(s: ClientState.Active, ui: ClientUi, controller: ClientController, deps: ClientDeps) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Identity(s.host) }
        OutlinedButton(onClick = controller::disconnect) { Text("Disconnect") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        // The label takes what the buttons leave: measured first, it would squeeze them to zero
        // width, and their text, wrapped a letter per line, would push the picture off the window.
        Text(modeLabel(s), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        CapabilityButton("Request view", Capability.VIEW, s, ui.requested, controller)
        CapabilityButton("Request control", Capability.CONTROL, s, ui.requested, controller)
        CapabilityButton("Allow sending files", Capability.FILES_TO_HOST, s, ui.requested, controller)
        CapabilityButton("Allow receiving files", Capability.FILES_TO_CLIENT, s, ui.requested, controller)
    }
    Viewport(s, deps)
    // Capped and scrolled on its own: an unbounded list of transfers would take the picture's height.
    Box(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
        TransfersPanel(
            transfers = ui.transfers,
            actions = deps.files,
            canSend = Capability.FILES_TO_HOST in s.capabilities,
            receivedInto = deps.receivedInto,
            peerName = s.host.name,
        )
    }
}

@Composable
private fun CapabilityButton(
    label: String,
    capability: Capability,
    s: ClientState.Active,
    requested: Set<Capability>,
    controller: ClientController,
) {
    when {
        capability in s.capabilities -> Unit
        capability in requested -> Text("$label: waiting for the host")
        else -> OutlinedButton(onClick = { controller.request(capability) }) { Text(label) }
    }
}

/** Text for the session's current rights; control is never implied by viewing. */
public fun modeLabel(s: ClientState.Active): String = when {
    s.canControl -> "Control: move the pointer onto the screen to use the remote computer; move it off the edge to come back"
    s.canView -> "View only: input is not sent"
    else -> "Connected: nothing granted yet"
}

@Composable
private fun ColumnScope.Viewport(s: ClientState.Active, deps: ClientDeps) {
    val live = s.stream as? StreamView.Live
    val display = s.displays.firstOrNull { it.id == (live?.displayId ?: (s.stream as? StreamView.Paused)?.displayId) }
        ?: s.displays.firstOrNull()
    if (!s.canView || display == null) {
        Text("No screen shared.")
        return
    }
    val picture by deps.picture.collectAsState()
    Text("${display.name} · ${display.widthPoints}×${display.heightPoints} pt")
    // The frame keeps the host display's aspect ratio; letterboxing fills the rest.
    // Clipped so that a window too short for the picture never draws it over the controls.
    Box(Modifier.fillMaxWidth().weight(1f).clipToBounds(), contentAlignment = Alignment.Center) {
        var size by remember { mutableStateOf(IntSize.Zero) }
        Box(
            Modifier
                .aspectRatio(display.widthPoints.toFloat() / display.heightPoints)
                .background(Color(0xFF1E1E1E))
                .border(1.dp, Color.Gray)
                .onSizeChanged { size = it }
                .remoteInput(display, { size }, deps.input),
            contentAlignment = Alignment.Center,
        ) {
            val shown = picture
            if (live != null && shown != null) {
                Image(shown, contentDescription = "Screen of ${s.host.name}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            } else {
                Text(streamLabel(s.stream), color = Color.White)
            }
        }
    }
}

/** Maps pointer events over the picture to display points and hands them to [input]. */
private fun Modifier.remoteInput(display: DisplayInfo, size: () -> IntSize, input: InputForwarder): Modifier =
    pointerInput(display.id) {
        var buttons = setOf<MouseButton>()
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull() ?: continue
                val box = size()
                if (box.width <= 0 || box.height <= 0) continue
                val x = (change.position.x / box.width * display.widthPoints).toDouble()
                val y = (change.position.y / box.height * display.heightPoints).toDouble()
                val inside = x >= 0 && y >= 0 && x <= display.widthPoints && y <= display.heightPoints
                when (event.type) {
                    PointerEventType.Exit -> { input.leave(); buttons = emptySet() }
                    PointerEventType.Enter -> if (inside) input.enter(display.id, x, y)
                    PointerEventType.Move -> when {
                        !inside -> { input.leave(); buttons = emptySet() }
                        !input.forwarding -> input.enter(display.id, x, y)
                        else -> input.move(display.id, x, y)
                    }
                    PointerEventType.Press, PointerEventType.Release -> {
                        if (inside && !input.forwarding) input.enter(display.id, x, y)
                        val now = pressed(event.buttons)
                        for (b in now - buttons) input.button(display.id, x, y, b, true)
                        for (b in buttons - now) input.button(display.id, x, y, b, false)
                        buttons = now
                    }
                    // Compose on native macOS hands over the system's own deltas, up and left positive, as the protocol wants.
                    PointerEventType.Scroll -> input.scroll(change.scrollDelta.x.toDouble(), change.scrollDelta.y.toDouble(), precise = false)
                }
                if (input.forwarding) event.changes.forEach { it.consume() }
            }
        }
    }

private fun pressed(b: PointerButtons): Set<MouseButton> = buildSet {
    if (b.isPrimaryPressed) add(MouseButton.LEFT)
    if (b.isSecondaryPressed) add(MouseButton.RIGHT)
    if (b.isTertiaryPressed) add(MouseButton.MIDDLE)
}

/** The viewport never claims to be live unless the host said the stream is live. */
public fun streamLabel(stream: StreamView): String = when (stream) {
    is StreamView.Live -> "Live"
    is StreamView.Paused -> "Paused${stream.reason?.let { " (${it.name.lowercase().replace('_', ' ')})" }.orEmpty()} · not live"
    StreamView.None -> "No video yet · not live"
}

@Composable
private fun Ended(s: ClientState.Ended, controller: ClientController) {
    Text("Session ended", style = MaterialTheme.typography.headlineSmall)
    s.host?.let { Identity(it) }
    Text(ClientController.describe(s.reason))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = controller::dismiss) { Text("Back to hosts") }
        if (s.reason is EndReason.IdentityChanged) {
            OutlinedButton(onClick = controller::forgetPairing) { Text("Forget old pairing") }
        }
    }
}
