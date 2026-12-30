package com.blvckson.flyawayindicator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreFlyEvidenceContinuityTest {
    @Test
    fun oneMissedFrameDoesNotRestartTheEvidenceWindow() {
        val continuity = PreFlyEvidenceContinuity()

        assertFalse(continuity.observe(true, 1_000L))
        assertFalse(continuity.observe(false, 1_200L))
        assertTrue(continuity.observe(true, 1_400L))
    }

    @Test
    fun strongEvidenceStillRequiresTwoSeparateObservations() {
        val continuity = PreFlyEvidenceContinuity()

        assertFalse(continuity.observe(true, 1_000L, strongSignal = true))
        assertTrue(continuity.observe(true, 1_200L, strongSignal = true))
    }

    @Test
    fun corroboratedLateFlightEvidenceSurvivesOneMissedSample() {
        val continuity = PreFlyEvidenceContinuity()

        assertFalse(continuity.observe(true, 1_000L, strongSignal = true))
        assertFalse(continuity.observe(false, 1_100L, strongSignal = true))
        // Two strict late-flight positives 214ms apart must confirm even when
        // one intermediate detector sample does not satisfy the gate.
        assertTrue(continuity.observe(true, 1_214L, strongSignal = true))
    }

    @Test
    fun aSingleStrongFrameCannotTriggerAWarning() {
        val continuity = PreFlyEvidenceContinuity()

        assertFalse(continuity.observe(true, 1_000L, strongSignal = true))
        assertFalse(continuity.observe(false, 1_500L, strongSignal = true))
    }

    @Test
    fun evidenceAfterAnExpiredGapStartsANewSequence() {
        val continuity = PreFlyEvidenceContinuity()

        assertFalse(continuity.observe(true, 1_000L))
        assertFalse(continuity.observe(false, 1_700L))
        assertFalse(continuity.observe(true, 1_800L))
        assertFalse(continuity.observe(true, 2_000L))
        assertTrue(continuity.observe(true, 2_200L))
    }

    @Test
    fun evidenceCannotAccumulateOutsideItsTimeWindow() {
        val continuity = PreFlyEvidenceContinuity()

        assertFalse(continuity.observe(true, 1_000L))
        assertFalse(continuity.observe(false, 1_600L))
        assertFalse(continuity.observe(true, 2_000L))
        assertFalse(continuity.observe(true, 2_200L))
        assertTrue(continuity.observe(true, 2_400L))
    }

    @Test
    fun resetPreventsEvidenceFromLeakingIntoTheNextRound() {
        val continuity = PreFlyEvidenceContinuity()

        assertFalse(continuity.observe(true, 1_000L))
        continuity.reset()
        assertFalse(continuity.observe(true, 1_200L))
        assertFalse(continuity.observe(true, 1_400L))
    }
}
