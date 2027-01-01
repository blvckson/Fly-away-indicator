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
    fun armFrameShortPortraitPathAcceptsBothValidatedRealVideoSignatures() {
        assertTrue(
            PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                roundElapsedMs = 0L,
                isPortrait = true,
                glyphVerified = true,
                planeXFraction = 0.28177,
                planeYFraction = 0.43228,
                trend = 0.32228,
                candidate = 0.43395,
                central = 0.05843,
                measuredMovement = 0.08657,
                planeMotionScore = 0.50,
                planeEvidence = true,
                evidenceCount = 3,
                pairedEvidence = true
            )
        )
        assertTrue(
            PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                roundElapsedMs = 0L,
                isPortrait = true,
                glyphVerified = true,
                planeXFraction = 0.22671,
                planeYFraction = 0.42943,
                trend = 0.96657,
                candidate = 0.57788,
                central = 0.07790,
                measuredMovement = 0.14192,
                planeMotionScore = 0.50,
                planeEvidence = true,
                evidenceCount = 3,
                pairedEvidence = true
            )
        )
    }


    @Test
    fun acceptsObservedShortRoundAtNarrowCandidateBoundary() {
        assertTrue(
            PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                roundElapsedMs = 0L,
                isPortrait = true,
                glyphVerified = true,
                planeXFraction = 0.29092,
                planeYFraction = 0.43202,
                trend = 0.40530,
                candidate = 0.4159658339935038,
                central = 0.28005,
                measuredMovement = 0.10385,
                planeMotionScore = 0.75,
                planeEvidence = true,
                evidenceCount = 3,
                pairedEvidence = true
            )
        )
        assertFalse(
            PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                roundElapsedMs = 0L,
                isPortrait = true,
                glyphVerified = true,
                planeXFraction = 0.29092,
                planeYFraction = 0.43202,
                trend = 0.40530,
                candidate = 0.3799,
                central = 0.28005,
                measuredMovement = 0.10385,
                planeMotionScore = 0.75,
                planeEvidence = true,
                evidenceCount = 3,
                pairedEvidence = true
            )
        )
    }


    @Test
    fun armFrameShortPortraitPathAcceptsObservedAndroid81CaptureVariations() {
        fun evaluate(
            elapsed: Long,
            x: Double,
            y: Double,
            trend: Double,
            candidate: Double,
            central: Double,
            movement: Double,
            planeMotion: Double
        ) = PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
            roundElapsedMs = elapsed,
            isPortrait = true,
            glyphVerified = true,
            planeXFraction = x,
            planeYFraction = y,
            trend = trend,
            candidate = candidate,
            central = central,
            measuredMovement = movement,
            planeMotionScore = planeMotion,
            planeEvidence = true,
            evidenceCount = 3,
            pairedEvidence = true
        )

        // Run 793, 12-31: first sample at arm, movement 0.06253, candidate 0.38188.
        assertTrue(evaluate(0L, 0.28177, 0.43228, 0.36632, 0.381884, 0.23439, 0.06253, 0.50))
        // Run 791: arm-frame sample, movement 0.10385, candidate 0.41597.
        assertTrue(evaluate(0L, 0.29092, 0.43202, 0.40530, 0.415966, 0.28005, 0.10385, 0.75))
        // Run 792: first metric sample 127ms after arm, movement 0.17172.
        assertTrue(evaluate(127L, 0.29092, 0.43202, 0.53712, 0.464698, 0.22316, 0.17172, 0.75))

        assertFalse(evaluate(0L, 0.28177, 0.43228, 0.36632, 0.3799, 0.23439, 0.06253, 0.50))
        assertFalse(evaluate(0L, 0.28177, 0.43228, 0.36632, 0.381884, 0.23439, 0.0499, 0.50))
        assertFalse(evaluate(0L, 0.28177, 0.43228, 0.36632, 0.381884, 0.23439, 0.2001, 0.50))
        assertFalse(evaluate(151L, 0.28177, 0.43228, 0.36632, 0.381884, 0.23439, 0.06253, 0.50))
    }

    @Test
    fun acceptsVerifiedFirstFrameWithExplicitChartAndAircraftCorroboration() {
        assertTrue(
            PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                roundElapsedMs = 0L,
                isPortrait = true,
                glyphVerified = true,
                planeXFraction = 0.28177,
                planeYFraction = 0.43228,
                trend = 0.36632,
                candidate = 0.381884,
                central = 0.23439,
                measuredMovement = 0.06253,
                planeMotionScore = 0.50,
                planeEvidence = true,
                evidenceCount = 2,
                pairedEvidence = false,
                planeChartCorroboration = true
            )
        )
    }

    @Test
    fun rejectsTwoSignalFirstFrameWithoutExplicitChartAircraftPair() {
        assertFalse(
            PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                roundElapsedMs = 0L,
                isPortrait = true,
                glyphVerified = true,
                planeXFraction = 0.28177,
                planeYFraction = 0.43228,
                trend = 0.36632,
                candidate = 0.381884,
                central = 0.23439,
                measuredMovement = 0.06253,
                planeMotionScore = 0.50,
                planeEvidence = true,
                evidenceCount = 2,
                pairedEvidence = false,
                planeChartCorroboration = false
            )
        )
    }


    @Test
    fun narrowSecondPortraitBandKeepsObservedShortRoundsAndRejectsLongLookalikes() {
        fun evaluate(
            x: Double,
            y: Double,
            trend: Double,
            candidate: Double,
            central: Double,
            movement: Double
        ) = PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
            roundElapsedMs = 0L,
            isPortrait = true,
            glyphVerified = true,
            planeXFraction = x,
            planeYFraction = y,
            trend = trend,
            candidate = candidate,
            central = central,
            measuredMovement = movement,
            planeMotionScore = 0.50,
            planeEvidence = true,
            evidenceCount = 4,
            pairedEvidence = true
        )

        // Short completed rounds with independently observed 350–2,000ms leads.
        assertTrue(evaluate(0.230885, 0.428801, 0.781505, 0.535676, 0.177611, 0.144126)) // C-R14
        assertTrue(evaluate(0.219940, 0.431268, 0.709488, 0.506277, 0.196246, 0.108010)) // C-R17
        assertTrue(evaluate(0.217326, 0.431633, 0.663985, 0.501307, 0.204393, 0.150993)) // C-R23
        assertTrue(evaluate(0.205321, 0.431827, 0.674116, 0.507648, 0.224949, 0.140808)) // C-R31

        // Longer rounds with the same approximate aircraft location must not
        // trigger on their early arming frame; all were >2,000ms before FLEW AWAY.
        assertFalse(evaluate(0.230356, 0.429881, 0.712364, 0.514484, 0.170970, 0.168181)) // C-R07, movement too high
        assertFalse(evaluate(0.212643, 0.431794, 0.671316, 0.498870, 0.227156, 0.103086)) // C-R12
        assertFalse(evaluate(0.212867, 0.431627, 0.665486, 0.499638, 0.202041, 0.143515)) // C-R15
        assertFalse(evaluate(0.208274, 0.432156, 0.593485, 0.504542, 0.340807, 0.132245)) // C-R18
        assertFalse(evaluate(0.206351, 0.432451, 0.564312, 0.494294, 0.346903, 0.126750)) // C-R24
        assertFalse(evaluate(0.219742, 0.431187, 0.630913, 0.487972, 0.205543, 0.143238)) // C-R27
        assertFalse(evaluate(0.227051, 0.431373, 0.587663, 0.511704, 0.356151, 0.157588)) // C-R29
        assertFalse(evaluate(0.204912, 0.432510, 0.587098, 0.494997, 0.352223, 0.086854)) // C-R39
    }


    @Test
    fun acceptsEarlierCorroboratedPortraitFrameBeforeStandardMovementFloor() {
        assertTrue(
            PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                roundElapsedMs = 0L,
                isPortrait = true,
                glyphVerified = true,
                planeXFraction = 0.26974,
                planeYFraction = 0.43150,
                trend = 0.34969,
                candidate = 0.35503,
                central = 0.17802,
                measuredMovement = 0.02916,
                planeMotionScore = 0.50,
                planeEvidence = true,
                evidenceCount = 2,
                pairedEvidence = false,
                planeChartCorroboration = true
            )
        )
        assertFalse(
            PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                roundElapsedMs = 0L,
                isPortrait = true,
                glyphVerified = true,
                planeXFraction = 0.26974,
                planeYFraction = 0.43150,
                trend = 0.34969,
                candidate = 0.3499,
                central = 0.17802,
                measuredMovement = 0.02916,
                planeMotionScore = 0.50,
                planeEvidence = true,
                evidenceCount = 2,
                pairedEvidence = false,
                planeChartCorroboration = true
            )
        )
        assertFalse(
            PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                roundElapsedMs = 0L,
                isPortrait = true,
                glyphVerified = true,
                planeXFraction = 0.26974,
                planeYFraction = 0.43150,
                trend = 0.34969,
                candidate = 0.35503,
                central = 0.17802,
                measuredMovement = 0.02916,
                planeMotionScore = 0.50,
                planeEvidence = true,
                evidenceCount = 2,
                pairedEvidence = false,
                planeChartCorroboration = false
            )
        )
    }

    @Test
    fun armFrameShortPortraitPathRejectsKnownLongRoundLookalikes() {
        fun evaluate(
            x: Double = 0.21287,
            y: Double = 0.43163,
            trend: Double = 0.66549,
            candidate: Double = 0.47065,
            central: Double = 0.07924,
            movement: Double = 0.14570,
            portrait: Boolean = true,
            glyph: Boolean = true,
            planeMotion: Double = 0.50,
            evidence: Int = 3,
            paired: Boolean = true
        ) = PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
            roundElapsedMs = 0L,
            isPortrait = portrait,
            glyphVerified = glyph,
            planeXFraction = x,
            planeYFraction = y,
            trend = trend,
            candidate = candidate,
            central = central,
            measuredMovement = movement,
            planeMotionScore = planeMotion,
            planeEvidence = true,
            evidenceCount = evidence,
            pairedEvidence = paired
        )

        assertFalse(evaluate()) // 4.15x lookalike
        assertFalse(evaluate(candidate = 0.44008)) // 2.56x lookalike
        assertFalse(evaluate(candidate = 0.46140, movement = 0.08111)) // 3.45x lookalike
        assertFalse(evaluate(candidate = 0.45687, movement = 0.14333)) // 2.12x lookalike
        assertFalse(evaluate(y = 0.44645)) // 8.83x portrait round
        assertFalse(evaluate(y = 0.44396)) // 1.28x portrait round
        assertFalse(evaluate(movement = 0.18115)) // 5.87x moving too quickly
        assertFalse(evaluate(portrait = false))
        assertFalse(evaluate(glyph = false))
        assertFalse(evaluate(planeMotion = 0.49))
        assertFalse(evaluate(evidence = 2))
        assertFalse(evaluate(paired = false))
        assertFalse(evaluate(x = 0.31))
        assertFalse(evaluate(y = 0.4199))
    }

    @Test
    fun acceptsObservedLongRoundWhenTheOpeningBaselineWasAlreadyElevated() {
        // Android 8.1 replay B_R01_12p75x_smoke: at 8.287s of video,
        // trend=0.62592, candidate=0.45410, baseline=0.47827,
        // smoothed pre-score≈0.415, and all four independent signal groups agree.
        assertTrue(
            PreFlyAwayEvidencePolicy.isLateFlightTrendContinuationSignal(
                lateFlightRegion = true,
                roundElapsedMs = 6_203L,
                trend = 0.62592,
                candidate = 0.454104,
                baselineScore = 0.478267,
                baselineRise = -0.024162,
                smoothedPreScore = 0.415,
                planeEvidence = true,
                movementEvidence = true,
                evidenceCount = 4,
                pairedEvidence = true
            )
        )
    }

    @Test
    fun lateFlightTrendContinuationRejectsWeakOrUncorroboratedEvidence() {
        fun evaluate(
            lateFlightRegion: Boolean = true,
            elapsed: Long = 6_203L,
            trend: Double = 0.62592,
            candidate: Double = 0.454104,
            baseline: Double = 0.478267,
            rise: Double = -0.024162,
            smoothed: Double = 0.415,
            plane: Boolean = true,
            movement: Boolean = true,
            signals: Int = 4,
            paired: Boolean = true
        ) = PreFlyAwayEvidencePolicy.isLateFlightTrendContinuationSignal(
            lateFlightRegion, elapsed, trend, candidate, baseline, rise,
            smoothed, plane, movement, signals, paired
        )

        assertFalse(evaluate(lateFlightRegion = false))
        assertFalse(evaluate(elapsed = PreFlyAwayEvidencePolicy.MIN_ROUND_ELAPSED_MS - 1))
        assertFalse(evaluate(trend = 0.5999))
        assertFalse(evaluate(candidate = 0.4303))
        assertFalse(evaluate(baseline = 0.50, candidate = 0.4499))
        assertFalse(evaluate(rise = -0.0501))
        assertFalse(evaluate(smoothed = 0.2599))
        assertFalse(evaluate(plane = false))
        assertFalse(evaluate(movement = false))
        assertFalse(evaluate(signals = 2))
        assertFalse(evaluate(paired = false))
    }

}
