package dev.pyrlyn.deskpair.desktop

import dev.pyrlyn.deskpair.files.FileTransfers
import dev.pyrlyn.deskpair.files.JdkHasher
import dev.pyrlyn.deskpair.files.PathFileSource
import dev.pyrlyn.deskpair.files.PathReceiveFolder
import dev.pyrlyn.deskpair.protocol.Message
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Window
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDropEvent
import java.io.File
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.isDirectory

public actual fun pickFiles(onPicked: (List<String>) -> Unit) {
    // The dialog is modal; showing it inside the click handler would freeze the button half drawn.
    EventQueue.invokeLater {
        val dialog = FileDialog(null as Frame?, "Send files", FileDialog.LOAD).apply { isMultipleMode = true }
        dialog.isVisible = true
        val files = dialog.files.map(File::getPath)
        dialog.dispose()
        if (files.isNotEmpty()) onPicked(files)
    }
}

/** Calls [onDrop] with files dropped on [window]. */
public fun acceptFileDrops(window: Window, onDrop: (List<String>) -> Unit) {
    window.dropTarget = DropTarget(window, object : DropTargetAdapter() {
        override fun drop(event: DropTargetDropEvent) {
            if (!event.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return event.rejectDrop()
            event.acceptDrop(DnDConstants.ACTION_COPY)
            val files = try {
                (event.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>()
            } catch (_: IOException) {
                emptyList()
            }
            event.dropComplete(files.isNotEmpty())
            if (files.isNotEmpty()) onDrop(files.map(File::getPath))
        }
    })
}

/** Received files land in a DeskPair folder inside the user's Downloads. */
public fun receiveDirectory(): Path = downloads.resolve("DeskPair")

// Linux names this folder in the user's language, so only the system can say where it is.
private val downloads: Path by lazy {
    val named = try {
        ProcessBuilder("xdg-user-dir", "DOWNLOAD").start().inputStream.bufferedReader().readText().trim()
    } catch (_: IOException) {
        ""
    }
    named.takeIf { it.isNotEmpty() }?.let(::Path)?.takeIf { it.isDirectory() } ?: Path(System.getProperty("user.home"), "Downloads")
}

/** A [FileTransfers] backed by the real disk, for one session. */
public fun diskTransfers(isClient: Boolean, send: (Message, ByteArray) -> Unit): FileTransfers =
    FileTransfers(isClient, send, PathReceiveFolder(receiveDirectory()), ::JdkHasher)

/** Offers each readable path; unreadable ones are skipped because there is nothing to send. */
public fun offerPaths(transfers: FileTransfers, paths: List<String>) {
    for (p in paths) PathFileSource.open(Path(p))?.let { transfers.offer(it) }
}
