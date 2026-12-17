package com.andrerinas.openheadunit.aap

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeGroupFrequencyPolicyTest {
    @Test fun prefersAssociatedNonDfsChannel() {
        for (frequency in listOf(5180, 5200, 5240, 5745, 5825))
            assertEquals(frequency, NativeGroupFrequencyPolicy.preferredFrequency(frequency, true, false, 0, 0))
    }
    @Test fun leavesUnsupportedAndDfsChannelsToDriver() {
        for (frequency in listOf(0, 2412, 5260, 5500, 5181, 5955))
            assertEquals(0, NativeGroupFrequencyPolicy.preferredFrequency(frequency, true, false, 0, 0))
    }
    @Test fun preservesForcedBandAndFallsBackOnRecovery() {
        assertEquals(0, NativeGroupFrequencyPolicy.preferredFrequency(5200, false, false, 0, 0))
        assertEquals(0, NativeGroupFrequencyPolicy.preferredFrequency(5200, true, true, 0, 0))
        assertEquals(0, NativeGroupFrequencyPolicy.preferredFrequency(5200, true, false, 1, 0))
        assertEquals(0, NativeGroupFrequencyPolicy.preferredFrequency(5200, true, false, 0, 1))
    }

    // CarLink: the Android 9 path takes an operating channel, never MHz or the listen channel.
    @Test fun pieTranslatesOnlyEligibleStationFrequenciesAndPreservesOverrides() {
        for (channel in listOf(36, 40, 44, 48, 149, 153, 157, 161, 165)) {
            val frequency = P2pOperatingChannelPolicy.frequencyMhzFor(channel)
            assertEquals(channel, NativeGroupFrequencyPolicy.pieStationChannel(28, frequency, false))
            assertEquals(0, NativeGroupFrequencyPolicy.pieStationChannel(28, frequency, true))
            for (sdk in listOf(27, 29, 35))
                assertEquals(0, NativeGroupFrequencyPolicy.pieStationChannel(sdk, frequency, false))
        }
        for (frequency in listOf(0, 2412, 5181, 5260, 5500, 5955))
            assertEquals(0, NativeGroupFrequencyPolicy.pieStationChannel(28, frequency, false))
    }

    // CarLink: upstream PR #120. Only the initial bring-up, before a phone starts joining.
    private fun retune(
        live: Int, preferred: Int = 5200, band: Boolean = true, client: Boolean = false, busy: Boolean = false,
    ) = NativeGroupFrequencyPolicy.shouldRetuneKeptGroup(live, preferred, band, client, busy)

    @Test fun movesAnIdleGroupOnlyForAKnownDifferentStationChannel() {
        assertEquals(true, retune(5180))
        assertEquals(true, retune(2437))
        assertEquals(false, retune(5200))
        for (unknown in listOf(-1, 0, 1, 2413, 5181, 5500, 5955)) {
            assertEquals(false, retune(unknown))
            assertEquals(false, retune(2437, unknown))
        }
    }

    @Test fun keepsTheGroupDuringHandoffOrProjectionEvenWithAnEmptyClientList() {
        for (live in listOf(2437, 5240)) {
            assertEquals(false, retune(live, client = true))
            assertEquals(false, retune(live, busy = true))
        }
    }

    @Test fun keepsFallbackChannelsWhenAFreshRequestCannotChooseTheStationChannel() {
        assertEquals(false, retune(2437, band = false))
        assertEquals(false, retune(2437, preferred = 0))
        assertEquals(false, retune(2437, NativeGroupFrequencyPolicy.preferredFrequency(5200, true, true, 0, 0)))
        assertEquals(false, retune(5240, NativeGroupFrequencyPolicy.preferredFrequency(5200, false, false, 0, 0)))
    }
}
