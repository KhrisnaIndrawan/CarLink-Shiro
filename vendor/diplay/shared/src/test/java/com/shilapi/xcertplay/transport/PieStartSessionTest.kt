package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.network.WifiP2pChannels
import com.shilapi.xcertplay.network.WirelessHotspotBackend
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.retryWithAutoChannel
import com.shilapi.xcertplay.orchestration.WirelessStartupTimeline
import com.shilapi.xcertplay.orchestration.WirelessStartupTimeline.Phase
import org.junit.Assert.*
import org.junit.Test

// CarLink: an unconfirmed channel request can be wrong even when Pie acknowledged it.
class PieStartSessionTest {
    private fun group(
        channel: Int = 40, measured: Int? = null,
        backend: WirelessHotspotBackend = WirelessHotspotBackend.WIFI_P2P,
    ) = WirelessHotspotInfo("Test", "test-pass", Iap2WirelessSecurity.WPA_WPA2,
        channel, measured, null, "p2p0", null, "5 GHz", backend)

    @Test fun autoRetryIsLimitedToUnverifiedAutomaticPieGroups() {
        assertTrue(group().retryWithAutoChannel(28, WifiP2pChannels.AUTO, false))
        for (sdk in listOf(27, 29, 35)) assertFalse(group().retryWithAutoChannel(sdk, 0, false))
        for (choice in listOf(40, WifiP2pChannels.AUTO_5_GHZ, WifiP2pChannels.AUTO_2_4_GHZ)) {
            assertFalse(group().retryWithAutoChannel(28, choice, false))
        }
        assertFalse(group(channel = 0).retryWithAutoChannel(28, 0, false))
        assertFalse(group(measured = 5200).retryWithAutoChannel(28, 0, false))
        for (backend in WirelessHotspotBackend.entries.filterNot { it == WirelessHotspotBackend.WIFI_P2P }) {
            assertFalse(group(backend = backend).retryWithAutoChannel(28, 0, false))
        }
    }

    @Test fun anyPeerEvidencePreservesTheHintUntilTheNextBringUp() {
        val timeline = WirelessStartupTimeline {}
        for (phase in listOf(Phase.PEER_MDNS, Phase.PEER_ASSOCIATED, Phase.TCP_ACCEPTED, Phase.SESSION_ACTIVE, Phase.FIRST_FRAME)) {
            timeline.restart()
            timeline.mark(Phase.START_SESSION)
            assertTrue(group().retryWithAutoChannel(28, 0, timeline.peerSeen()))
            timeline.mark(phase)
            assertFalse(group().retryWithAutoChannel(28, 0, timeline.peerSeen()))
        }
    }

    @Test fun retryChangesOnlyTheChannelAndLeavesTheOriginalEndpointIntact() {
        fun target(channel: Int) = Iap2WirelessCarPlayEndpoint("Test", "test-pass", channel,
            Iap2WirelessSecurity.WPA_WPA2, listOf("192.168.49.1"), 7000, "test", "aabb", "1.0")
        val endpoint = target(40)
        val original = Iap2WirelessControlClient.carPlayStartSession(endpoint).encodedFrame()
        val retry = Iap2WirelessControlClient.carPlayStartSession(endpoint, autoChannel = true).encodedFrame()
        assertArrayEquals(Iap2WirelessControlClient.carPlayStartSession(target(0)).encodedFrame(), retry)
        assertEquals(1, original.indices.count { original[it] != retry[it] })
        assertArrayEquals(original, Iap2WirelessControlClient.carPlayStartSession(endpoint).encodedFrame())
    }
}
