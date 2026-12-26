package dev.pyrlyn.deskpair.agent

import dev.pyrlyn.deskpair.agent.Permission.ACCESSIBILITY
import dev.pyrlyn.deskpair.agent.Permission.LOCAL_NETWORK
import dev.pyrlyn.deskpair.agent.Permission.SCREEN_RECORDING
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PermissionGuideTest {
    private fun snapshot(accessibility: Boolean, screen: Boolean): PermissionSnapshot =
        mapOf(ACCESSIBILITY to accessibility, SCREEN_RECORDING to screen, LOCAL_NETWORK to null)

    @Test
    fun firstLaunchStartsAtAccessibility() {
        val guide = PermissionGuide(snapshot(false, false), emptySet())
        val step = guide.step.value!!
        assertEquals(ACCESSIBILITY, step.permission)
        assertEquals(1, step.number)
        assertEquals(3, step.total)
        assertFalse(step.settingsOpened)
    }

    @Test
    fun grantingMovesOnByItself() {
        val guide = PermissionGuide(snapshot(false, false), emptySet())
        guide.update(snapshot(true, false))
        assertEquals(SCREEN_RECORDING, guide.step.value!!.permission)
        guide.update(snapshot(true, true))
        assertEquals(LOCAL_NETWORK, guide.step.value!!.permission)
    }

    @Test
    fun localNetworkNeedsTheConfirmationMacOsCannotGive() {
        val guide = PermissionGuide(snapshot(true, true), emptySet())
        assertEquals(LOCAL_NETWORK, guide.step.value!!.permission)
        guide.confirm(LOCAL_NETWORK)
        assertNull(guide.step.value)
    }

    @Test
    fun nothingToDoShowsNothing() {
        val guide = PermissionGuide(snapshot(true, true), setOf(LOCAL_NETWORK))
        assertNull(guide.step.value)
    }

    @Test
    fun aGrantedStepIsSkippedEvenOutOfOrder() {
        val guide = PermissionGuide(snapshot(false, true), setOf(LOCAL_NETWORK))
        assertEquals(ACCESSIBILITY, guide.step.value!!.permission)
        guide.update(snapshot(true, true))
        assertNull(guide.step.value)
    }

    @Test
    fun relaunchIsSuggestedOnlyForScreenRecordingAfterItsPaneWasOpened() {
        val guide = PermissionGuide(snapshot(false, false), setOf(LOCAL_NETWORK))
        guide.opened(ACCESSIBILITY)
        assertTrue(guide.step.value!!.settingsOpened)
        assertFalse(guide.step.value!!.suggestRelaunch)
        guide.update(snapshot(true, false))
        assertFalse(guide.step.value!!.suggestRelaunch)
        guide.opened(SCREEN_RECORDING)
        assertTrue(guide.step.value!!.suggestRelaunch)
    }

    @Test
    fun notNowHidesUntilAPermissionTurnsOff() {
        val guide = PermissionGuide(snapshot(true, false), setOf(LOCAL_NETWORK))
        guide.later()
        assertNull(guide.step.value)
        guide.update(snapshot(true, false))
        assertNull(guide.step.value, "an unchanged snapshot keeps it hidden")
        guide.update(snapshot(false, false))
        assertEquals(ACCESSIBILITY, guide.step.value!!.permission)
    }

    @Test
    fun revokingAfterEverythingWasDoneShowsThatStepAgain() {
        val guide = PermissionGuide(snapshot(true, true), setOf(LOCAL_NETWORK))
        assertNull(guide.step.value)
        guide.update(snapshot(true, false))
        assertEquals(SCREEN_RECORDING, guide.step.value!!.permission)
    }

    @Test
    fun showBringsBackAHiddenGuide() {
        val guide = PermissionGuide(snapshot(false, false), emptySet())
        guide.later()
        guide.show()
        assertEquals(ACCESSIBILITY, guide.step.value!!.permission)
    }
}
