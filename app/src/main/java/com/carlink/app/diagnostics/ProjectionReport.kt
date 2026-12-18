package com.carlink.app.diagnostics

import com.carlink.app.diagnostics.GitHubIssueReport.Session
import com.carlink.core.settings.WirelessPath
import kotlin.math.roundToInt

/** Only allowlisted counters go into a reviewed issue. The full report and phone QR share one snapshot. */
internal fun Session.projectionDigest(): String? {
    val stats = metrics ?: return null
    return buildList {
        stats.connectedMs?.let { add("up=${it / 1000}s") }
        stats.firstFrameMs?.let {
            add("firstFrame=${it}ms")
            add("drops=${stats.drops}")
            add("reconnects=${stats.reconnects}")
        }
        add("startRetries=${stats.startupRetries}")
        stats.music?.let {
            add("underruns=${it.underruns}")
            add("lateDrops=${it.lateDrops}")
            add("maxGap=${it.maxGapMs}ms")
            add("rebuffers=${it.rebuffers}")
            if (it.writeErrors > 0) add("writeErrors=${it.writeErrors}")
            if (it.decoderDrops > 0) add("decoderDrops=${it.decoderDrops}")
        }
        history?.let { h ->
            add("ok=${h.successes}/${h.attempts}")
            h.medianTimeToPictureMillis?.let { add("median=${it}ms") }
        }
        hotspotTimes()?.let { add(it) }
        stats.outputSample?.let {
            add("sampleEnd=${it.endMs / 1000}s")
            add("sampleGap=${it.music.maxGapMs}ms")
            add("sampleWrite=${it.music.maxWriteMs}ms")
        }
    }.joinToString(" ")
}

internal fun Session.projectionDetails(): List<String> = buildList {
    val stats = metrics ?: return@buildList
    stats.connectedMs?.let {
        add("Connected for ${it / 60_000} min ${it / 1000 % 60} s · first picture ${stats.firstFrameMs} ms" +
            " · drops ${stats.drops} · reconnects ${stats.reconnects}")
    }
    add("Retries before first picture ${stats.startupRetries}")
    stats.music?.let {
        add("Music · underruns ${it.underruns} · late packets dropped ${it.lateDrops}" +
            " · longest packet gap ${it.maxGapMs} ms · rebuffers ${it.rebuffers}")
        add("Output · longest write ${it.maxWriteMs} ms · write errors ${it.writeErrors} · decoder drops ${it.decoderDrops}")
    }
    history?.takeIf { it.attempts > 0 }?.let { h ->
        val rate = (100.0 * h.successes / h.attempts).roundToInt()
        add("History on this connection · ${h.successes}/${h.attempts} attempts reached a picture ($rate%)" +
            (h.medianTimeToPictureMillis?.let { " · median time to picture $it ms" } ?: ""))
    }
    hotspotTimes()?.let { add("Latest hotspot attempt · offsets from session start · $it") }
    stats.outputSample?.let {
        val w = it.music
        add("Last sample with output trouble ended ${it.endMs / 1000} s after request" +
            " · underruns ${w.underruns} · rebuffers ${w.rebuffers} · write errors ${w.writeErrors}" +
            " · late drops ${w.lateDrops} · longest gap ${w.maxGapMs} ms · longest write ${w.maxWriteMs} ms")
    }
}

private fun Session.hotspotTimes(): String? {
    if (path != WirelessPath.CAR_HOTSPOT) return null
    val h = metrics?.hotspot ?: return null
    return listOfNotNull(
        h.wifiConfigMs?.let { "wifiConfig=${it}ms" },
        h.startSessionMs?.let { "startSession=${it}ms" },
        h.peerMs?.let { "peer=${it}ms" },
        h.tcpMs?.let { "tcp=${it}ms" },
    ).joinToString(" ").ifEmpty { null }
}
