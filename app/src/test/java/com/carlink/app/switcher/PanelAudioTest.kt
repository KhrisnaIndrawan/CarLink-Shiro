package com.carlink.app.switcher

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import com.carlink.core.core.Engine
import com.carlink.core.settings.CarBrand
import com.carlink.core.settings.CarBrandStore
import com.carlink.core.settings.UnifiedSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PanelAudioTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val audio get() = app.getSystemService(AudioManager::class.java)!!
    private val music = AudioManager.STREAM_MUSIC
    private val call = AudioManager.STREAM_VOICE_CALL

    @Test fun mediaUsesTheRealRangeAndClampsBothEnds() {
        shadowOf(audio).setStreamMinVolume(2)
        shadowOf(audio).setStreamMaxVolume(12)
        audio.setStreamVolume(music, 6, 0)
        val volume = PanelAudio.read(app)!!
        assertEquals(40, volume.percent)
        assertEquals(12, PanelAudio.set(app, volume, 99)!!.index)
        assertEquals(2, PanelAudio.set(app, volume, -10)!!.index)
        assertEquals(2, audio.getStreamVolume(music))
    }

    @Test @Config(sdk = [28, 35]) fun aGestureCannotLeakFromMediaToACallOrBack() {
        audio.setStreamVolume(music, 3, 0)
        audio.setStreamVolume(call, 2, 0)
        val media = PanelAudio.read(app)!!
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        val voice = PanelAudio.set(app, media, 5)!!
        assertTrue(voice.call)
        assertEquals(2, audio.getStreamVolume(call))
        assertFalse(PanelAudio.toggleMute(app, media)!!.muted)
        assertFalse(PanelAudio.toggleMute(app, voice)!!.muted)
        assertEquals(4, PanelAudio.set(app, voice, 4)!!.index)
        assertEquals(4, audio.getStreamVolume(call))
        audio.mode = AudioManager.MODE_IN_CALL
        assertTrue(PanelAudio.read(app)!!.call)
        audio.mode = AudioManager.MODE_NORMAL
        assertEquals(3, PanelAudio.set(app, voice, 7)!!.index)
        assertEquals(3, audio.getStreamVolume(music))
    }

    @Test fun staleMuteTapDoesNotReverseAnExternalChange() {
        audio.setStreamVolume(music, 5, 0)
        val before = PanelAudio.read(app)!!
        val muted = PanelAudio.toggleMute(app, before)!!
        assertTrue(muted.muted)
        assertEquals(0, muted.percent)
        assertTrue(PanelAudio.toggleMute(app, before)!!.muted)
        assertFalse(PanelAudio.toggleMute(app, muted)!!.muted)
    }

    @Test fun noSliderWithoutAnAdjustableRange() {
        shadowOf(audio).setStreamMinVolume(4)
        shadowOf(audio).setStreamMaxVolume(4)
        assertNull(PanelAudio.read(app))
    }

    @Test fun anUnavailableMixerDoesNotCloseThePanel() {
        val denied = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any? {
                if (name == Context.AUDIO_SERVICE) throw SecurityException("unavailable mixer")
                return super.getSystemService(name)
            }
        }
        val shown = PanelAudio.read(app)!!
        assertNull(PanelAudio.read(denied))
        assertNull(PanelAudio.set(denied, shown, 4))
        assertNull(PanelAudio.toggleMute(denied, shown))
    }

    @Test @Config(sdk = [25]) fun androidSevenHasNoMinimumVolumeApi() {
        val volume = PanelAudio.read(app)!!
        assertEquals(0, volume.min)
        assertEquals(100, PanelAudio.set(app, volume, volume.max)!!.percent)
    }

    @Test fun savingARouteKeepsOtherPreferences() {
        val store = UnifiedSettingsStore(app)
        store.save(store.load().copy(rightHandDrive = true, resumeMusic = false))
        val original = store.load()
        PanelAudio.saveRoute(app, true)
        assertEquals(original.copy(soundThroughCarBluetooth = true), UnifiedSettingsStore(app).load())
        PanelAudio.saveRoute(app, false)
        assertEquals(original, store.load())
    }

    @Test fun onlyAndroidAutoOnAnActualDiLinkWithTheBydProfileForcesBluetooth() {
        val brands = CarBrandStore(app)
        brands.set(CarBrand.BYD)
        assertFalse(PanelAudio.routeIsFixed(Engine.ANDROID_AUTO, app))
        ShadowBuild.setFingerprint("BYD-AUTO/test")
        assertTrue(PanelAudio.routeIsFixed(Engine.ANDROID_AUTO, app))
        assertFalse(PanelAudio.routeIsFixed(Engine.CARPLAY, app))
        brands.set(CarBrand.OTHER)
        assertFalse(PanelAudio.routeIsFixed(Engine.ANDROID_AUTO, app))
    }
}
