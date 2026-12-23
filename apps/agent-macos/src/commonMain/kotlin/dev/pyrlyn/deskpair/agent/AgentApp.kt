package dev.pyrlyn.deskpair.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pyrlyn.deskpair.desktop.FileActions
import dev.pyrlyn.deskpair.desktop.TransfersPanel
import dev.pyrlyn.deskpair.protocol.Capability
import dev.pyrlyn.deskpair.session.EndReason
import dev.pyrlyn.deskpair.session.HostState
import dev.pyrlyn.deskpair.session.Peer

/** Permission checks and prompts, which only the platform can do. */
public interface Permissions {
    public fun screenRecording(): Boolean
    public fun accessibility(): Boolean
    public fun requestScreenRecording()
    public fun requestAccessibility()
}

/**
 * [permissions] is null where the system has no such switches. [computer] names the machine this
 * Agent runs on; the other side is always a Mac, because only the macOS Client exists.
 */
@Composable
public fun AgentApp(
    controller: AgentController,
    self: Peer,
    permissions: Permissions?,
    files: FileActions,
    receivedInto: String,
    onSharing: (Boolean) -> Unit,
    computer: String = "Mac",
) {
    val ui by controller.ui.collectAsState()
    // Permission changes happen in System Settings, which sends no event; look again now and then.
    var recheck by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            recheck++
        }
    }
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.padding(24.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("DeskPair Agent", style = MaterialTheme.typography.headlineSmall)
                Text("This $computer: ${self.name} · identity ${self.shortCode}", style = MaterialTheme.typography.bodyMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Switch(checked = ui.sharing, onCheckedChange = onSharing)
                    Text(
                        if (ui.sharing) "Allowing connections from Macs on this local network" else "Not sharing; this $computer is invisible to DeskPair Client",
                    )
                }
                if (permissions != null) key(recheck) {
                    PermissionRow("Screen Recording", permissions.screenRecording(), "needed to show this screen", permissions::requestScreenRecording)
                    PermissionRow("Accessibility", permissions.accessibility(), "needed for remote mouse and keyboard", permissions::requestAccessibility)
                }
                HorizontalDivider()
                Session(ui, controller, files, receivedInto, computer)
            }
        }
    }
}

@Composable
private fun PermissionRow(name: String, granted: Boolean, why: String, request: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("$name: ${if (granted) "allowed" else "not allowed"} ($why)", style = MaterialTheme.typography.bodySmall)
        if (!granted) OutlinedButton(onClick = request) { Text("Open settings") }
    }
}

@Composable
private fun Session(ui: AgentUi, controller: AgentController, files: FileActions, receivedInto: String, computer: String) {
    when (val s = ui.host) {
        HostState.Off -> Text("Turn sharing on to let a Mac running DeskPair Client find this $computer.")
        HostState.Advertising -> Text("Waiting for a Mac to connect.")
        is HostState.AwaitingApproval -> {
            Text("${s.client.name} wants to connect", style = MaterialTheme.typography.titleMedium)
            Text("Its identity code is ${s.client.shortCode}. Check it on that Mac before you allow it.")
            Text("Allowing only opens the session. Nothing is shared until you turn it on below.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = controller::approve) { Text("Allow") }
                OutlinedButton(onClick = controller::deny) { Text("Decline") }
            }
        }
        is HostState.Active -> {
            Text("Connected to ${s.client.name} (${s.client.shortCode})", style = MaterialTheme.typography.titleMedium)
            for (c in Capability.entries) {
                val on = c in s.capabilities
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = on, onCheckedChange = { if (it) controller.grant(c) else controller.revoke(c) })
                    Text(label(c, computer) + if (c in s.requested && !on) " · requested" else "")
                }
            }
            ui.streaming?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = controller::endSession) { Text("End session") }
            HorizontalDivider()
            TransfersPanel(ui.transfers, files, Capability.FILES_TO_CLIENT in s.capabilities, receivedInto, s.client.name)
        }
        is HostState.Ended -> {
            Text(describe(s.reason), style = MaterialTheme.typography.titleMedium)
            Text(if (ui.sharing) "Still waiting for a Mac to connect." else "Sharing is off.")
        }
    }
}

private fun label(c: Capability, computer: String): String = when (c) {
    Capability.VIEW -> "Let them see this screen"
    Capability.CONTROL -> "Let them control the mouse and keyboard"
    Capability.FILES_TO_HOST -> "Let them send files to this $computer"
    Capability.FILES_TO_CLIENT -> "Allow sending files to them"
}

public fun describe(reason: EndReason): String = when (reason) {
    EndReason.Local -> "You ended the session."
    EndReason.PeerEnded -> "The other Mac ended the session."
    EndReason.Denied -> "You declined the request."
    EndReason.ApprovalExpired -> "The request expired before anyone answered it."
    EndReason.Busy -> "Another Mac tried to connect during the session."
    EndReason.Revoked -> "Access was revoked."
    EndReason.ConnectionLost -> "The connection was lost. Remote input was released."
    is EndReason.Incompatible -> "The other Mac runs an incompatible DeskPair version."
    is EndReason.IdentityChanged -> "The other Mac's identity changed."
    is EndReason.ProtocolError -> "The other Mac sent something unexpected, so the session was closed."
}
