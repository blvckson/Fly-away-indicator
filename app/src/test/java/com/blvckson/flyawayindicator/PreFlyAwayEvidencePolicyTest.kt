package com.blvckson.flyawayindicator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreFlyAwayEvidencePolicyTest {
    private fun evaluate(
        lateFlightRegion: Boolean = true,
        aboveRoundBaseline: Boolean = true,
        roundElapsedMs: Long = PreFlyAwayEvidencePolicy.MIN_ROUND_ELAPSED_MS,
        trend: Double = 0.35,
        baselineRise: Double = 0.20,
        candidate: Double = 0.40,
        baselineScore: Double = 0.05,
        smoothedPreScore: Double = 0.35,
        planeEvidence: Boolean = true,
        visualEvidence: Boolean = true,
        movementEvidence: Boolean = true,
        evidenceCount: Int = 3,
        pairedEvidence: Boolean = true
    ) = PreFlyAwayEvidencePolicy.isLateFlightMultiSignal(
        lateFlightRegion, aboveRoundBaseline, roundElapsedMs, trend, baselineRise, candidate,
        baselineScore, smoothedPreScore, planeEvidence, visualEvidence,
        movementEvidence, evidenceCount, pairedEvidence
    )

    @Test
    fun acceptsCurvedLateFlightWithPlaneMovementAndTrendEvidence() {
        assertTrue(evaluate(visualEvidence = false, trend = 0.276, evidenceCount = 2))
    }

    @Test
    fun acceptsSceneCorroborationWithSlightlyLowerTrend() {
        assertTrue(evaluate(visualEvidence = true, trend = 0.18))
    }

    @Test
    fun rejectsWeakTrendWhenSceneEvidenceIsAbsent() {
        assertFalse(evaluate(visualEvidence = false, trend = 0.17))
        assertFalse(evaluate(visualEvidence = false, trend = 0.21))
    }

    @Test
    fun rejectsLateFlightFallbackBeforeMinimumRoundElapsedTimeButAllowsValidatedEarlyLateFlight() {
        assertFalse(evaluate(roundElapsedMs = 1_199L))
        assertTrue(evaluate(roundElapsedMs = 1_200L))
        assertTrue(evaluate(roundElapsedMs = 2_000L))
    }

    @Test
    fun rejectsEvidenceBeforeAircraftReachesLateFlightRegion() {
        assertFalse(evaluate(lateFlightRegion = false))
    }

    @Test
    fun rejectsEvidenceWithoutARisingBaseline() {
        assertFalse(evaluate(aboveRoundBaseline = false))
        assertFalse(evaluate(baselineRise = 0.04))
    }

    @Test
    fun rejectsWeakSmoothedScoreOrBaselineRise() {
        assertFalse(evaluate(smoothedPreScore = 0.25))
        assertFalse(evaluate(baselineRise = 0.054))
    }

    @Test
    fun requiresPlaneMovementAndPairedEvidence() {
        assertFalse(evaluate(planeEvidence = false))
        assertFalse(evaluate(movementEvidence = false))
        assertFalse(evaluate(evidenceCount = 1))
        assertFalse(evaluate(pairedEvidence = false))
    }

    @Test
    fun respectsAdaptiveCandidateFloor() {
        assertFalse(evaluate(candidate = 0.24))
        assertFalse(evaluate(candidate = 0.20, baselineScore = 0.20))
    }
}
