package com.carlink.core.connection

import android.app.Application
import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Looper
import com.carlink.core.core.Engine
import com.carlink.core.core.Transport
import com.carlink.core.settings.WirelessPath
import com.shilapi.xcertplay.CarPlayHostIntegration.HostState
import com.shilapi.xcertplay.media.HostAudio
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.orchestration.WirelessStartupTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class CarPlayAdapterTest {

    private val hooks = FakeCarPlayHooks()
    private val adapter = CarPlayAdapter(hooks)
    private val events = mutableListOf<AdapterEvent>()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private val wirelessPlan = SessionPlan(Engine.CARPLAY, Transport.WIRELESS, WirelessPath.SAME_WIFI,
        phoneAddress = "AA:BB:CC:DD:EE:FF", phoneName = "iPhone")

    @Test fun aLongDriveKeepsEarlyAudioEvidenceAndTheLastHotspotHandshakeAcrossLogRotation() {
        var time = 0L
        val metrics = ProjectionMetrics(7) { time }
        val plan = wirelessPlan.copy(path = WirelessPath.CAR_HOTSPOT, metrics = metrics)
        adapter.start(plan) { events += it }
        try {
            fun mark(at: Long, phase: WirelessStartupTimeline.Phase) {
                time = at
                hooks.milestones!!(phase)
                idle()
            }
            mark(1_000, WirelessStartupTimeline.Phase.START_SESSION)
            mark(1_200, WirelessStartupTimeline.Phase.PEER_MDNS)
            mark(2_000, WirelessStartupTimeline.Phase.BRING_UP)
            assertEquals(null, metrics.snapshot().hotspot)
            mark(2_500, WirelessStartupTimeline.Phase.WIFI_CONFIG)
            mark(3_000, WirelessStartupTimeline.Phase.START_SESSION)
            mark(3_500, WirelessStartupTimeline.Phase.PEER_MDNS)
            mark(3_700, WirelessStartupTimeline.Phase.PEER_ASSOCIATED)
            mark(4_000, WirelessStartupTimeline.Phase.TCP_ACCEPTED)
            assertEquals(ProjectionMetrics.Hotspot(2_500, 3_000, 3_500, 4_000), metrics.snapshot().hotspot)
            assertEquals(null, metrics.snapshot().music)
            val original = checkNotNull(HostAudio.onMediaWindow)
            original(HostAudio.MediaWindow(1, 2, 178, 1, 0, 17, 1))
            repeat(971) {
                time += 5_000
                original(HostAudio.MediaWindow(0, 0, 24, 0, 0, 36, 0))
            }
            assertEquals(ProjectionMetrics.Music(1, 2, 178, 1, 0, 36, 1), metrics.snapshot().music)
            assertEquals(ProjectionMetrics.OutputSample(4_000, ProjectionMetrics.Music(1, 2, 178, 1, 0, 17, 1)),
                metrics.snapshot().outputSample)
            adapter.stop {}
            hooks.finishTeardown(); idle()
            assertEquals(null, HostAudio.onMediaWindow)
            val next = ProjectionMetrics(8) { time }
            adapter.start(plan.copy(metrics = next)) {}
            original(HostAudio.MediaWindow(2, 0, 99, 0, 1, 10, 0))
            assertEquals(null, next.snapshot().music)
            checkNotNull(HostAudio.onMediaWindow)(HostAudio.MediaWindow(0, 0, 20, 0, 0, 30, 0))
            assertEquals(ProjectionMetrics.Music(0, 0, 20, 0, 0, 30, 0), next.snapshot().music)
            assertEquals(null, next.snapshot().outputSample)
            assertEquals(3L, metrics.snapshot().music?.underruns)
            assertEquals(time, metrics.snapshot().outputSample?.endMs)
            assertEquals(99L, metrics.snapshot().outputSample?.music?.maxGapMs)
        } finally {
            adapter.stop {}
            hooks.finishTeardown(); idle()
        }
    }

    @Test fun startSelectsThePhoneAndOpensTheHost() {
        adapter.start(wirelessPlan) { events += it }
        idle()
        assertEquals("AA:BB:CC:DD:EE:FF" to "iPhone", hooks.selected)
        assertEquals(true, hooks.wireless)
        assertEquals(listOf<Intent?>(null), hooks.opened)
        assertEquals(listOf<AdapterEvent>(AdapterEvent.Progress(1, 4, ProgressStage.WAITING_FOR_PHONE)), events)
        assertTrue(adapter.hasSession())
    }

    @Test fun usbPassesTheAttachIntentAndForcesWired() {
        val attach = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        adapter.start(SessionPlan(Engine.CARPLAY, Transport.USB, null, null, null, usbAttach = attach)) { events += it }
        idle()
        assertEquals(false, hooks.wireless)
        assertEquals(listOf<Intent?>(attach), hooks.opened)
        assertEquals(null, hooks.selected)
    }

    @Test fun nullStatusKeepsTheSession() {
        adapter.start(wirelessPlan) { events += it }
        hooks.status(CarPlayStatus.RunningWireless)
        hooks.status(null) // DiPlay's internal restart (F13)
        idle()
        assertEquals(AdapterEvent.Progress(2, 4, ProgressStage.HANDSHAKE), events.last())
        assertTrue(adapter.hasSession())
    }

    @Test fun firstTcpTimeoutRetriesThenFails() {
        adapter.start(wirelessPlan) { events += it }
        val failed = CarPlayStatus.Failed("No AirPlay TCP after CarPlay StartSession", startupFailure = WirelessStartupFailure.FIRST_TCP_TIMEOUT)
        hooks.status(CarPlayStatus.RunningWireless)
        // Host state first, then the bus copy: the order CarPlayController.onStatus delivers them.
        hooks.host(HostState.Retrying(1, 5, 2_000L, failed, "r"))
        hooks.status(failed)
        idle()
        assertEquals(AdapterEvent.Retrying(1, FailureReason.PHONE_NEVER_REACHED_CAR), events.last())
        hooks.host(HostState.RetriesStopped(failed, WirelessStartupFailure.FIRST_TCP_TIMEOUT, 5, exhausted = true))
        idle()
        assertEquals(AdapterEvent.Failed(FailureReason.PHONE_NEVER_REACHED_CAR, failed.message), events.last())
        assertEquals(0, hooks.listening) // terminal: no more events
        assertTrue(adapter.hasSession()) // the host still shows its exhausted state until stop()
    }

    @Test fun connectedAtTheFirstFrameAndEndedWhenTheDriverDisconnects() {
        adapter.start(wirelessPlan) { events += it }
        hooks.status(CarPlayStatus.WirelessActive)
        hooks.host(HostState.FirstFrame)
        idle()
        assertEquals(AdapterEvent.Connected, events.last())
        hooks.session = false
        hooks.host(HostState.Closed) // DiPlay's notification Disconnect
        idle()
        assertEquals(AdapterEvent.Ended(byUser = true), events.last())
    }

    @Test fun stopCompletesOnlyAfterTeardown() {
        adapter.start(wirelessPlan) { events += it }
        idle()
        var stopped = false
        adapter.stop { stopped = true }
        idle()
        assertFalse(stopped)
        assertTrue(adapter.hasSession())
        hooks.host(HostState.Closed) // the teardown's own Closed is not an event after stop()
        hooks.finishTeardown()
        idle()
        assertTrue(stopped)
        assertFalse(adapter.hasSession())
        assertFalse(events.any { it is AdapterEvent.Ended })
    }

    @Test fun stopWithNothingRunningCompletesAtOnce() {
        var stopped = false
        adapter.stop { stopped = true }
        idle()
        assertTrue(stopped)
    }

    @Test fun startWaitsForAPreviousTeardown() {
        hooks.session = true // a previous session is still closing
        adapter.start(wirelessPlan) { events += it }
        idle()
        assertTrue(hooks.opened.isEmpty())
        hooks.finishTeardown()
        idle()
        assertEquals(1, hooks.opened.size)
    }

    @Test fun aStopCancelsAStartQueuedBehindATeardown() {
        // A stop that timed out, a start queued behind DiPlay's teardown, then the driver's Disconnect:
        // the queued start opened CarPlay after the Disconnect, a session nobody stopped.
        hooks.session = true
        adapter.start(wirelessPlan) { events += it }
        adapter.stop {}
        hooks.finishTeardown()
        idle()
        assertTrue("nothing opens after the stop", hooks.opened.isEmpty())
    }

    @Test fun aHostThatCannotOpenFails() {
        hooks.openError = IllegalStateException("background start blocked")
        adapter.start(wirelessPlan) { events += it }
        idle()
        assertEquals(AdapterEvent.Failed(FailureReason.ENGINE, "background start blocked"), events.last())
    }

    @Test fun wirelessMilestonesBecomeProgressUntilTheSessionEnds() {
        // RELIABILITY_AUDIT K4: the Wi-Fi details and the first AirPlay TCP are steps 3 and 4.
        adapter.start(wirelessPlan) { events += it }
        hooks.status(CarPlayStatus.RunningWireless)
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG)
        hooks.milestones!!(WirelessStartupTimeline.Phase.TCP_ACCEPTED)
        idle()
        assertEquals(listOf(ProgressStage.WAITING_FOR_PHONE, ProgressStage.HANDSHAKE, ProgressStage.JOINING_WIFI,
            ProgressStage.STARTING_PROJECTION), events.map { (it as AdapterEvent.Progress).stage })
        hooks.host(HostState.Closed)
        idle()
        assertEquals("no listener once the session is over", null, hooks.milestones)
    }

    // --- CarPlayLinkWatch on Wi-Fi Direct (tablet 2026-10-20) ------------------------------------

    private val directPlan = wirelessPlan.copy(path = WirelessPath.WIFI_DIRECT)
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))

    @Test fun aJoinedIphoneWithoutStartSessionIsReportedStuckWithinFourSeconds() {
        adapter.start(directPlan) { events += it }; idle()
        assertTrue(hooks.wifiHeld)
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG)
        hooks.milestones!!(WirelessStartupTimeline.Phase.PEER_ASSOCIATED); idle()
        advance(4_600)
        assertEquals(AdapterEvent.Stalled::class, events.last()::class)
        assertEquals(FailureReason.PHONE_NEVER_REACHED_CAR, (events.last() as AdapterEvent.Stalled).reason)
    }

    @Test fun anIphoneThatNeverJoinsFailsWithItsWifiOff() {
        adapter.start(directPlan) { events += it }; idle()
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG)
        hooks.milestones!!(WirelessStartupTimeline.Phase.START_SESSION); idle()
        advance(9_600)
        assertEquals(FailureReason.PHONE_DID_NOT_JOIN, (events.last() as AdapterEvent.Failed).reason)
        assertFalse(hooks.wifiHeld)
        assertEquals(null, hooks.clients)
    }

    @Test @Config(sdk = [28]) fun pieGivesALateJoinOneMoreStartWithoutReplacingTheGroup() {
        adapter.start(directPlan) { events += it }; idle()
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG)
        hooks.milestones!!(WirelessStartupTimeline.Phase.START_SESSION); idle()
        advance(8_500)
        assertFalse(hooks.resend!!())
        advance(2_776) // Shiro #2 had already stopped after 11.276 s.
        assertTrue(events.last() is AdapterEvent.Progress)
        assertTrue(hooks.resend!!())
        hooks.clients!!(1, 0)
        advance(3_500)
        assertFalse(hooks.resend!!())
        hooks.milestones!!(WirelessStartupTimeline.Phase.TCP_ACCEPTED)
        hooks.host(HostState.FirstFrame); idle()
        advance(18_000)
        assertEquals(null, hooks.resend)
        assertEquals(AdapterEvent.Connected, events.last())
        assertEquals(1, hooks.opened.size)
    }

    @Test @Config(sdk = [28]) fun pieHonorsPeerDiscoveryEvenIfTheClientListStaysEmpty() {
        adapter.start(directPlan) { events += it }; idle()
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG)
        hooks.milestones!!(WirelessStartupTimeline.Phase.START_SESSION); idle()
        advance(5_000)
        hooks.milestones!!(WirelessStartupTimeline.Phase.PEER_MDNS)
        hooks.clients!!(0, 0)
        advance(3_500)
        assertTrue(hooks.resend!!())
        advance(8_000)
        assertTrue(events.last() is AdapterEvent.Progress)
        assertFalse(hooks.resend!!())
    }

    @Test @Config(sdk = [28]) fun pieStillEndsASilentJoinAndPreservesLongerSwitchGrace() {
        adapter.start(directPlan) { events += it }; idle()
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG); idle()
        advance(14_500)
        assertFalse(hooks.resend!!()) // no first StartSession to repeat
        advance(1_000)
        assertEquals(FailureReason.PHONE_DID_NOT_JOIN, (events.last() as AdapterEvent.Failed).reason)
        assertEquals(null, hooks.resend)
        hooks.session = false
        adapter.start(directPlan.copy(joinGraceMillis = 25_000)) { events += it }; idle()
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG); idle()
        advance(22_000)
        assertTrue(events.last() is AdapterEvent.Progress)
        advance(4_000)
        assertEquals(FailureReason.PHONE_DID_NOT_JOIN, (events.last() as AdapterEvent.Failed).reason)
    }

    @Test fun anIphoneGoneFromWifiAndBluetoothEndsTheSessionAfterTheGrace() {
        adapter.start(directPlan) { events += it }; idle()
        hooks.clients!!(1, 1); hooks.host(HostState.FirstFrame); idle()
        hooks.clients!!(0, 0); idle()
        advance(10_600)
        assertEquals(AdapterEvent.Connected, events.last())
        advance(2_000)
        assertEquals(AdapterEvent.Ended(byUser = false), events.last())
    }

    @Test fun anIphoneGoneFromWifiButStillOnBluetoothGetsOneFreshAttempt() {
        hooks.linked = true
        adapter.start(directPlan) { events += it }; idle()
        hooks.clients!!(1, 1); hooks.host(HostState.FirstFrame); idle()
        hooks.clients!!(0, 0); idle()
        advance(12_600)
        assertEquals(FailureReason.LINK_TOO_WEAK, (events.last() as AdapterEvent.Stalled).reason)
    }

    @Test fun decryptedMediaKeepsAnActiveSessionAliveEvenWithoutARejoinBroadcast() {
        adapter.start(directPlan) { events += it }; idle()
        hooks.clients!!(1, 1); hooks.host(HostState.FirstFrame); idle()
        hooks.clients!!(0, 0); idle()
        advance(10_500)
        hooks.receiving = true
        advance(1_000)
        hooks.receiving = false
        advance(15_000)
        assertEquals(AdapterEvent.Connected, events.last())
    }

    @Test fun hotspotWaitsForDiscoveryAndResendsOnlyOnceWithoutP2pTimeouts() {
        adapter.start(wirelessPlan.copy(path = WirelessPath.CAR_HOTSPOT)) { events += it }; idle()
        assertEquals(null, hooks.clients)
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG)
        hooks.milestones!!(WirelessStartupTimeline.Phase.START_SESSION)
        advance(12_000)
        assertTrue(events.last() is AdapterEvent.Progress)
        assertFalse(hooks.resend!!())
        hooks.milestones!!(WirelessStartupTimeline.Phase.PEER_MDNS)
        advance(2_500)
        assertFalse(hooks.resend!!())
        advance(1_000)
        assertTrue(hooks.resend!!())
        advance(5_000)
        assertFalse(hooks.resend!!())
    }

    @Test @Config(sdk = [28]) fun discoveryBeforeStartDoesNotDisableTheHotspotFallback() {
        adapter.start(wirelessPlan.copy(path = WirelessPath.CAR_HOTSPOT)) { events += it }; idle()
        hooks.milestones!!(WirelessStartupTimeline.Phase.PEER_MDNS)
        advance(500)
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG)
        hooks.milestones!!(WirelessStartupTimeline.Phase.START_SESSION)
        advance(14_500)
        assertFalse(hooks.resend!!())
        advance(1_000)
        assertTrue(hooks.resend!!())
        advance(10_000)
        assertFalse(hooks.resend!!())
    }

    @Test fun silentHotspotGetsOneBoundedRequestWithoutDiscovery() {
        adapter.start(wirelessPlan.copy(path = WirelessPath.CAR_HOTSPOT)) { events += it }; idle()
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG)
        hooks.milestones!!(WirelessStartupTimeline.Phase.START_SESSION)
        advance(14_500)
        assertFalse(hooks.resend!!())
        advance(1_000)
        assertTrue(hooks.resend!!())
        hooks.milestones!!(WirelessStartupTimeline.Phase.PEER_MDNS)
        advance(6_000)
        assertFalse(hooks.resend!!())
        hooks.milestones!!(WirelessStartupTimeline.Phase.TCP_ACCEPTED); idle()
        assertEquals(null, hooks.resend)
    }

    @Test @Config(sdk = [28]) fun stopDropsTheQueuedHotspotRequestBeforeTeardownCompletes() {
        adapter.start(wirelessPlan.copy(path = WirelessPath.CAR_HOTSPOT)) { events += it }; idle()
        hooks.milestones!!(WirelessStartupTimeline.Phase.WIFI_CONFIG)
        hooks.milestones!!(WirelessStartupTimeline.Phase.START_SESSION)
        advance(15_500)
        val pending = hooks.resend!!
        adapter.stop {}
        assertFalse(pending())
        assertEquals(null, hooks.resend)
        hooks.finishTeardown(); idle()
    }

    @Test fun aRetryAfterProjectionRearmsTheStartRequestAndTcpCancelsPendingWork() {
        adapter.start(directPlan) { events += it }; idle()
        hooks.host(HostState.FirstFrame); idle()
        assertEquals(null, hooks.resend)
        hooks.host(HostState.Retrying(1, 5, 2_000L, null, "AirPlay session ended")); idle()
        hooks.milestones!!(WirelessStartupTimeline.Phase.START_SESSION)
        hooks.clients!!(1, 1)
        advance(3_500)
        assertTrue(hooks.resend!!())
        hooks.host(HostState.Retrying(2, 5, 4_000L, null, "retry")); idle()
        hooks.milestones!!(WirelessStartupTimeline.Phase.START_SESSION)
        hooks.clients!!(1, 1)
        advance(3_500)
        val pending = hooks.resend!!
        hooks.milestones!!(WirelessStartupTimeline.Phase.TCP_ACCEPTED); idle()
        assertFalse(pending())
        assertEquals(null, hooks.resend)
    }

    // --- Wired drops (#97) -----------------------------------------------------------------------

    private val usbPlan = SessionPlan(Engine.CARPLAY, Transport.USB, null, null, null, usbAttach = Intent())
    private val usbmux = CarPlayStatus.Failed("Android could not queue USBMUX read request (api=29)")
    private fun dropsAgain() { hooks.host(HostState.Retrying(1, null, 2_000L, usbmux, "r")); idle() }

    @Test fun aWiredSessionThatKeepsLosingTheIphoneCountsAsDropping() {
        WiredDrops.clear()
        adapter.start(usbPlan) { events += it }
        hooks.status(CarPlayStatus.RunningControl); hooks.host(HostState.FirstFrame)
        dropsAgain()
        assertFalse(WiredDrops.repeated())
        hooks.status(CarPlayStatus.RunningControl); hooks.wiredStart!!() // gone right after start-session
        dropsAgain()
        assertFalse("not back yet: the driver may have pulled the cable", WiredDrops.repeated())
        hooks.status(CarPlayStatus.WaitingForIphone); idle()
        assertFalse(WiredDrops.repeated())
        hooks.status(CarPlayStatus.SelectingConfiguration); idle()
        assertTrue(WiredDrops.repeated())
        WiredDrops.clear()
    }

    @Test fun aCableTheDriverPullsIsNotADrop() {
        WiredDrops.clear()
        repeat(3) {
            adapter.start(usbPlan) { events += it }
            hooks.status(CarPlayStatus.RunningControl); hooks.host(HostState.FirstFrame)
            dropsAgain()
            adapter.stop {} // SessionManager.usbGoneCheck: the phone is off the cable
            hooks.finishTeardown(); idle()
        }
        assertFalse(WiredDrops.repeated())
    }

    @Test fun anIphoneThatNeverGotToStartIsNotADrop() {
        WiredDrops.clear()
        adapter.start(usbPlan) { events += it }
        repeat(3) { hooks.status(CarPlayStatus.RunningControl); dropsAgain() }
        assertFalse(WiredDrops.repeated())
    }

    @Test fun noDropsAreCountedWhileTheIphoneAlreadyChargesSlowly() {
        WiredDrops.clear()
        CarPlayAdapter(hooks, chargingLow = { true }).start(usbPlan) { events += it }
        repeat(3) { hooks.host(HostState.FirstFrame); dropsAgain() }
        assertFalse(WiredDrops.repeated())
    }

    @Test fun otherPathsAreNotWatched() {
        adapter.start(wirelessPlan) { events += it }; idle()
        assertEquals(null, hooks.clients)
    }
}

/** DiPlay as the adapter sees it: a host that is up until its teardown completes. */
internal class FakeCarPlayHooks : CarPlayEngineHooks {
    var session = false
    var opened = mutableListOf<Intent?>()
    var selected: Pair<String, String>? = null
    var wireless: Boolean? = null
    var openError: Throwable? = null
    val pendingStops = mutableListOf<() -> Unit>()
    private val statusListeners = mutableListOf<(CarPlayStatus?) -> Unit>()
    private val hostListeners = mutableListOf<(HostState) -> Unit>()

    override fun hasSession() = session
    override fun stopSession(completion: () -> Unit) {
        if (!session) completion() else pendingStops += completion
    }
    fun finishTeardown() {
        session = false
        pendingStops.toList().also { pendingStops.clear() }.forEach { it() }
    }
    override fun addStatusListener(listener: (CarPlayStatus?) -> Unit) { statusListeners += listener }
    override fun removeStatusListener(listener: (CarPlayStatus?) -> Unit) { statusListeners -= listener }
    override fun addHostStateListener(listener: (HostState) -> Unit) { hostListeners += listener }
    override fun removeHostStateListener(listener: (HostState) -> Unit) { hostListeners -= listener }
    override fun selectPhone(address: String, name: String) { selected = address to name }
    override fun setWirelessEnabled(enabled: Boolean) { wireless = enabled }
    override fun openHost(usbAttach: Intent?): Throwable? {
        opened += usbAttach
        if (openError == null) session = true
        return openError
    }
    var wiredStart: (() -> Unit)? = null
    override fun setWiredStartSessionListener(listener: (() -> Unit)?) { wiredStart = listener }
    var milestones: ((WirelessStartupTimeline.Phase) -> Unit)? = null
    override fun setMilestoneListener(listener: ((WirelessStartupTimeline.Phase) -> Unit)?) { milestones = listener }
    fun status(status: CarPlayStatus?) = statusListeners.toList().forEach { it(status) }
    fun host(state: HostState) = hostListeners.toList().forEach { it(state) }
    val listening get() = statusListeners.size + hostListeners.size
    var clients: ((Int, Int) -> Unit)? = null
    var resend: (() -> Boolean)? = null
    override fun setStartSessionAgain(hook: (() -> Boolean)?) { resend = hook }
    var receiving = false
    override fun recentMedia() = receiving
    override fun watchClients(listener: ((Int, Int) -> Unit)?) { clients = listener }
    var linked = false
    override fun phoneLinked(address: String) = linked
    var wifiHeld = false
    override fun holdWifi(on: Boolean) { wifiHeld = on }
}
