package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.airplay.AudioCodecKind
import com.shilapi.xcertplay.airplay.AudioFormat
import com.shilapi.xcertplay.airplay.AudioStreamId
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** CarLink: exercise the same renderer and forced end-of-stream flush as the playback diagnostics. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class HostAudioWindowTest {
    private val type = Class.forName("com.shilapi.xcertplay.media.AudioRenderer")
    private fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }
    private fun renderer(sink: AndroidMediaSink, audioType: String): Any = AndroidMediaSink::class.java
        .getDeclaredMethod("audioRenderer", AudioStreamId::class.java, AudioFormat::class.java)
        .apply { isAccessible = true }
        .invoke(sink, AudioStreamId(100, audioType), AudioFormat(AudioCodecKind.LPCM, 48_000, 2, 100, audioType))!!

    private fun flush(renderer: Any) {
        type.getDeclaredMethod("logStatsIfDue", Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            .invoke(renderer, true)
    }

    @Test fun onlyMusicGoesToTheOriginalSinkAndCumulativeTotalsAreNotCountedTwice() {
        val windows = mutableListOf<HostAudio.MediaWindow>()
        val reports = mutableListOf<String>()
        val next = mutableListOf<HostAudio.MediaWindow>()
        HostAudio.onMediaWindow = { windows += it }
        val sink = AndroidMediaSink(onAudioDiagnostic = { reports += it })
        try {
            HostAudio.onMediaWindow = { next += it }
            flush(renderer(sink, "telephony"))
            flush(renderer(sink, "navigation"))
            assertTrue(windows.isEmpty())
            val media = renderer(sink, "media")
            (field("packetsLateDropped").get(media) as AtomicInteger).set(3)
            (field("maxArrivalGapMs").get(media) as AtomicLong).set(170)
            field("rebufferCount").setInt(media, 2)
            field("inputDropped").setInt(media, 1)
            field("writeErrorsThisWindow").setInt(media, 1)
            field("maxWriteMs").setLong(media, 25)
            flush(media)
            assertTrue(reports.any { "lateDropped=3" in it && "maxGapMs=170" in it && "rebuffers=2" in it })
            field("rebufferCount").setInt(media, 3)
            flush(media)
            assertEquals(listOf(
                HostAudio.MediaWindow(0, 3, 170, 2, 1, 25, 1),
                HostAudio.MediaWindow(0, 0, 0, 1, 0, 0, 0),
            ), windows)
            assertTrue(next.isEmpty())
        } finally {
            HostAudio.onMediaWindow = null
            sink.close()
        }
    }

    @Test fun aFailingObserverCannotBreakTheStatsFlush() {
        val reports = mutableListOf<String>()
        HostAudio.onMediaWindow = { error("observer unavailable") }
        val sink = AndroidMediaSink(onAudioDiagnostic = { reports += it })
        try {
            val media = renderer(sink, "media")
            field("writeErrorsThisWindow").setInt(media, 1)
            flush(media)
            flush(media)
            assertTrue(reports.last().contains("writeErrors=0"))
        } finally {
            HostAudio.onMediaWindow = null
            sink.close()
        }
    }
}
