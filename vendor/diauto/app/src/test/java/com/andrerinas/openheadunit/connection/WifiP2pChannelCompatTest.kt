package com.andrerinas.openheadunit.connection

import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.WifiP2pChannelCompat.Outcome
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowWifiP2pManager

// CarLink: model Pie firmware that silently drops, rejects or acknowledges a pin late.
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = WifiP2pChannelCompatTest.TestApp::class, manifest = Config.NONE,
    shadows = [WifiP2pChannelCompatTest.Radio::class])
class WifiP2pChannelCompatTest {
    class TestApp : App() {
        override fun initializesAndroidAutoEngine() = false
    }

    private val context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(WifiP2pManager::class.java)
    private val channel by lazy { manager.initialize(context, Looper.getMainLooper(), null) }
    private val radio get() = shadowOf(manager) as Radio
    private val results = mutableListOf<Outcome>()

    private fun pin(number: Int = 40) {
        WifiP2pChannelCompat.setOperatingChannel(manager, channel, number) { outcome, _ -> results += outcome }
    }

    private var deliverFrequency: ((Int) -> Unit)? = null

    private fun host(frequency: Int = 5200, connected: Boolean = true): WifiDirectManager {
        val wifi = context.getSystemService(WifiManager::class.java)
        wifi.isWifiEnabled = true
        shadowOf(wifi).setIs5GHzBandSupported(true)
        shadowOf(wifi.connectionInfo).setFrequency(frequency)
        shadowOf(wifi.connectionInfo).setSupplicantState(
            if (connected) SupplicantState.COMPLETED else SupplicantState.DISCONNECTED)
        val host = WifiDirectManager(context) { iface, deliver ->
            assertEquals("p2p0", iface)
            deliverFrequency = deliver
        }
        host.setNativeHandshakeStateProvider { false }
        host.setNativeSessionConnectedProvider { false }
        host.startNativeAaQuietHost()
        shadowOf(Looper.getMainLooper()).idle()
        return host
    }

    private fun keptHost(): WifiDirectManager {
        context.getSharedPreferences("p2p_ownership", 0).edit().putString("network_name", "DIRECT-kept").commit()
        radio.group = WifiP2pGroup().apply {
            shadowOf(this).setIsGroupOwner(true)
            shadowOf(this).setNetworkName("DIRECT-kept")
            shadowOf(this).setPassphrase("test-pass")
            shadowOf(this).setInterface("p2p0")
        }
        return host()
    }

    @Test fun idleOwnedGroupIsMovedOnlyAfterMeasuringTheMismatch() {
        keptHost()
        assertEquals(0, radio.removals)
        deliverFrequency!!(5180)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
        assertEquals(1, radio.removals)
        assertEquals(listOf(0 to 40), radio.requests)
    }

    @Test fun handshakeStartingDuringDriverReadPreventsRemoval() {
        val host = keptHost()
        host.setNativeHandshakeStateProvider { true }
        deliverFrequency!!(5180)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(0, radio.removals)
        assertEquals(1, radio.adoptions)
        assertTrue(radio.requests.isEmpty())
    }

    @Test fun driverTimeoutKeepsGroupEvenIfMismatchArrivesLater() {
        keptHost()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(501))
        deliverFrequency!!(2437)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(0, radio.removals)
        assertEquals(1, radio.adoptions)
        assertTrue(radio.requests.isEmpty())
    }

    @Test fun nativeHostPinsTheAssociatedChannelAndClearsItBeforeUnrestrictedFallback() {
        host()
        assertEquals(listOf(0 to 40), radio.requests)
        assertEquals(0, radio.creates.size)
        radio.pending!!.onSuccess()
        assertEquals(1, radio.creates.size)
        radio.creates.single().onFailure(WifiP2pManager.BUSY)
        assertEquals(listOf(0 to 40, 0 to 0), radio.requests)
        assertEquals(1, radio.creates.size)
        radio.pending!!.onSuccess()
        assertEquals(2, radio.creates.size)
    }

    @Test fun explicitUpperBandStillWinsOverStationAlignment() {
        App.provide(context).settings.apply {
            p2pLegacyFiveGhz = true
            p2pLegacyFiveGhzUpperBand = true
        }
        host()
        assertEquals(listOf(0 to 149), radio.requests)
    }

    @Test fun rejectedPinFallsBackImmediatelyAndOnlyOnce() {
        host()
        radio.pending!!.onFailure(WifiP2pManager.ERROR)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertEquals(listOf(0 to 40), radio.requests)
        assertEquals(1, radio.creates.size)
    }

    @Test fun failedReleaseGetsOneMoreCleanupOnStop() {
        val host = host()
        radio.pending!!.onSuccess()
        radio.creates.single().onSuccess()
        radio.pending!!.onFailure(WifiP2pManager.BUSY)
        host.stop()
        assertEquals(listOf(0 to 40, 0 to 0, 0 to 0), radio.requests)
    }

    @Test fun nativeHostIgnoresStaleStationFrequency() {
        host(connected = false)
        assertTrue(radio.requests.isEmpty())
        assertEquals(1, radio.creates.size)
    }

    @Test fun disconnectDuringPinCancelsTheCreateAndCompensatesOnce() {
        val host = host()
        val pin = radio.pending!!
        host.stop()
        pin.onSuccess()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))
        assertEquals(listOf(0 to 40, 0 to 0), radio.requests)
        assertTrue(radio.creates.isEmpty())
    }

    @Test fun missingPinAndCleanupRepliesCannotBlockOrDuplicateCreation() {
        host()
        val pin = radio.pending!!
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        val clear = radio.pending!!
        assertEquals(listOf(0 to 40, 0 to 0), radio.requests)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        pin.onSuccess()
        clear.onSuccess()
        assertEquals(1, radio.creates.size)
    }

    @Test fun pinAndReleaseNeverRestrictTheListenChannel() {
        assertTrue(WifiP2pChannelCompat.available(manager))
        pin()
        radio.pending!!.onSuccess()
        assertEquals(listOf(Outcome.APPLIED), results)
        var cleared = false
        WifiP2pChannelCompat.clearOperatingChannel(manager, channel) { applied, _ -> cleared = applied }
        radio.pending!!.onSuccess()
        assertTrue(cleared)
        assertEquals(listOf(0 to 40, 0 to 0), radio.requests)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertEquals(1, results.size)
    }

    @Test fun unansweredPinExpiresExactlyOnceAndLateResultsAreIgnored() {
        pin(149)
        val pending = radio.pending!!
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1999))
        assertTrue(results.isEmpty())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
        pending.onSuccess()
        pending.onFailure(WifiP2pManager.BUSY)
        assertEquals(listOf(Outcome.UNKNOWN), results)
    }

    @Test fun refusalAndMissingCallbacksStayDistinct() {
        pin(300)
        assertTrue(radio.requests.isEmpty())
        pin()
        radio.pending!!.onFailure(WifiP2pManager.ERROR)
        radio.throwAfterPin = true
        pin()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertEquals(listOf(Outcome.REFUSED, Outcome.REFUSED, Outcome.UNKNOWN), results)
    }

    @Implements(WifiP2pManager::class)
    class Radio : ShadowWifiP2pManager() {
        var pending: WifiP2pManager.ActionListener? = null
        val requests = mutableListOf<Pair<Int, Int>>()
        var throwAfterPin = false
        val creates = mutableListOf<WifiP2pManager.ActionListener>()
        var group: WifiP2pGroup? = null
        var removals = 0
        var adoptions = 0

        @Implementation override fun requestGroupInfo(
            channel: WifiP2pManager.Channel, listener: WifiP2pManager.GroupInfoListener,
        ) {
            if (listener is WifiDirectManager) adoptions++ else listener.onGroupInfoAvailable(group)
        }

        @Implementation override fun requestConnectionInfo(
            channel: WifiP2pManager.Channel, listener: WifiP2pManager.ConnectionInfoListener,
        ) = Unit

        @Implementation override fun removeGroup(
            channel: WifiP2pManager.Channel, listener: WifiP2pManager.ActionListener,
        ) {
            removals++
            group = null
            listener.onSuccess()
        }

        @Implementation override fun createGroup(
            channel: WifiP2pManager.Channel, listener: WifiP2pManager.ActionListener,
        ) { creates += listener }

        @Implementation override fun setWifiP2pChannels(
            channel: WifiP2pManager.Channel, listenChannel: Int, operatingChannel: Int,
            listener: WifiP2pManager.ActionListener,
        ) {
            requests += listenChannel to operatingChannel
            pending = listener
            if (throwAfterPin) throw IllegalStateException("vendor failed after pin")
        }
    }
}
