package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorEvidenceContinuityTest {
    @Test
    fun shortDropoutRetainsButDecaysEvidence() {
        val continuity = IndicatorEvidenceContinuity()
        continuity.markMissing(1_000L)

        val recovery = continuity.recover(1_600L)

        assertNotNull(recovery)
        assertEquals(600L, recovery!!.gapMs)
        assertFalse(recovery.shouldResetTemporalEvidence)
        assertTrue(recovery.scoreRetention in 0.0..1.0)
        assertTrue(recovery.scoreRetention < 1.0)
        assertEquals(1, recovery.holdDecaySteps)
        assertNull(continuity.recover(1_700L))
    }

    @Test
    fun repeatedMissingFramesDoNotRestartTheGapClock() {
        val continuity = IndicatorEvidenceContinuity()
        continuity.markMissing(2_000L)
        continuity.markMissing(2_200L)
        continuity.markMissing(2_400L)

        val recovery = continuity.recover(2_700L)

        assertNotNull(recovery)
        assertEquals(700L, recovery!!.gapMs)
    }

    @Test
    fun longDropoutStartsANewTemporalEvidenceEpoch() {
        val continuity = IndicatorEvidenceContinuity()
        continuity.markMissing(5_000L)

        val recovery = continuity.recover(6_501L)

        assertNotNull(recovery)
        assertEquals(1_501L, recovery!!.gapMs)
        assertTrue(recovery.shouldResetTemporalEvidence)
        assertEquals(0.0, recovery.scoreRetention, 0.0)
    }

    @Test
    fun lifecycleResetDiscardsAnyPendingDropout() {
        val continuity = IndicatorEvidenceContinuity()
        continuity.markMissing(8_000L)
        continuity.reset()

        assertNull(continuity.recover(8_500L))
    }
}
