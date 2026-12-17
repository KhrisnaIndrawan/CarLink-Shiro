package com.carlink.core.connection

import com.shilapi.xcertplay.orchestration.WirelessStartupTimeline.Phase

/**
 * Tracks wireless starts on both AP paths. Only Wi-Fi Direct provides group membership
 * for startup and departure verdicts. Times in ms on a monotonic clock.
 *
 * Tablet + iPhone 15, 2026-10-20 (live-tab.txt), every good start: `0x4300`/StartSession ≤ 0.25 s
 * after the Wi-Fi details, association ≤ 5.1 s after them, AirPlay TCP ≤ 2.8 s after the iPhone's
 * DHCP lease. The failures: #s5 02:31:34 no StartSession for 20 s (iPhone joined, leased .254 at
 * +4.5 s, never asked); 02:31:56 StartSession and a lease, then no TCP for 19 s; #s6 02:47:02
 * the iPhone left the group and DiPlay noticed 20.6 s later.
 */
class CarPlayLinkWatch {
    enum class Verdict {
        /** Authenticated and given the Wi-Fi details, but the iPhone never asked to start CarPlay. */
        NO_START_REQUEST,
        /** The iPhone received Wi-Fi details but no join could be confirmed. */
        NOT_JOINED,
        /** Joined and leased an address, but never opened AirPlay TCP. */
        NO_TCP,
        /** A running session's iPhone left the Wi-Fi Direct group and did not come back. */
        PHONE_LEFT,
    }

    /** How long to wait for the join; longer right after a connection-type switch ([SwitchJoinPolicy]). */
    var notJoinedMillis = NOT_JOINED_MILLIS

    private var wifiConfigAt: Long? = null
    private var startAt: Long? = null
    private var associatedAt: Long? = null
    private var leasedAt: Long? = null
    private var tcp = false
    private var connected = false
    private var hadClient = false
    private var goneSince: Long? = null
    val awaitingRejoin: Boolean get() = connected && goneSince != null
    private var reported = false
    private var startedAgain = false

    /** A new bring-up (DiPlay restarts inside the session, or a new attempt): forget everything. */
    fun reset() {
        wifiConfigAt = null; startAt = null; associatedAt = null; leasedAt = null
        tcp = false; connected = false; hadClient = false; goneSince = null; reported = false
        startedAgain = false
    }

    fun onMilestone(phase: Phase, now: Long) {
        when (phase) {
            Phase.WIFI_CONFIG -> if (wifiConfigAt == null) wifiConfigAt = now
            Phase.START_SESSION -> if (startAt == null) startAt = now
            Phase.PEER_ASSOCIATED -> if (associatedAt == null) associatedAt = now
            Phase.TCP_ACCEPTED, Phase.SESSION_ACTIVE -> tcp = true
            else -> Unit
        }
    }

    /** The picture is up: from now on only [Verdict.PHONE_LEFT] applies. */
    fun onConnected() {
        connected = true
        goneSince = null // A first frame supersedes an empty group reported during startup.
    }

    /**
     * The group's clients ([clients]) and how many have a DHCP lease ([leased]; Android 15+
     * reports it, 0 below, which only turns [Verdict.NO_TCP] off).
     */
    fun onClients(clients: Int, leased: Int, now: Long) {
        if (clients > 0) {
            hadClient = true
            if (associatedAt == null) associatedAt = now
            goneSince = null
        } else if (hadClient && goneSince == null) goneSince = now
        if (leased > 0 && leasedAt == null) leasedAt = now
    }

    /**
     * Whether to send StartSession once more at [now] (once per bring-up): it went out before the
     * iPhone was on the Wi-Fi, and the iPhone has been on it (leased) [START_AGAIN_MILLIS] without
     * opening AirPlay. Tablet 2026-11-22 #s3/#s4: a restart right after a stop sent StartSession
     * 1.8 s before the iPhone rejoined; it joined, leased and never connected, while every start
     * whose iPhone was already on the network, and every cold start, connected.
     */
    fun startAgain(now: Long, silentRetryMillis: Long? = null, carHotspot: Boolean = false): Boolean {
        val start = startAt ?: return false
        if (startedAgain || tcp || connected) return false
        val joined = associatedAt
        if (joined == null || (carHotspot && joined < start)) {
            // A manual AP or Pie's P2P service may never report a client. Repeat only
            // after both setup messages and without restarting the original TCP wait.
            // The car AP also survives across sessions. An early Bonjour sighting
            // does not mean the phone already received this session's endpoint.
            val delay = silentRetryMillis ?: return false
            val configured = wifiConfigAt ?: return false
            if (now - maxOf(start, configured) < delay) return false
        } else if (joined < start || now - (leasedAt ?: joined) < START_AGAIN_MILLIS) return false
        startedAgain = true
        return true
    }

    /** What is wrong at [now], at most once per bring-up; null while all is well or undecided. */
    fun verdict(now: Long, recentMedia: Boolean = false): Verdict? {
        if (reported) return null
        // Ignore buffered frames just after the group emptied. Later decrypted traffic
        // proves the list was stale even if Android never sends a rejoin broadcast.
        if (connected && recentMedia && goneSince?.let { now - it >= 2_000L } == true) goneSince = null
        val v = when {
            connected -> goneSince?.takeIf { now - it >= PHONE_GONE_MILLIS }?.let { Verdict.PHONE_LEFT }
            tcp -> null
            else -> {
                val config = wifiConfigAt
                val start = startAt
                val leased = leasedAt
                val joined = associatedAt
                when {
                    config == null -> null
                    joined == null -> Verdict.NOT_JOINED.takeIf { now - config >= notJoinedMillis }
                    // Counted from the join: the first join of a network the iPhone has never seen
                    // took 3.9 s and the start request followed it (Galaxy Tab, 2026-10-27 20:03:21);
                    // counting from the Wi-Fi details cut that attempt 0.5 s after the join.
                    start == null -> Verdict.NO_START_REQUEST.takeIf { now - joined >= NO_START_MILLIS }
                    leased != null -> Verdict.NO_TCP.takeIf { now - maxOf(start, leased) >= NO_TCP_MILLIS }
                    else -> null
                }
            }
        }
        if (v != null) reported = true
        return v
    }

    companion object {
        const val HOTSPOT_RETRY_MILLIS = com.shilapi.xcertplay.network.WirelessStartupPolicy.FIRST_TCP_MILLIS / 2
        /** TCP came ≤ 2.8 s after the lease on every good start on a known network. */
        const val START_AGAIN_MILLIS = 3_000L
        /** StartSession comes ≤ 0.25 s after the Wi-Fi details on every good start; counted from the join. */
        const val NO_START_MILLIS = 4_000L
        /** Association took ≤ 5.1 s after the Wi-Fi details (a never-seen network: 3.3 s). */
        const val NOT_JOINED_MILLIS = 9_000L
        /** Shiro #2 ended at the 9 s cutoff. Give Pie the full minimum Wi-Fi join window. */
        const val PIE_JOIN_MILLIS = 15_000L
        /**
         * TCP came ≤ 2.8 s after the lease on a known network; a never-seen one needs longer (5 s cut
         * a first join on the Galaxy Tab, 2026-10-27 20:03:35, whose retry then worked).
         */
        const val NO_TCP_MILLIS = 8_000L
        /** Shiro recovered from 9–11 s interruptions. Actual socket failures still arrive immediately. */
        const val PHONE_GONE_MILLIS = 12_000L
        /** How often the adapter asks for a [verdict]. */
        const val POLL_MILLIS = 500L
    }
}
