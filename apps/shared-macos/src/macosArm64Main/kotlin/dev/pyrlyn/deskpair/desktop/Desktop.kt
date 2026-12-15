@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.desktop

import deskpair.desktop.objc.DPDesktop
import dev.pyrlyn.deskpair.files.CommonCryptoHasher
import dev.pyrlyn.deskpair.files.DirectoryReceiveFolder
import dev.pyrlyn.deskpair.files.FileTransfers
import dev.pyrlyn.deskpair.files.PosixFileSource
import dev.pyrlyn.deskpair.protocol.Message

public actual fun pickFiles(onPicked: (List<String>) -> Unit) {
    DPDesktop.chooseFiles { paths -> onPicked(paths.orEmpty().filterIsInstance<String>()) }
}

/** Calls [onDrop] with files dropped on the window titled [title]; false if it is not open yet. */
public fun acceptFileDrops(title: String, onDrop: (List<String>) -> Unit): Boolean =
    DPDesktop.acceptDropsOnWindowTitled(title) { paths -> onDrop(paths.orEmpty().filterIsInstance<String>()) }

/** Received files land in a DeskPair folder inside the user's Downloads. */
public fun receiveDirectory(): String = DPDesktop.downloadsDirectory() + "/DeskPair"

/** A [FileTransfers] backed by the real disk, for one session. */
public fun diskTransfers(isClient: Boolean, send: (Message, ByteArray) -> Unit): FileTransfers =
    FileTransfers(isClient, send, DirectoryReceiveFolder(receiveDirectory()), ::CommonCryptoHasher)

/** Offers each readable path; unreadable ones are skipped because there is nothing to send. */
public fun offerPaths(transfers: FileTransfers, paths: List<String>) {
    for (p in paths) PosixFileSource.open(p)?.let { transfers.offer(it) }
}
