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
    fun acceptsCorroboratedLateFlightCurveWithCentralSceneEvidence() {
        assertTrue(evaluate(visualEvidence = true, trend = 0.42))
    }

    @Test
    fun acceptsStrongTrendWhenCentralBrightnessBrieflyDrops() {
        // The replay had the plane and movement signals on consecutive samples;
        // central brightness dipped below threshold on the second sample while
        // the independent trend signal strengthened.
        assertTrue(evaluate(visualEvidence = false, trend = 0.60))
    }

    @Test
    fun rejectsSceneDropWithoutStrongTrend() {
        assertFalse(evaluate(visualEvidence = false, trend = 0.42))
    }

    @Test
    fun rejectsLateFlightFallbackBeforeMinimumRoundElapsedTime() {
        assertFalse(evaluate(roundElapsedMs = PreFlyAwayEvidencePolicy.MIN_ROUND_ELAPSED_MS - 1L))
        assertTrue(evaluate(roundElapsedMs = PreFlyAwayEvidencePolicy.MIN_ROUND_ELAPSED_MS))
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
    fun rejectsWeakTrendOrSmoothedScore() {
        assertFalse(evaluate(trend = 0.29))
        assertFalse(evaluate(smoothedPreScore = 0.25))
    }

    @Test
    fun requiresPlaneMovementAndThreeIndependentSignals() {
        assertFalse(evaluate(planeEvidence = false))
        assertFalse(evaluate(movementEvidence = false))
        assertFalse(evaluate(evidenceCount = 2))
        assertFalse(evaluate(pairedEvidence = false))
    }

    @Test
    fun respectsAdaptiveCandidateFloor() {
        assertFalse(evaluate(candidate = 0.24))
        assertFalse(evaluate(candidate = 0.20, baselineScore = 0.20))
    }
}
