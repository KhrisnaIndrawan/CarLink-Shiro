package com.shilapi.xcertplay.network

import android.os.Build
import java.io.IOException

// CarLink: a completed entry on the stereo's own Pie AP is a hint of IPv4 traffic.
// It may be stale or another client. Never identify a phone or drive a retry from it.
internal class HotspotNeighbor private constructor(
    private val iface: String,
    private val read: (String, Int) -> String,
) {
    private var state: String? = null

    fun sample(): String {
        state?.takeUnless { it == "empty" }?.let { return it }
        val result = try {
            val lines = read("/proc/net/arp", 16 * 1024).lineSequence().iterator()
            if (!lines.hasNext() || !lines.next().trimEnd().endsWith("Device")) throw IOException()
            val present = lines.asSequence().any { line ->
                val fields = line.trim().split(SPACE)
                fields.size == 6 && fields.last() == iface &&
                    ((fields[2].removePrefix("0x").toIntOrNull(16) ?: 0) and 2) != 0
            }
            when {
                !present -> "empty"
                state == null -> "initial"
                else -> "later"
            }
        } catch (_: IOException) {
            "unavailable"
        } catch (_: SecurityException) {
            "unavailable"
        }
        state = result
        return result
    }

    companion object {
        private val SPACE = Regex("\\s+")

        fun forInterface(
            sdk: Int, name: String, companion: Boolean,
            read: (String, Int) -> String = ::readBoundedDiagnosticFile,
        ): HotspotNeighbor? =
            if (sdk == Build.VERSION_CODES.P && LegacyHotspotRadio.dedicatedAp(name, companion))
                HotspotNeighbor(name, read) else null
    }
}
