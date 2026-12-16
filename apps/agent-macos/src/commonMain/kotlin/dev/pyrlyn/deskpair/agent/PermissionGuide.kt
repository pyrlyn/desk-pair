package dev.pyrlyn.deskpair.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The privacy permissions the Agent needs, in the order the guide asks for them. */
public enum class Permission { ACCESSIBILITY, SCREEN_RECORDING, LOCAL_NETWORK }

/** What macOS reports for each permission; null where it offers no way to tell. */
public typealias PermissionSnapshot = Map<Permission, Boolean?>

public data class GuideStep(
    val permission: Permission,
    val number: Int,
    val total: Int,
    val settingsOpened: Boolean,
    /** macOS applies Screen Recording to a running app only after it restarts. */
    val suggestRelaunch: Boolean,
)

/**
 * Picks the permission step to show. It makes no platform calls, so the window feeds it a
 * fresh snapshot now and then: System Settings sends no event when a permission changes.
 */
public class PermissionGuide(initial: PermissionSnapshot, confirmed: Set<Permission>) {
    private var granted = initial
    private val confirmed = confirmed.toMutableSet()
    private val opened = mutableSetOf<Permission>()
    private var hidden = false
    private val _step = MutableStateFlow(current())
    public val step: StateFlow<GuideStep?> = _step.asStateFlow()

    /** A step is done when its permission is on, or, where macOS cannot tell, once the person confirmed it. */
    public fun isDone(p: Permission): Boolean = granted[p] ?: (p in confirmed)

    public fun update(now: PermissionSnapshot) {
        // A permission turned off can stop a session, so it overrides an earlier "Not now".
        if (Permission.entries.any { granted[it] == true && now[it] == false }) hidden = false
        granted = now
        publish()
    }

    public fun opened(p: Permission) {
        opened += p
        publish()
    }

    public fun confirm(p: Permission) {
        confirmed += p
        publish()
    }

    public fun later() {
        hidden = true
        publish()
    }

    public fun show() {
        hidden = false
        publish()
    }

    private fun publish() {
        _step.value = current()
    }

    private fun current(): GuideStep? {
        if (hidden) return null
        val all = Permission.entries
        val p = all.firstOrNull { !isDone(it) } ?: return null
        return GuideStep(
            permission = p,
            number = all.indexOf(p) + 1,
            total = all.size,
            settingsOpened = p in opened,
            suggestRelaunch = p == Permission.SCREEN_RECORDING && p in opened,
        )
    }
}
