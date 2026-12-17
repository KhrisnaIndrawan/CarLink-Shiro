package com.andrerinas.openheadunit.aap

/** Prefer the associated station channel only on the initial native group attempt. */
object NativeGroupFrequencyPolicy {
    // CarLink: upstream PR #120. Share the non-DFS channels with the kept-group decision.
    private val stationChannels = setOf(5180, 5200, 5220, 5240, 5745, 5765, 5785, 5805, 5825)

    fun preferredFrequency(stationFrequency: Int, associated: Boolean, force24: Boolean,
                           retryCount: Int, recreateCount: Int): Int {
        if (!associated || force24 || retryCount != 0 || recreateCount != 0) return 0
        // Non-DFS 20 MHz primary channels; let the driver enforce its regulatory domain.
        return if (stationFrequency in stationChannels) stationFrequency else 0
    }

    // CarLink: Pie accepts a channel number before creation. Leave manual 36/149 choices,
    // unavailable stations, older releases and the public Android 10+ API alone.
    fun pieStationChannel(sdkInt: Int, preferred: Int, manualChannel: Boolean): Int =
        if (sdkInt == 28 && !manualChannel && preferred in stationChannels) (preferred - 5000) / 5
        else P2pOperatingChannelPolicy.CHANNEL_UNRESTRICTED

    // CarLink: upstream PR #120. A working or unknown channel is safer than an unnecessary rejoin.
    fun shouldRetuneKeptGroup(
        live: Int, preferred: Int, canRequestBand: Boolean, hasClient: Boolean, sessionBusy: Boolean,
    ): Boolean = canRequestBand && !hasClient && !sessionBusy && preferred in stationChannels &&
        live != preferred && (live in stationChannels || P2pChannelPolicy.channelFor(live) != 0)
}
