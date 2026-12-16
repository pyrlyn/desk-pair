package dev.pyrlyn.deskpair.client

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.session.ClientState
import dev.pyrlyn.deskpair.session.EndReason
import dev.pyrlyn.deskpair.session.Peer
import dev.pyrlyn.deskpair.session.StreamView

@Composable
public fun App(controller: ClientController) {
    val ui by controller.ui.collectAsState()
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when (val s = ui.session) {
                    null -> HostList(ui.hosts, controller::connect)
                    is ClientState.Idle, is ClientState.Connecting -> Waiting(
                        title = "Connecting to ${(s as? ClientState.Connecting)?.target?.displayName.orEmpty()}…",
                        body = "Setting up an encrypted link.",
                        onCancel = controller::disconnect,
                    )
                    is ClientState.AwaitingApproval -> Approval(s, onCancel = controller::disconnect)
                    is ClientState.Active -> ActiveSession(s, ui.requested, controller)
                    is ClientState.Ended -> Ended(s, controller)
                }
            }
        }
    }
}

@Composable
private fun HostList(hosts: List<HostEntry>, onConnect: (HostEntry) -> Unit) {
    Text("Hosts", style = MaterialTheme.typography.headlineSmall)
    Text(
        "Simulated hosts stay on this Mac. Bonjour hosts and the manual row use the encrypted transport when you connect.",
        style = MaterialTheme.typography.bodyMedium,
    )
    if (hosts.isEmpty()) {
        Text("No hosts found. Make sure DeskPair Agent is sharing on the other Mac.")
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
            "First connection to this Mac. Check that the host shows the same identity code before it approves."
        } else {
            "Paired before: the identity matches the earlier pairing."
        },
    )
    Spinner("Someone at ${s.host.name} has to approve this request.")
    OutlinedButton(onClick = onCancel) { Text("Cancel") }
}

@Composable
private fun ColumnScope.ActiveSession(s: ClientState.Active, requested: Set<Capability>, controller: ClientController) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Identity(s.host) }
        OutlinedButton(onClick = controller::disconnect) { Text("Disconnect") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(modeLabel(s), fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        CapabilityButton("Request view", Capability.VIEW, s, requested, controller)
        CapabilityButton("Request control", Capability.CONTROL, s, requested, controller)
    }
    Viewport(s)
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
    s.canControl -> "Control granted · input forwarding is not built yet"
    s.canView -> "View only: input is not sent"
    else -> "Connected: nothing granted yet"
}

@Composable
private fun ColumnScope.Viewport(s: ClientState.Active) {
    val display = s.displays.firstOrNull()
    if (!s.canView || display == null) {
        Text("No screen shared.")
        return
    }
    Text("${display.name} · ${display.widthPoints}×${display.heightPoints} pt")
    // The frame keeps the host display's aspect ratio; letterboxing fills the rest.
    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .aspectRatio(display.widthPoints.toFloat() / display.heightPoints)
                .background(Color(0xFF1E1E1E))
                .border(1.dp, Color.Gray),
            contentAlignment = Alignment.Center,
        ) {
            Text(streamLabel(s.stream), color = Color.White)
        }
    }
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
