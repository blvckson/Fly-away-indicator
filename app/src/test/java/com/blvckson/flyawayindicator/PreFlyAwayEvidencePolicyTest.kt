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
    fun rejectsLateFlightFallbackBeforeMinimumRoundElapsedTime() {
        assertFalse(evaluate(roundElapsedMs = 4_799L))
        assertTrue(evaluate(roundElapsedMs = 4_800L))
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

    @Test
    fun acceptsCorroboratedFastShortFlightEvidenceWithinEarlyWindow() {
        assertTrue(
            PreFlyAwayEvidencePolicy.isFastShortRoundSignal(
                roundElapsedMs = 134L,
                trend = 0.35055,
                candidate = 0.397,
                central = 0.22316,
                measuredMovement = 0.17137,
                planeMotionScore = 0.75,
                planeEvidence = true,
                evidenceCount = 3,
                pairedEvidence = true
            )
        )
        assertTrue(
            PreFlyAwayEvidencePolicy.isFastShortRoundSignal(
                roundElapsedMs = 397L,
                trend = 0.43505,
                candidate = 0.412,
                central = 0.11471,
                measuredMovement = 0.21696,
                planeMotionScore = 0.75,
                planeEvidence = true,
                evidenceCount = 3,
                pairedEvidence = true
            )
        )
    }

    @Test
    fun fastShortPathRejectsWeakUnpairedOrLateEvidence() {
        fun evaluate(
            roundElapsedMs: Long = 397L,
            trend: Double = 0.43505,
            candidate: Double = 0.412,
            central: Double = 0.11471,
            movement: Double = 0.21696,
            planeMotion: Double = 0.75,
            planeEvidence: Boolean = true,
            evidenceCount: Int = 3,
            paired: Boolean = true
        ) = PreFlyAwayEvidencePolicy.isFastShortRoundSignal(
            roundElapsedMs, trend, candidate, central, movement,
            planeMotion, planeEvidence, evidenceCount, paired
        )

        assertFalse(evaluate(roundElapsedMs = 99L))
        assertFalse(evaluate(roundElapsedMs = 701L))
        assertFalse(evaluate(trend = 0.3499))
        assertFalse(evaluate(candidate = 0.3799))
        assertFalse(evaluate(central = 0.1099))
        assertFalse(evaluate(movement = 0.1499))
        assertFalse(evaluate(planeMotion = 0.6999))
        assertFalse(evaluate(planeEvidence = false))
        assertFalse(evaluate(evidenceCount = 2))
        assertFalse(evaluate(paired = false))
    }


    @Test
    fun immediateFastShortPathAcceptsTheCorroboratedSingleEarlyObservation() {
        assertTrue(
            PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                roundElapsedMs = 219L,
                glyphVerified = true,
                trend = 0.42182,
                candidate = 0.388413,
                central = 0.13474,
                measuredMovement = 0.11009,
                planeMotionScore = 0.50,
                planeEvidence = true,
                evidenceCount = 3,
                pairedEvidence = true
            )
        )
    }

    @Test
    fun immediateFastShortPathRejectsTheLongRoundFalseStartAndWeakEvidence() {
        fun evaluate(
            elapsed: Long = 219L,
            glyph: Boolean = true,
            trend: Double = 0.42182,
            candidate: Double = 0.388413,
            central: Double = 0.13474,
            movement: Double = 0.11009,
            motion: Double = 0.50,
            plane: Boolean = true,
            signals: Int = 3,
            paired: Boolean = true
        ) = PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
            elapsed, glyph, trend, candidate, central, movement,
            motion, plane, signals, paired
        )

        assertFalse(evaluate(glyph = false))
        assertFalse(evaluate(elapsed = 149L))
        assertFalse(evaluate(elapsed = 301L))
        assertFalse(evaluate(trend = 0.3999))
        assertFalse(evaluate(candidate = 0.3799))
        assertFalse(evaluate(central = 0.1299))
        assertFalse(evaluate(movement = 0.0999))
        assertFalse(evaluate(motion = 0.4999))
        assertFalse(evaluate(plane = false))
        assertFalse(evaluate(signals = 2))
        assertFalse(evaluate(paired = false))
    }

}
