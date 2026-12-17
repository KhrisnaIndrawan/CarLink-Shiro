package com.carlink.core.settings

import android.content.pm.PackageManager
import com.carlink.core.detect.InstalledApp
import com.carlink.core.settings.ZLinkControl.App
import com.carlink.core.settings.ZLinkControl.Result
import com.carlink.core.settings.ZLinkControl.State
import com.carlink.core.settings.ZLinkControl.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZLinkControlTest {
    private val original = App(Target.ZLINK, State.DEFAULT_ON, 27L, 30L, owner = true)
    private val disabled = original.copy(state = State.DISABLED_USER, restoreDefault = true)
    private val sent = mutableListOf<String>()
    private var records = 0

    private fun change(
        selected: App,
        after: App?,
        before: App? = selected,
        idle: () -> Boolean = { true },
        saved: Boolean = true,
    ): Result = ZLinkControl.applyChange(selected, idle,
        inspect = { if (sent.isEmpty()) before else after },
        remember = { records++; saved },
        send = { sent += it })

    @Test fun androidOverridesWinAndSystemDisabledStatesAreReadOnly() {
        assertEquals(State.DEFAULT_ON, ZLinkControl.stateOf(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, true))
        assertEquals(State.ENABLED, ZLinkControl.stateOf(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, false))
        assertEquals(State.DISABLED_USER, ZLinkControl.stateOf(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, true))
        for (state in listOf(
            ZLinkControl.stateOf(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, true),
            ZLinkControl.stateOf(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED, true),
            ZLinkControl.stateOf(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, false),
            ZLinkControl.stateOf(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, null),
            ZLinkControl.stateOf(999, true),
        )) {
            assertNull(original.copy(state = state).command)
        }
    }

    @Test fun onlyTwoExactTargetsAndOnlyTheOwner() {
        assertEquals(listOf("com.zjinnova.zlink", "com.zjinnova.zlink5"), Target.entries.map { it.packageName })
        for (app in listOf(original, disabled)) {
            assertEquals(Result.CHANGED, change(app.copy(owner = false), null))
        }
        assertEquals(0, records)
        assertTrue(sent.isEmpty())
    }

    @Test fun disableAndRestoreTheManifestDefaultWithoutClearingDataOrKillingOtherProcesses() {
        assertEquals(Result.APPLIED, change(original, disabled))
        assertEquals(listOf("pm disable-user --user 0 com.zjinnova.zlink"), sent)
        sent.clear()
        assertEquals(Result.APPLIED, change(disabled, original))
        assertEquals(listOf("pm default-state --user 0 com.zjinnova.zlink"), sent)
        assertEquals(1, records)
    }

    @Test fun zLink5RetainsAnExplicitEnableOverride() {
        val on = original.copy(target = Target.ZLINK5, state = State.ENABLED)
        val off = on.copy(state = State.DISABLED_USER)
        assertEquals(Result.APPLIED, change(on, off))
        assertEquals(listOf("pm disable-user --user 0 com.zjinnova.zlink5"), sent)
        sent.clear()
        assertEquals(Result.APPLIED, change(off, on))
        assertEquals(listOf("pm enable --user 0 com.zjinnova.zlink5"), sent)
    }

    @Test fun noWriteAfterRemovalReinstallUpdateOrStateChangeDuringApproval() {
        for (other in listOf(null, original.copy(installed = 28), original.copy(updated = 31), disabled)) {
            assertEquals(Result.CHANGED, change(original, disabled, before = other))
        }
        assertTrue(sent.isEmpty())
        assertEquals(0, records)
    }

    @Test fun busyOrCancelledEvenAtTheLastCheck() {
        assertEquals(Result.BUSY, change(original, disabled, idle = { false }))
        assertEquals(0, records)
        assertEquals(Result.BUSY, change(original, disabled, idle = { records == 0 }))
        assertEquals(1, records)
        assertTrue(sent.isEmpty())
    }

    @Test fun failedRollbackRecordPreventsDisable() {
        assertEquals(Result.FAILED, change(original, disabled, saved = false))
        assertTrue(sent.isEmpty())
    }

    @Test fun refreshBluetoothAfterManualChangesButIgnoreUnknownStatesAndSimilarNames() {
        val on = InstalledApp(Target.ZLINK.packageName, "6.2.0", 600200, true)
        val off = on.copy(enabled = false)
        assertTrue(ZLinkControl.routingChanged(listOf(on), listOf(disabled)))
        assertTrue(ZLinkControl.routingChanged(listOf(off), listOf(original)))
        assertTrue(ZLinkControl.routingChanged(listOf(on), emptyList()))
        assertTrue(ZLinkControl.routingChanged(emptyList(), listOf(original.copy(target = Target.ZLINK5))))
        assertFalse(ZLinkControl.routingChanged(listOf(on), listOf(original)))
        assertFalse(ZLinkControl.routingChanged(listOf(off), listOf(disabled)))
        assertFalse(ZLinkControl.routingChanged(listOf(on), listOf(original.copy(state = State.UNKNOWN))))
        assertFalse(ZLinkControl.routingChanged(listOf(on.copy(packageName = "local.fixture.zlinkmonitor")), emptyList()))
    }

    @Test fun onlyTheExpectedAndroidReadbackConfirmsSuccess() {
        for (after in listOf(original, original.copy(state = State.UNKNOWN), original.copy(state = State.INACTIVE))) {
            sent.clear()
            assertEquals(Result.FAILED, change(original, after))
            assertEquals(1, sent.size)
        }
        sent.clear()
        assertEquals(Result.FAILED, change(disabled, original.copy(state = State.ENABLED)))
        for (after in listOf(null, disabled.copy(installed = 32), disabled.copy(updated = 35), disabled.copy(target = Target.ZLINK5))) {
            sent.clear()
            assertEquals(Result.CHANGED, change(original, after))
        }
    }
}
