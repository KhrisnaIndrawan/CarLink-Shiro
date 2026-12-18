package com.carlink.core.connection

import com.shilapi.xcertplay.media.HostAudio
import com.shilapi.xcertplay.orchestration.WirelessStartupTimeline.Phase

/**
 * One connection request, including its automatic retries. The manager and CarPlay adapter
 * write on main, music counters arrive from a renderer, and the report reads on a worker.
 * Keep only numbers in memory. No dependency on how much of a long drive is still in the log.
 */
class ProjectionMetrics internal constructor(
    private val number: Int,
    private val clock: () -> Long,
) {
    data class Snapshot(
        val number: Int,
        val connectedMs: Long?,
        val firstFrameMs: Long?,
        val startupRetries: Int,
        val drops: Int,
        val reconnects: Int,
        val music: Music?,
        val hotspot: Hotspot?,
        val outputSample: OutputSample? = null,
    )

    data class Music(
        val underruns: Long = 0, val lateDrops: Long = 0, val maxGapMs: Long = 0, val rebuffers: Long = 0,
        val writeErrors: Long = 0, val maxWriteMs: Long = 0, val decoderDrops: Long = 0,
    ) {
        internal fun including(window: HostAudio.MediaWindow) = Music(
            underruns + window.underruns, lateDrops + window.lateDrops, maxOf(maxGapMs, window.maxGapMs),
            rebuffers + window.rebuffers, writeErrors + window.writeErrors, maxOf(maxWriteMs, window.maxWriteMs),
            decoderDrops + window.decoderDrops,
        )
    }

    /** End of the most recent window with output trouble, not the time of an audible glitch. */
    data class OutputSample(val endMs: Long, val music: Music)

    /** Offsets from the request for the latest car hotspot bring-up. Missing observations stay unknown. */
    data class Hotspot(
        val wifiConfigMs: Long? = null, val startSessionMs: Long? = null,
        val peerMs: Long? = null, val tcpMs: Long? = null,
    )

    private val started = clock()
    private var attempted = false
    private var since: Long? = null
    private var accumulated = 0L
    private var firstFrame: Long? = null
    private var startupRetries = 0
    private var drops = 0
    private var reconnects = 0
    private var music: Music? = null
    private var outputSample: OutputSample? = null
    private var hotspot: Hotspot? = null

    @Synchronized internal fun beginAttempt() {
        if (attempted && firstFrame == null) startupRetries++
        attempted = true
        hotspot = null
    }

    @Synchronized internal fun engineRetry() {
        if (firstFrame == null) startupRetries++
    }

    @Synchronized internal fun connected(now: Long) {
        if (since != null) return
        if (firstFrame == null) firstFrame = (now - started).coerceAtLeast(0)
        if (reconnects < drops) reconnects++
        since = now
    }

    @Synchronized internal fun endSegment(dropped: Boolean) {
        val from = since ?: return
        accumulated += (clock() - from).coerceAtLeast(0)
        since = null
        if (dropped) drops++
    }

    @Synchronized internal fun hotspotPhase(phase: Phase) {
        val elapsed = (clock() - started).coerceAtLeast(0)
        val previous = hotspot ?: Hotspot()
        hotspot = when (phase) {
            Phase.CONTROLLER_START, Phase.BRING_UP -> null
            Phase.WIFI_CONFIG -> previous.copy(wifiConfigMs = previous.wifiConfigMs ?: elapsed)
            Phase.START_SESSION -> previous.copy(startSessionMs = previous.startSessionMs ?: elapsed)
            Phase.PEER_ASSOCIATED, Phase.PEER_MDNS -> previous.copy(peerMs = previous.peerMs ?: elapsed)
            Phase.TCP_ACCEPTED -> previous.copy(tcpMs = previous.tcpMs ?: elapsed)
            else -> return
        }
    }

    @Synchronized internal fun mediaWindow(window: HostAudio.MediaWindow) {
        music = (music ?: Music()).including(window)
        // The longest gap of a drive may just be a pause. Keep the gap and write time from the
        // same sample as the last output problem, even when many hours of healthy audio follow.
        if (window.underruns > 0 || window.rebuffers > 0 || window.writeErrors > 0) {
            outputSample = OutputSample((clock() - started).coerceAtLeast(0), Music().including(window))
        }
    }

    @Synchronized fun snapshot(): Snapshot {
        val active = since?.let { (clock() - it).coerceAtLeast(0) } ?: 0L
        return Snapshot(number, firstFrame?.let { accumulated + active }, firstFrame, startupRetries,
            drops, reconnects, music, hotspot, outputSample)
    }
}
