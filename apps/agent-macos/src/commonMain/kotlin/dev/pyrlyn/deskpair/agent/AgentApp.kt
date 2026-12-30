package dev.pyrlyn.deskpair.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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

/** Permission checks and System Settings, which only the platform can reach. */
public interface Permissions {
    /** Null where macOS offers no way to tell, as for Local Network. */
    public fun granted(p: Permission): Boolean?
    /** Asks macOS once for the permission, then opens its exact System Settings pane. */
    public fun openSettings(p: Permission)
    public fun revealApp()
    /** Starts a new instance and quits this one; [onFailed] runs when the new one does not start. */
    public fun relaunch(onFailed: () -> Unit)
    /** Steps the person confirmed because macOS cannot report them, kept across launches. */
    public fun confirmed(): Set<Permission>
    public fun confirm(p: Permission)
}

public fun Permissions.snapshot(): PermissionSnapshot = Permission.entries.associateWith { granted(it) }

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
                if (permissions != null) {
                    PermissionSetup(permissions, sessionOpen = ui.host is HostState.AwaitingApproval || ui.host is HostState.Active)
                }
                HorizontalDivider()
                Session(ui, controller, files, receivedInto, computer)
            }
        }
    }
}

@Composable
private fun PermissionSetup(permissions: Permissions, sessionOpen: Boolean) {
    val guide = remember { PermissionGuide(permissions.snapshot(), permissions.confirmed()) }
    val step by guide.step.collectAsState()
    var granted by remember { mutableStateOf(permissions.snapshot()) }
    // Permission changes happen in System Settings, which sends no event; look again every second.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            granted = permissions.snapshot()
            guide.update(granted)
        }
    }
    step?.let { GuideCard(it, sessionOpen, permissions, guide) }
    for (p in Permission.entries) {
        PermissionRow(p, granted[p], guide.isDone(p), showSetUp = step == null, onSetUp = guide::show)
    }
}

@Composable
private fun PermissionRow(p: Permission, granted: Boolean?, done: Boolean, showSetUp: Boolean, onSetUp: () -> Unit) {
    val state = when (granted) {
        true -> "allowed"
        false -> "not allowed"
        null -> if (done) "confirmed" else "not confirmed"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("${guideText(p).name}: $state (${guideText(p).short})", style = MaterialTheme.typography.bodySmall)
        if (!done && showSetUp) OutlinedButton(onClick = onSetUp) { Text("Set up") }
    }
}

/** One step of the permissions guide; the platform does the opening, the guide the deciding. */
@Composable
private fun GuideCard(step: GuideStep, sessionOpen: Boolean, permissions: Permissions, guide: PermissionGuide) {
    val p = step.permission
    val text = guideText(p)
    var relaunchFailed by remember(p) { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Set up DeskPair Agent · Step ${step.number} of ${step.total}", style = MaterialTheme.typography.labelMedium)
            Text(text.title, style = MaterialTheme.typography.titleMedium)
            Text(text.why)
            Text(text.todo, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { guide.opened(p); permissions.openSettings(p) }) { Text("Open System Settings") }
                if (p == Permission.LOCAL_NETWORK) {
                    OutlinedButton(onClick = { permissions.confirm(p); guide.confirm(p) }) { Text("Done") }
                } else {
                    OutlinedButton(onClick = permissions::revealApp) { Text("Show DeskPair Agent in Finder") }
                }
                TextButton(onClick = guide::later) { Text("Not now") }
            }
            if (step.suggestRelaunch) {
                Text(
                    "Turned it on? macOS applies it after DeskPair Agent restarts." +
                        if (sessionOpen) " Relaunching ends the current session." else "",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = { relaunchFailed = false; permissions.relaunch { relaunchFailed = true } }) { Text("Relaunch DeskPair Agent") }
                if (relaunchFailed) {
                    Text("DeskPair Agent could not start again. Quit it and open it yourself.", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

private class GuideText(val name: String, val short: String, val title: String, val why: String, val todo: String)

private fun guideText(p: Permission): GuideText = when (p) {
    Permission.ACCESSIBILITY -> GuideText(
        name = "Accessibility",
        short = "needed for remote mouse and keyboard",
        title = "Allow remote mouse and keyboard",
        why = "DeskPair Agent moves the pointer and types only for a Mac you let control this one, and only while " +
            "\"Let them control the mouse and keyboard\" is ticked.",
        todo = "In System Settings, turn on DeskPair Agent. If it is not listed, click + and choose it. " +
            "On macOS 27 this list is called System & App Protection Override.",
    )
    Permission.SCREEN_RECORDING -> GuideText(
        name = "Screen Recording",
        short = "needed to show this screen",
        title = "Allow showing this screen",
        why = "DeskPair Agent sends a picture of this screen only to a Mac you let see it, and only while " +
            "\"Let them see this screen\" is ticked.",
        todo = "Under Screen & System Audio Recording, turn on DeskPair Agent. If it is not listed, click + and choose it.",
    )
    Permission.LOCAL_NETWORK -> GuideText(
        name = "Local Network",
        short = "needed so Macs nearby can find this one",
        title = "Allow the local network",
        why = "Macs nearby find DeskPair Agent and connect to it over the local network. " +
            "macOS asks the first time you turn sharing on; choose Allow.",
        todo = "macOS does not tell apps whether this is allowed. If DeskPair Client cannot find this Mac, turn on DeskPair Agent here.",
    )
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
