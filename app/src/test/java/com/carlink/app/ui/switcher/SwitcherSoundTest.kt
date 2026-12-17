package com.carlink.app.ui.switcher

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.carlink.app.switcher.PanelVolume
import com.carlink.app.ui.theme.CarLinkTheme
import com.carlink.app.ui.theme.ThemeMode
import com.carlink.app.ui.theme.UiProfile
import com.carlink.core.core.Engine
import com.carlink.core.core.LinkStage
import com.carlink.core.core.LinkState
import com.carlink.core.core.PhoneKind
import com.carlink.core.core.Transport
import com.carlink.core.detect.PairedPhone
import com.carlink.core.settings.WirelessPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1024dp-h600dp-land-mdpi")
class SwitcherSoundTest {
    @get:Rule val rule = createComposeRule()

    private val media = PanelVolume(call = false, index = 4, min = 0, max = 10, muted = false)
    private val panel = mutableStateOf(SwitcherUi(
        link = LinkState(LinkStage.CONNECTED, Engine.CARPLAY, phoneName = "Test iPhone", step = 4, stepCount = 4,
            transport = Transport.WIRELESS, path = WirelessPath.WIFI_DIRECT),
        volume = media, outsideTemp = "27°C",
    ))

    private fun show(profile: UiProfile = UiProfile.CAR) {
        val actions = object : SwitcherActions {
            override fun showPage(page: SwitcherPage) { panel.value = panel.value.copy(page = page) }
            override fun setVolume(shown: PanelVolume, index: Int) { panel.value = panel.value.copy(volume = shown.copy(index = index)) }
            override fun toggleMute(shown: PanelVolume) { panel.value = panel.value.copy(volume = shown.copy(muted = !shown.muted)) }
            override fun setSoundThroughCarBluetooth(on: Boolean) { panel.value = panel.value.copy(soundThroughCarBluetooth = on) }
            override fun retry() = error("a sound change must not reconnect")
            override fun disconnect() = error("a sound change must not end projection")
        }
        rule.setContent {
            CarLinkTheme(profile = profile, themeMode = ThemeMode.DARK) { SwitcherPanel(panel.value, actions) }
        }
    }

    @Test fun volumeAndMuteAreReachableBesideTheSessionControls() {
        panel.value = panel.value.copy(otherPhones = listOf(PairedPhone("AA:BB:CC:DD:EE:01", "Android", PhoneKind.ANDROID, false)))
        show()
        rule.onNodeWithContentDescription("Media volume").performSemanticsAction(SemanticsActions.SetProgress) { it(8f) }
        rule.onNodeWithText("80%").assertIsDisplayed()
        rule.onNodeWithContentDescription("Mute media").performClick()
        rule.onNodeWithText("Muted").assertIsDisplayed()
        rule.onNodeWithContentDescription("Unmute media").performClick()
        rule.onNodeWithText("27°C").assertIsDisplayed()
        rule.onNodeWithText("Disconnect").assertIsDisplayed().performClick()
        assertEquals(SwitcherPage.CONFIRM_DISCONNECT, panel.value.page)
    }

    @Test @Config(qualifiers = "w400dp-h860dp-port-xxhdpi")
    fun routeForNextConnectionAndBackOnPhone() {
        show(UiProfile.HANDHELD)
        rule.onNodeWithText("Sound").performClick()
        rule.onNodeWithText("Applies at next connection").assertIsDisplayed()
        rule.onNodeWithText("Car’s Bluetooth").performClick()
        assertTrue(panel.value.soundThroughCarBluetooth == true)
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(SwitcherPage.MAIN, panel.value.page)
        assertEquals(LinkStage.CONNECTED, panel.value.link.stage)
    }

    @Test fun callVolumeHasNoMediaMuteButton() {
        panel.value = panel.value.copy(volume = media.copy(call = true, min = 1), page = SwitcherPage.SOUND)
        show()
        rule.onNodeWithContentDescription("Mute media").assertDoesNotExist()
        rule.onNodeWithText("Call volume").assertIsDisplayed()
        rule.onNodeWithText("33%").assertIsDisplayed()
    }

    @Test fun fixedVolumeAndForcedRouteDoNotOfferNonworkingControls() {
        panel.value = panel.value.copy(volume = null, soundThroughCarBluetooth = null)
        show()
        rule.onNodeWithText("Sound").performClick()
        rule.onNodeWithContentDescription("Media volume").assertDoesNotExist()
        rule.onNodeWithText("Through CarLink").assertDoesNotExist()
        rule.onNodeWithText("Use your stereo’s volume controls.").assertIsDisplayed()
    }
}
