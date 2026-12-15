package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Regression coverage for the per-round visual-evidence recovery window.
class IndicatorEvidenceContinuityTest {
    @Test
    fun shortDropoutRetainsButDecaysEvidence() {
        val continuity = IndicatorEvidenceContinuity()
        continuity.markMissing(1_000L)

        val recovery = continuity.recover(1_600L)

        val actual = requireNotNull(recovery)
        assertEquals(600L, actual.gapMs)
        assertFalse(actual.shouldResetTemporalEvidence)
        assertTrue(actual.scoreRetention in 0.0..1.0)
        assertTrue(actual.scoreRetention < 1.0)
        assertEquals(1, actual.holdDecaySteps)
        assertNull(continuity.recover(1_700L))
    }

    @Test
    fun repeatedMissingFramesDoNotRestartTheGapClock() {
        val continuity = IndicatorEvidenceContinuity()
        continuity.markMissing(2_000L)
        continuity.markMissing(2_200L)
        continuity.markMissing(2_400L)

        val recovery = continuity.recover(2_700L)

        val actual = requireNotNull(recovery)
        assertEquals(700L, actual.gapMs)
    }

    @Test
    fun delayedFrameDecaysOneConfirmationInsteadOfErasingTheHold() {
        val continuity = IndicatorEvidenceContinuity()
        assertEquals(1, continuity.holdDecayStepsForGap(600L))
        assertEquals(1, continuity.holdDecayStepsForGap(700L))
        assertEquals(1, continuity.holdDecayStepsForGap(1_000L))
        assertEquals(2, continuity.holdDecayStepsForGap(1_001L))
        assertEquals(2, continuity.holdDecayStepsForGap(1_500L))
    }

    @Test
    fun longDropoutStartsANewTemporalEvidenceEpoch() {
        val continuity = IndicatorEvidenceContinuity()
        continuity.markMissing(5_000L)

        val recovery = continuity.recover(6_501L)

        val actual = requireNotNull(recovery)
        assertEquals(1_501L, actual.gapMs)
        assertTrue(actual.shouldResetTemporalEvidence)
        assertEquals(0.0, actual.scoreRetention, 0.0)
        assertEquals(Int.MAX_VALUE, actual.holdDecaySteps)
    }

    @Test
    fun lifecycleResetDiscardsAnyPendingDropout() {
        val continuity = IndicatorEvidenceContinuity()
        continuity.markMissing(8_000L)
        continuity.reset()

        assertNull(continuity.recover(8_500L))
    }
}
