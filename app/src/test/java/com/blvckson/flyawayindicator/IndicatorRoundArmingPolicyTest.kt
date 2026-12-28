package com.blvckson.flyawayindicator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorRoundArmingPolicyTest {
    @Test
    fun oneVerifiedWhiteChartMultiplierArmsWithoutWaitingForAircraftTrack() {
        assertTrue(
            IndicatorRoundArmingPolicy.shouldArm(
                verifiedChartMultiplier = true,
                movingAircraftLive = false,
                stableMovingSamples = 0,
                movingCandidateSinceMs = 0L,
                nowMs = 1_000L,
                endConfirmed = false,
                endCooldownUntilMs = 0L
            )
        )
    }

    @Test
    fun movingAircraftFallbackStillRequiresTwoSamplesAndFourHundredMilliseconds() {
        fun evaluate(samples: Int, now: Long) =
            IndicatorRoundArmingPolicy.shouldArm(
                verifiedChartMultiplier = false,
                movingAircraftLive = true,
                stableMovingSamples = samples,
                movingCandidateSinceMs = 1_000L,
                nowMs = now,
                endConfirmed = false,
                endCooldownUntilMs = 0L
            )

        assertFalse(evaluate(samples = 1, now = 1_500L))
        assertFalse(evaluate(samples = 2, now = 1_399L))
        assertTrue(evaluate(samples = 2, now = 1_400L))
    }

    @Test
    fun unverifiedOrStaleVisualsCannotArmTheRound() {
        assertFalse(
            IndicatorRoundArmingPolicy.shouldArm(
                verifiedChartMultiplier = false,
                movingAircraftLive = false,
                stableMovingSamples = 8,
                movingCandidateSinceMs = 1_000L,
                nowMs = 2_000L,
                endConfirmed = false,
                endCooldownUntilMs = 0L
            )
        )
    }

    @Test
    fun endMarkerAlwaysBlocksArming() {
        assertFalse(
            IndicatorRoundArmingPolicy.shouldArm(
                verifiedChartMultiplier = true,
                movingAircraftLive = true,
                stableMovingSamples = 8,
                movingCandidateSinceMs = 1_000L,
                nowMs = 2_000L,
                endConfirmed = true,
                endCooldownUntilMs = 0L
            )
        )
    }

    @Test
    fun endCooldownBlocksArmingUntilTheCooldownExpires() {
        fun evaluate(now: Long) =
            IndicatorRoundArmingPolicy.shouldArm(
                verifiedChartMultiplier = true,
                movingAircraftLive = false,
                stableMovingSamples = 0,
                movingCandidateSinceMs = 0L,
                nowMs = now,
                endConfirmed = false,
                endCooldownUntilMs = 1_350L
            )

        assertFalse(evaluate(1_349L))
        assertTrue(evaluate(1_350L))
    }
}
