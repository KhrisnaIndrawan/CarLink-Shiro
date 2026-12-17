package com.shilapi.xcertplay.network

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// CarLink: only the coarse AP evidence may leave the reader.
class HotspotNeighborTest {
    private val header = "IP address   HW type     Flags   HW address          Mask   Device\n"
    private fun row(name: String, flags: String = "0x2") =
        "192.0.2.4 0x1 $flags 02:00:00:00:00:44 * $name\n"

    @Test fun onlyADedicatedPieAccessPointCanBeSampled() {
        for (name in listOf("wlan0", "p2p0", "ap0x", "ap0/../wlan0", ""))
            assertNull(HotspotNeighbor.forInterface(28, name, false))
        for (sdk in listOf(27, 29, 35)) assertNull(HotspotNeighbor.forInterface(sdk, "ap0", false))
        assertNull(HotspotNeighbor.forInterface(28, "ap0", true))
    }

    @Test fun ignoresIncompleteAndOtherInterfacesAndSeparatesAnExistingEntryFromALateOne() {
        var text = header + row("wlan0") + row("ap1") + row("ap0", "0x0") + row("ap0", "bad-flag")
        val sample = HotspotNeighbor.forInterface(28, "ap0", false) { path, limit ->
            assertEquals("/proc/net/arp", path)
            assertEquals(16 * 1024, limit)
            text
        }!!
        assertEquals("empty", sample.sample())
        text += row("ap0")
        assertEquals("later", sample.sample())
        assertEquals("initial", HotspotNeighbor.forInterface(28, "ap0", false) { _, _ -> text }!!.sample())
        text = header
        assertEquals("later", sample.sample())
    }

    @Test fun blockedOrMissingTableIsNotAnEmptyNetworkAndIsReadOnce() {
        for (error in listOf(IOException("private"), SecurityException("private"), null)) {
            var reads = 0
            val sample = HotspotNeighbor.forInterface(28, "ap0", false) { _, _ ->
                reads++
                if (error != null) throw error
                ""
            }!!
            repeat(2) { assertEquals("unavailable", sample.sample()) }
            assertEquals(1, reads)
        }
    }
}
