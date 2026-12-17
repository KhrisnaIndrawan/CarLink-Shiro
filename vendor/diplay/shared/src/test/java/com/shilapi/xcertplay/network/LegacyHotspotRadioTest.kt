package com.shilapi.xcertplay.network

import org.junit.Assert.*
import org.junit.Test

class LegacyHotspotRadioTest {
    @Test fun decodesDriverFrequencyWithoutUsingStationChannel() {
        assertEquals(5745, LegacyHotspotRadio.decodeFrequency(574500000, 1, null))
        assertEquals(5180, LegacyHotspotRadio.decodeFrequency(518, 7, null))
        assertEquals(2412, LegacyHotspotRadio.decodeFrequency(2412, 6, null))
    }
    @Test fun channelOnlyNeedsAnExplicitMatchingBand() {
        assertEquals(5745, LegacyHotspotRadio.decodeFrequency(149, 0, "5 GHz"))
        assertEquals(2484, LegacyHotspotRadio.decodeFrequency(14, 0, "2.4 GHz"))
        assertNull(LegacyHotspotRadio.decodeFrequency(149, 0, null))
        assertNull(LegacyHotspotRadio.decodeFrequency(149, 0, "2.4 GHz"))
        assertNull(LegacyHotspotRadio.decodeFrequency(6, 0, "5 GHz"))
    }
    @Test fun rejectsAutomaticMalformedAndOverflowValues() {
        for ((m,e) in listOf(0 to 0, -1 to 0, 5180 to -1, Int.MAX_VALUE to 9, 574500001 to 1, 5180 to 10))
            assertNull(LegacyHotspotRadio.decodeFrequency(m,e,null))
    }
    // CarLink: exercise the same WEXT response shape as Pie, including a missing JNI library.
    @Test fun readsOnlyTheExactP2pGroupInterface() {
        for (iface in listOf("p2p0", "p2p-1", "p2p-wlan0-0", "p2p-p2p0-2")) {
            assertEquals(5200, LegacyHotspotRadio.readP2p(iface) {
                assertEquals(iface, it)
                intArrayOf(0, 5200, 6)
            })
        }
        for (iface in listOf(null, "", "wlan0", "ap0", "p2p-dev-wlan0", "p2p0:1", "p2p-123456789012")) {
            assertNull(LegacyHotspotRadio.readP2p(iface) { error("must not query $iface") })
        }
    }

    @Test fun missingOrAmbiguousP2pReadingsStayUnknown() {
        for (raw in listOf(intArrayOf(), intArrayOf(13, 5180, 6), intArrayOf(0, 36, 0),
            intArrayOf(0, 5181, 6), intArrayOf(0, 5210, 6), intArrayOf(0, 5775, 6))) {
            assertNull(LegacyHotspotRadio.readP2p("p2p0") { raw })
        }
        assertNull(LegacyHotspotRadio.readP2p("p2p0") { throw UnsatisfiedLinkError() })
    }

    // CarLink: never infer a manual hotspot channel from the iPhone's or car's other radio.
    @Test fun manualHotspotReadsOnlyAnUnknownDedicatedAp() {
        assertEquals(2437, LegacyHotspotRadio.manualFrequency("ap0", false, 0) {
            assertEquals("ap0", it)
            intArrayOf(0, 2437, 6)
        })
        for (iface in listOf("wlan0", "p2p0", "ap", "eth0", "swlan0")) {
            assertNull(LegacyHotspotRadio.manualFrequency(iface, false, 0) { error("wrong interface") })
        }
        assertNull(LegacyHotspotRadio.manualFrequency("ap0", false, 6) { error("known channel") })
        assertNull(LegacyHotspotRadio.manualFrequency("ap0", true, 0) { error("companion") })
        assertNull(LegacyHotspotRadio.manualFrequency("ap0", false, 0) { intArrayOf(1, 0, 0) })
    }

    @Test fun channelChangesAndMissingReadsRestartSettling() {
        val tracker = LegacyHotspotRadio.Settled()
        assertNull(tracker.observe(5180, 0))
        assertNull(tracker.observe(5745, 1500))
        assertNull(tracker.observe(5745, 3000))
        assertEquals(5745, tracker.observe(5745, 3500))
        assertNull(tracker.observe(null, 4000))
        assertNull(tracker.observe(5745, 4500))
        assertEquals(5745, tracker.observe(5745, 6500))
    }
}
