package com.andrerinas.openheadunit.connection

import android.net.wifi.p2p.WifiP2pManager
import android.os.Handler
import android.os.Looper
import com.andrerinas.openheadunit.aap.P2pOperatingChannelPolicy
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reaches `WifiP2pManager.setWifiP2pChannels`, which is hidden on every API level but is the only way
 * a pre-Android-10 device can be told which frequency to host its group on.
 *
 * The same reflection shape as `setDeviceName` in [WifiDirectManager], for the same reason: the
 * method is `@hide` rather than absent, and the non-SDK blocklist that would refuse it only starts at
 * API 28, below which this is the only lever there is. See [P2pOperatingChannelPolicy] for what the
 * platform does with the value and why the listen channel must be left alone.
 *
 * Every failure here is non-fatal by construction. A group on the platform's own choice of channel is
 * the behaviour that shipped; a group that never forms because a reflection threw is not, so the
 * caller is told and carries on either way.
 */
object WifiP2pChannelCompat {

    private const val METHOD = "setWifiP2pChannels"

    // CarLink: a filtered Pie method or an unanswered command must never strand a start.
    enum class Outcome { APPLIED, REFUSED, UNKNOWN }

    private fun method(manager: WifiP2pManager) = try {
        manager.javaClass.getMethod(
            METHOD, WifiP2pManager.Channel::class.java, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, WifiP2pManager.ActionListener::class.java,
        )
    } catch (_: NoSuchMethodException) {
        null
    } catch (_: SecurityException) {
        null
    }

    fun available(manager: WifiP2pManager): Boolean = method(manager) != null

    /** Request only the operating channel. On UNKNOWN a pin might exist and must be cleared. */
    fun setOperatingChannel(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        operatingChannel: Int,
        onResult: (Outcome, String) -> Unit,
    ) {
        if (!P2pOperatingChannelPolicy.isRequestable(operatingChannel)) {
            onResult(Outcome.REFUSED, "channel outside platform range")
            return
        }
        val setter = method(manager)
        if (setter == null) {
            onResult(Outcome.REFUSED, "no accessible $METHOD")
            return
        }
        val main = Handler(Looper.getMainLooper())
        val answered = AtomicBoolean(false)
        val timeout = Runnable {
            if (answered.compareAndSet(false, true)) onResult(Outcome.UNKNOWN, "callback timeout")
        }
        fun finish(outcome: Outcome, detail: String) {
            if (!answered.compareAndSet(false, true)) return
            main.removeCallbacks(timeout)
            onResult(outcome, detail)
        }
        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() = finish(Outcome.APPLIED, "accepted")
            override fun onFailure(reason: Int) = finish(Outcome.REFUSED, "refused (reason=$reason)")
        }
        main.postDelayed(timeout, 2_000L)
        try {
            setter.invoke(manager, channel, P2pOperatingChannelPolicy.LISTEN_CHANNEL_UNCHANGED,
                operatingChannel, listener)
        } catch (failure: InvocationTargetException) {
            finish(Outcome.UNKNOWN, failure.cause?.javaClass?.simpleName ?: "invocation failed")
        } catch (_: IllegalAccessException) {
            finish(Outcome.REFUSED, "method unavailable")
        } catch (_: SecurityException) {
            finish(Outcome.REFUSED, "permission refused")
        }
    }

    /**
     * Gives the frequency list back to the platform.
     *
     * The restriction outlives the group and the process that set it - it is state in the supplicant,
     * not in this app - so leaving it in place would follow the user into whatever else the unit does
     * with WiFi Direct. Called on teardown for that reason, not for tidiness.
     */
    fun clearOperatingChannel(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        onResult: (applied: Boolean, detail: String) -> Unit = { _, _ -> },
    ) = setOperatingChannel(
        manager,
        channel,
        P2pOperatingChannelPolicy.CHANNEL_UNRESTRICTED,
    ) { outcome, detail -> onResult(outcome == Outcome.APPLIED, detail) }
}
