package dev.pyrlyn.deskpair.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pyrlyn.deskpair.files.Direction
import dev.pyrlyn.deskpair.files.Stage
import dev.pyrlyn.deskpair.files.Transfer
import dev.pyrlyn.deskpair.protocol.FileOutcome

/** What the two apps share about files: the actions and where received files go. */
public interface FileActions {
    public fun send(paths: List<String>)
    public fun accept(id: Long)
    public fun decline(id: Long)
    public fun cancel(id: Long)
}

/** Plain-language outcome; the receiver's reason is shown as is, never as a generic failure. */
public fun describe(outcome: FileOutcome): String = when (outcome) {
    FileOutcome.COMPLETED -> "Done"
    FileOutcome.DECLINED -> "Declined by the other computer"
    FileOutcome.CANCELLED -> "Cancelled"
    FileOutcome.NAME_CONFLICT -> "A file with this name already exists there; rename it and send again"
    FileOutcome.INSUFFICIENT_SPACE -> "Not enough free space on the receiving computer"
    FileOutcome.INVALID_NAME -> "The file name is not allowed"
    FileOutcome.TOO_LARGE -> "The file is too large"
    FileOutcome.HASH_MISMATCH -> "The file arrived damaged and was discarded"
    FileOutcome.FAILED -> "Failed; nothing was saved"
}

/**
 * Transfers in both directions, with the recipient prompt for incoming files. [receivedInto]
 * tells the user where accepted files land.
 */
@Composable
public fun TransfersPanel(
    transfers: List<Transfer>,
    actions: FileActions,
    canSend: Boolean,
    receivedInto: String,
    peerName: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Files", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { pickFiles(actions::send) }, enabled = canSend) { Text("Send files…") }
        }
        Text(
            if (canSend) "Or drop files on this window to send them to $peerName." else "Sending files to $peerName is not allowed right now.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Files you accept are saved in $receivedInto.", style = MaterialTheme.typography.bodySmall)
        for (t in transfers.asReversed()) TransferRow(t, actions, peerName)
    }
}

@Composable
private fun TransferRow(t: Transfer, actions: FileActions, peerName: String) {
    Column(Modifier.fillMaxWidth()) {
        val arrow = if (t.direction == Direction.OUTGOING) "→ $peerName" else "← $peerName"
        Text("${t.name} · ${size(t.size)} · $arrow", style = MaterialTheme.typography.bodyMedium)
        when (t.stage) {
            Stage.WAITING_FOR_YOU -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$peerName wants to send you this file.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { actions.accept(t.id) }) { Text("Accept") }
                TextButton(onClick = { actions.decline(t.id) }) { Text("Decline") }
            }
            Stage.WAITING_FOR_PEER -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Waiting for $peerName to accept", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { actions.cancel(t.id) }) { Text("Cancel") }
            }
            Stage.MOVING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(
                    progress = { if (t.size == 0L) 1f else t.moved.toFloat() / t.size },
                    modifier = Modifier.weight(1f),
                )
                Text("${size(t.moved)} of ${size(t.size)}", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { actions.cancel(t.id) }) { Text("Cancel") }
            }
            Stage.DONE -> Text("Done", style = MaterialTheme.typography.bodySmall)
            Stage.FAILED -> Text(
                describe(t.outcome ?: FileOutcome.FAILED),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

private fun size(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "${(bytes * 10 / (1L shl 30)) / 10.0} GB"
    bytes >= 1L shl 20 -> "${(bytes * 10 / (1L shl 20)) / 10.0} MB"
    bytes >= 1L shl 10 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

/** Opens the system file picker; provided by the platform source set. */
public expect fun pickFiles(onPicked: (List<String>) -> Unit)
