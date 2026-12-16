@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pyrlyn.deskpair.agent

import platform.AppKit.NSApplication
import platform.AppKit.NSWorkspace
import platform.AppKit.NSWorkspaceOpenConfiguration
import platform.ApplicationServices.AXIsProcessTrusted
import platform.ApplicationServices.AXIsProcessTrustedWithOptions
import platform.ApplicationServices.kAXTrustedCheckOptionPrompt
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGPreflightScreenCaptureAccess
import platform.CoreGraphics.CGRequestScreenCaptureAccess
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlinx.cinterop.ptr

/**
 * Permission checks through the Kotlin/Native platform bindings, which Natigen macOS also reuses
 * for these frameworks rather than generating its own.
 */
internal class MacPermissions(supportDirectory: String) : Permissions {
    private val confirmedFile = "$supportDirectory/permissions-confirmed"
    private val requested = mutableSetOf<Permission>()

    override fun granted(p: Permission): Boolean? = when (p) {
        Permission.ACCESSIBILITY -> AXIsProcessTrusted()
        Permission.SCREEN_RECORDING -> CGPreflightScreenCaptureAccess()
        // macOS has no public call that reports Local Network access.
        Permission.LOCAL_NETWORK -> null
    }

    override fun openSettings(p: Permission) {
        // Requesting once is how macOS learns the app asks; on macOS 27 the Accessibility list still needs "+".
        if (requested.add(p)) {
            when (p) {
                Permission.ACCESSIBILITY -> promptAccessibility()
                Permission.SCREEN_RECORDING -> CGRequestScreenCaptureAccess()
                Permission.LOCAL_NETWORK -> Unit
            }
        }
        val anchor = when (p) {
            Permission.ACCESSIBILITY -> "Privacy_Accessibility"
            Permission.SCREEN_RECORDING -> "Privacy_ScreenCapture"
            Permission.LOCAL_NETWORK -> "Privacy_LocalNetwork"
        }
        NSURL.URLWithString("x-apple.systempreferences:com.apple.preference.security?$anchor")
            ?.let { NSWorkspace.sharedWorkspace.openURL(it) }
    }

    override fun revealApp() {
        NSWorkspace.sharedWorkspace.activateFileViewerSelectingURLs(listOf(NSBundle.mainBundle.bundleURL))
    }

    override fun relaunch(onFailed: () -> Unit) {
        val config = NSWorkspaceOpenConfiguration.configuration().apply { createsNewApplicationInstance = true }
        NSWorkspace.sharedWorkspace.openApplicationAtURL(NSBundle.mainBundle.bundleURL, config) { app, _ ->
            dispatch_async(dispatch_get_main_queue()) {
                // Quit only once the new instance is up, so a failed launch leaves this one usable.
                if (app != null) NSApplication.sharedApplication.terminate(null) else onFailed()
            }
        }
    }

    override fun confirmed(): Set<Permission> {
        if (!NSFileManager.defaultManager.fileExistsAtPath(confirmedFile)) return emptySet()
        val text = NSString.stringWithContentsOfFile(confirmedFile, NSUTF8StringEncoding, null) ?: return emptySet()
        // The file is ours, but a stray line must not stop the Agent from starting.
        return text.lines().mapNotNull { line -> Permission.entries.firstOrNull { it.name == line.trim() } }.toSet()
    }

    override fun confirm(p: Permission) {
        val all = confirmed() + p
        @Suppress("CAST_NEVER_SUCCEEDS")
        (all.joinToString("\n") { it.name } as NSString).writeToFile(confirmedFile, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    }

    private fun promptAccessibility() {
        val options = CFDictionaryCreateMutable(null, 1, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionarySetValue(options, kAXTrustedCheckOptionPrompt, kCFBooleanTrue)
        AXIsProcessTrustedWithOptions(options)
        CFRelease(options)
    }
}
