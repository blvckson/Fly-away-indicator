package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Test

class IndicatorRoundTimingPolicyTest {
    @Test
    fun scoresFromFirstLiveObservationRatherThanLaterArmFrame() {
        assertEquals(
            1_000L,
            IndicatorRoundTimingPolicy.roundStartAtMs(
                firstLiveObservedAtMs = 1_000L,
                armedAtMs = 1_220L
            )
        )
        assertEquals(
            320L,
            IndicatorRoundTimingPolicy.elapsedMs(
                nowMs = 1_320L,
                startAtMs = 1_000L
            )
        )
    }

    @Test
    fun fallsBackToArmTimeWhenNoValidEarlierObservationExists() {
        assertEquals(
            1_220L,
            IndicatorRoundTimingPolicy.roundStartAtMs(
                firstLiveObservedAtMs = 0L,
                armedAtMs = 1_220L
            )
        )
        assertEquals(
            1_220L,
            IndicatorRoundTimingPolicy.roundStartAtMs(
                firstLiveObservedAtMs = 1_300L,
                armedAtMs = 1_220L
            )
        )
    }

    @Test
    fun elapsedTimeNeverBecomesNegative() {
        assertEquals(
            0L,
            IndicatorRoundTimingPolicy.elapsedMs(nowMs = 900L, startAtMs = 1_000L)
        )
    }
}
