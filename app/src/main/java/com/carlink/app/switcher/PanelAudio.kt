package com.carlink.app.switcher

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.carlink.core.core.Engine
import com.carlink.core.settings.CarBrandStore
import com.carlink.core.settings.UnifiedSettingsStore
import com.carlink.core.settings.VehicleProfile
import kotlin.math.roundToInt

/** Android's actual range can start above zero, especially for a call. */
data class PanelVolume(val call: Boolean, val index: Int, val min: Int, val max: Int, val muted: Boolean) {
    val percent: Int
        get() = if (muted || max <= min) 0 else ((index - min) * 100f / (max - min)).roundToInt().coerceIn(0, 100)
}

/** Local Android volume changes now. The engines read the saved music route on their next start. */
internal object PanelAudio {
    fun routeIsFixed(engine: Engine, context: Context): Boolean =
        engine == Engine.ANDROID_AUTO && CarBrandStore(context).profile() == VehicleProfile.BYD_DILINK &&
            VehicleProfile.detect(context) == VehicleProfile.BYD_DILINK

    fun saveRoute(context: Context, bluetooth: Boolean) {
        val store = UnifiedSettingsStore(context)
        store.save(store.load().copy(soundThroughCarBluetooth = bluetooth))
    }

    fun read(context: Context): PanelVolume? = access(context) { _, _, current -> current }

    fun set(context: Context, shown: PanelVolume, index: Int): PanelVolume? = access(context) { audio, stream, current ->
        // Never apply a half-finished media gesture to a call that just started, or vice versa.
        if (current.call != shown.call) return@access current
        val target = index.coerceIn(current.min, current.max)
        if (target == current.index && !current.muted) return@access current
        // Do not briefly unmute at the previous level. Read back what the firmware accepted.
        audio.setStreamVolume(stream, target, 0)
        snapshot(audio, stream)
    }

    fun toggleMute(context: Context, shown: PanelVolume): PanelVolume? = access(context) { audio, stream, current ->
        if (current.call || shown.call || current.muted != shown.muted) return@access current
        audio.adjustStreamVolume(stream, if (current.muted) AudioManager.ADJUST_UNMUTE else AudioManager.ADJUST_MUTE, 0)
        snapshot(audio, stream)
    }

    private inline fun access(
        context: Context, action: (AudioManager, Int, PanelVolume) -> PanelVolume?,
    ): PanelVolume? {
        return try {
            val audio = context.getSystemService(AudioManager::class.java) ?: return null
            if (audio.isVolumeFixed) return null
            val stream = when (audio.mode) {
                AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION -> AudioManager.STREAM_VOICE_CALL
                else -> AudioManager.STREAM_MUSIC
            }
            action(audio, stream, snapshot(audio, stream) ?: return null)
        } catch (e: RuntimeException) {
            // Some stereos expose AudioManager but deny changes or lack a working audio service.
            Log.w("CarLink-Switcher", "Volume unavailable (${e.javaClass.simpleName})")
            null
        }
    }

    private fun snapshot(audio: AudioManager, stream: Int): PanelVolume? {
        val min = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(stream) else 0
        val max = audio.getStreamMaxVolume(stream)
        if (max <= min) return null
        return PanelVolume(stream == AudioManager.STREAM_VOICE_CALL, audio.getStreamVolume(stream).coerceIn(min, max),
            min, max, audio.isStreamMute(stream))
    }
}
