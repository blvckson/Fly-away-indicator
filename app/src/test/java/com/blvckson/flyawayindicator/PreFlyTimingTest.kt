package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreFlyTimingTest {
    @Test
    fun openingBaselineCollectsFourIndependentSamples() {
        assertTrue(PreFlyTiming.shouldCollectOpeningBaseline(0))
        assertTrue(PreFlyTiming.shouldCollectOpeningBaseline(1))
        assertTrue(PreFlyTiming.shouldCollectOpeningBaseline(2))
        assertTrue(PreFlyTiming.shouldCollectOpeningBaseline(3))
        assertFalse(PreFlyTiming.shouldCollectOpeningBaseline(4))
        assertFalse(PreFlyTiming.shouldCollectOpeningBaseline(12))
    }

    @Test
    fun ultraShortRoundCanEnterEarlyPathWithMeasuredButSmallerAircraftTravel() {
        assertTrue(PreFlyTiming.isUltraShortPathReady(
            roundElapsedMs = 650L,
            baselineSampleCount = 2,
            roundFrameCount = 7,
            flightProgress = 0.009
        ))
        assertFalse(PreFlyTiming.isUltraShortPathReady(
            roundElapsedMs = 200L,
            baselineSampleCount = 2,
            roundFrameCount = 7,
            flightProgress = 0.009
        ))
        assertFalse(PreFlyTiming.isUltraShortPathReady(
            roundElapsedMs = 650L,
            baselineSampleCount = 2,
            roundFrameCount = 7,
            flightProgress = 0.004
        ))
        assertFalse(PreFlyTiming.isUltraShortPathReady(
            roundElapsedMs = 2_501L,
            baselineSampleCount = 2,
            roundFrameCount = 7,
            flightProgress = 0.039
        ))
    }

    @Test
    fun ultraShortPathCanEvaluateAfterFourLiveSamplesButNotThree() {
        assertTrue(PreFlyTiming.isUltraShortPathReady(
            roundElapsedMs = 550L,
            baselineSampleCount = 4,
            roundFrameCount = 4,
            flightProgress = 0.12
        ))
        assertFalse(PreFlyTiming.isUltraShortPathReady(
            roundElapsedMs = 550L,
            baselineSampleCount = 4,
            roundFrameCount = 3,
            flightProgress = 0.12
        ))
    }

    @Test
    fun rollingBaselineGrowthDoesNotDisableShortRoundPaths() {
        // After four opening samples, the same deque stores rolling samples.
        // Its larger size must not switch off ultra-short or fast-short readiness.
        assertTrue(PreFlyTiming.isUltraShortPathReady(
            roundElapsedMs = 650L,
            baselineSampleCount = 5,
            roundFrameCount = 7,
            flightProgress = 0.009
        ))
        assertTrue(PreFlyTiming.isUltraShortPathReady(
            roundElapsedMs = 650L,
            baselineSampleCount = 12,
            roundFrameCount = 7,
            flightProgress = 0.009
        ))
        assertTrue(PreFlyTiming.isFastShortPathReady(
            isLongRound = false,
            baselineSampleCount = 12,
            roundFrameCount = 5,
            flightProgress = 0.08
        ))
        assertFalse(PreFlyTiming.isFastShortPathReady(
            isLongRound = true,
            baselineSampleCount = 12,
            roundFrameCount = 5,
            flightProgress = 0.08
        ))
    }

    @Test
    fun normalShortAndMediumPathBecomesReachableAfterOpeningCalibration() {
        assertTrue(PreFlyTiming.isNormalPathReady(
            isLongRound = false,
            baselineReady = true,
            baselineSampleCount = 4,
            roundFrameCount = 8,
            flightProgress = 0.18
        ))
        assertFalse(PreFlyTiming.isNormalPathReady(
            isLongRound = false,
            baselineReady = true,
            baselineSampleCount = 2,
            roundFrameCount = 8,
            flightProgress = 0.18
        ))
        assertFalse(PreFlyTiming.isNormalPathReady(
            isLongRound = false,
            baselineReady = true,
            baselineSampleCount = 4,
            roundFrameCount = 8,
            flightProgress = 0.17
        ))
    }

    @Test
    fun medianBaselineIgnoresOneLargeOpeningSpike() {
        assertEquals(0.115, PreFlyTiming.medianBaseline(listOf(0.10, 0.11, 0.12, 0.99)), 0.000001)
    }

    @Test
    fun candidateIncludesTheNewMultiplierAppearanceChannel() {
        val score = PreFlyTiming.candidate(
            PreFlySignals(trend = 0.70, central = 0.50, plane = 0.80, movement = 0.40)
        )
        assertEquals(0.52976, score, 0.000001)
    }

    @Test
    fun eachSignalHasAnIndependentZeroToOneHundredIndex() {
        val scores = PreFlyTiming.signalScores(
            PreFlySignals(
                trend = 1.0, central = 1.0, plane = 1.0, movement = 1.0, multiplier = 1.0
            )
        )
        assertEquals(100, scores.trend)
        assertEquals(100, scores.central)
        assertEquals(100, scores.aircraft)
        assertEquals(100, scores.movement)
        assertEquals(100, scores.multiplier)
        assertEquals(100, scores.combined)
    }

    @Test
    fun neutralTrendIsReportedAsFiftyNotMisrepresentedAsFullEvidence() {
        val scores = PreFlyTiming.signalScores(
            PreFlySignals(trend = 0.5, central = 0.0, plane = 0.0, movement = 0.0)
        )
        assertEquals(50, scores.trend)
        assertEquals(16, scores.combined)
    }

    @Test
    fun preFlyRequiresBaselineRiseAndCorroboratingSignals() {
        val strong = PreFlySignals(trend = 0.72, central = 0.20, plane = 0.50, movement = 0.20)
        val candidate = PreFlyTiming.candidate(strong)
        assertTrue(PreFlyTiming.isEvidence(strong, candidate, 0.55, 0.30))
    }

    @Test
    fun fastCalibrationStillRequiresThreeIndependentSignals() {
        val strong = PreFlySignals(trend = 0.90, central = 0.80, plane = 0.70, movement = 0.80)
        val candidate = PreFlyTiming.candidate(strong)
        assertTrue(PreFlyTiming.isEvidence(strong, candidate, 0.80, 0.50, baselineSampleCount = 2))

        val weak = PreFlySignals(trend = 0.95, central = 0.05, plane = 0.05, movement = 0.05)
        assertFalse(PreFlyTiming.isEvidence(
            weak, PreFlyTiming.candidate(weak), 0.80, 0.10, baselineSampleCount = 2
        ))
    }

    @Test
    fun launchFramesCannotTriggerTheShortRoundFallback() {
        val strong = PreFlySignals(trend = 0.90, central = 0.80, plane = 0.70, movement = 0.80)
        val candidate = PreFlyTiming.candidate(strong)
        assertFalse(PreFlyTiming.isEvidence(
            strong, candidate, 0.80, 0.50,
            baselineSampleCount = 2, roundFrameCount = 3, flightProgress = 0.20
        ))
        assertFalse(PreFlyTiming.isEvidence(
            strong, candidate, 0.80, 0.50,
            baselineSampleCount = 2, roundFrameCount = 5, flightProgress = 0.04
        ))
    }

    @Test
    fun strongShortRoundEvidenceRemainsAvailableAfterLaunchSamples() {
        val strong = PreFlySignals(trend = 0.90, central = 0.80, plane = 0.70, movement = 0.80)
        val candidate = PreFlyTiming.candidate(strong)
        assertTrue(PreFlyTiming.isEvidence(
            strong, candidate, 0.80, 0.50,
            baselineSampleCount = 2, roundFrameCount = 5, flightProgress = 0.09
        ))
        // The opening baseline deque can grow beyond four entries as it becomes
        // the rolling baseline. That must not disable the same fast-short evidence.
        assertTrue(PreFlyTiming.isEvidence(
            strong, candidate, 0.80, 0.50,
            baselineSampleCount = 8, roundFrameCount = 8, flightProgress = 0.20
        ))
    }

    @Test
    fun normalEvidenceWaitsForMeasuredFlightProgress() {
        val strong = PreFlySignals(trend = 0.72, central = 0.20, plane = 0.50, movement = 0.20)
        val candidate = PreFlyTiming.candidate(strong)
        assertFalse(PreFlyTiming.isEvidence(
            strong, candidate, 0.55, 0.30,
            baselineSampleCount = 4, roundFrameCount = 8, flightProgress = 0.10
        ))
        assertTrue(PreFlyTiming.isEvidence(
            strong, candidate, 0.55, 0.30,
            baselineSampleCount = 4, roundFrameCount = 8, flightProgress = 0.20
        ))
    }

    @Test
    fun twoVisualChangeChannelsCannotCorroborateEachOther() {
        val visualOnly = PreFlySignals(
            trend = 0.90,
            central = 0.80,
            plane = 0.0,
            movement = 0.0,
            multiplier = 0.0
        )
        val candidate = PreFlyTiming.candidate(visualOnly)
        assertFalse(
            PreFlyTiming.isEvidence(
                visualOnly, candidate, 0.80, 0.10,
                baselineSampleCount = 4,
                roundFrameCount = 12,
                flightProgress = 0.50
            )
        )
    }

    @Test
    fun multiplierAppearanceIsAnIndependentPreFlySignal() {
        val quiet = PreFlyTiming.candidate(
            PreFlySignals(trend = 0.0, central = 0.0, plane = 0.0, movement = 0.0)
        )
        val appearanceChange = PreFlyTiming.candidate(
            PreFlySignals(trend = 0.0, central = 0.0, plane = 0.0, movement = 0.0, multiplier = 1.0)
        )
        assertEquals(0.0, quiet, 0.000001)
        assertEquals(0.12, appearanceChange, 0.000001)
    }

    @Test
    fun multiplierAppearanceAloneCannotTriggerRed() {
        val signals = PreFlySignals(
            trend = 0.05, central = 0.0, plane = 0.0, movement = 0.0, multiplier = 0.85
        )
        assertEquals(1, PreFlyTiming.evidenceCount(signals))
        assertFalse(PreFlyTiming.isEvidence(
            signals, PreFlyTiming.candidate(signals), 0.8, 0.1,
            baselineSampleCount = 4, roundFrameCount = 10, flightProgress = 0.5
        ))
    }

    @Test
    fun multiplierAppearanceCanCorroborateAnotherPreFlySignal() {
        val signals = PreFlySignals(
            trend = 0.75, central = 0.0, plane = 0.0, movement = 0.0, multiplier = 0.85
        )
        val candidate = PreFlyTiming.candidate(signals)
        assertEquals(2, PreFlyTiming.evidenceCount(signals))
        assertTrue(PreFlyTiming.isEvidence(
            signals, candidate, 0.80, 0.10,
            baselineSampleCount = 4, roundFrameCount = 10, flightProgress = 0.5
        ))
    }

    @Test
    fun oneSignalCannotTriggerRed() {
        val weak = PreFlySignals(trend = 1.0, central = 0.05, plane = 0.05, movement = 0.05)
        val candidate = PreFlyTiming.candidate(weak)
        assertFalse(PreFlyTiming.isEvidence(weak, candidate, 0.80, 0.10))
    }

    @Test
    fun rollingBaselineLearnsNormalDriftButFreezesOnMultipleEarlyHints() {
        val normal = PreFlySignals(trend = 0.52, central = 0.04, plane = 0.04, movement = 0.03)
        assertTrue(PreFlyTiming.shouldLearnBaseline(0.31, 0.30, normal))

        val unusual = PreFlySignals(trend = 0.65, central = 0.12, plane = 0.12, movement = 0.03)
        assertFalse(PreFlyTiming.shouldLearnBaseline(0.33, 0.30, unusual))
    }

    @Test
    fun weakFrameDecaysHoldByOneInsteadOfClearingIt() {
        assertEquals(2, PreFlyTiming.updatedHold(3, false))
        assertEquals(4, PreFlyTiming.updatedHold(3, true))
    }

    @Test
    fun longRoundConfirmationSurvivesOneWeakCapture() {
        assertEquals(1, PreFlyTiming.updatedLongRoundHold(0, true))
        assertEquals(2, PreFlyTiming.updatedLongRoundHold(1, true))
        assertEquals(1, PreFlyTiming.updatedLongRoundHold(2, false))
        assertEquals(2, PreFlyTiming.updatedLongRoundHold(1, true))
        assertEquals(3, PreFlyTiming.updatedLongRoundHold(2, true))
        assertEquals(3, PreFlyTiming.updatedLongRoundHold(3, true))
        assertEquals(2, PreFlyTiming.requiredConfirmations(100L, 2, longRound = true))
    }

    @Test
    fun longRoundBoundaryCarriesAtMostOnePriorConfirmation() {
        assertEquals(0, PreFlyTiming.carryIntoLongRoundHold(0))
        assertEquals(1, PreFlyTiming.carryIntoLongRoundHold(1))
        assertEquals(1, PreFlyTiming.carryIntoLongRoundHold(2))
        assertEquals(1, PreFlyTiming.carryIntoLongRoundHold(8))
        assertEquals(3, PreFlyTiming.updatedLongRoundHold(8, true))
        assertEquals(2, PreFlyTiming.updatedLongRoundHold(8, false))
        assertEquals(0, PreFlyTiming.updatedLongRoundHold(1, false))
    }

    @Test
    fun confirmationAdaptsToCaptureCadenceAndSignalCorroboration() {
        assertEquals(3, PreFlyTiming.requiredConfirmations(50L, 2))
        assertEquals(2, PreFlyTiming.requiredConfirmations(100L, 2))
        assertEquals(2, PreFlyTiming.requiredConfirmations(50L, 3))
        assertEquals(2, PreFlyTiming.requiredConfirmations(220L, 4))
    }

    @Test
    fun ultraShortPathUsesTwoConfirmedFramesAtLowCaptureCadence() {
        // Ultra-short readiness already gates round age, baseline, flight progress
        // and independent corroboration before this shorter hold is used.
        assertEquals(2, PreFlyTiming.requiredConfirmations(
            frameDeltaMs = 50L,
            independentSignals = 2,
            ultraShortRound = true
        ))
        // Ordinary short/medium rounds keep their existing three-frame rule.
        assertEquals(3, PreFlyTiming.requiredConfirmations(50L, 2))
    }

    @Test
    fun longRoundPathWaitsUntilTheFourXTimeBoundary() {
        val signals = PreFlySignals(
            trend = 0.90, central = 0.30, plane = 0.65, movement = 0.55, multiplier = 0.35
        )
        val candidate = PreFlyTiming.candidate(signals)

        assertTrue(PreFlyTiming.isEvidence(
            signals, candidate, 0.55, 0.30,
            baselineSampleCount = 4,
            roundFrameCount = 180,
            flightProgress = 0.32,
            roundElapsedMs = PreFlyTiming.LONG_ROUND_THRESHOLD_MS
        ))
    }

    @Test
    fun longRoundPathStillWorksForExtremelyLongFlights() {
        val signals = PreFlySignals(
            trend = 0.90, central = 0.30, plane = 0.65, movement = 0.55, multiplier = 0.35
        )
        val candidate = PreFlyTiming.candidate(signals)

        assertTrue(PreFlyTiming.isEvidence(
            signals, candidate, 0.55, 0.30,
            baselineSampleCount = 2,
            roundFrameCount = 1_800,
            flightProgress = 0.42,
            roundElapsedMs = 180_000L
        ))
    }

    @Test
    fun longRoundCanWarnWithModestVisualAndAircraftEvidenceWithoutHighBlendedScore() {
        val signals = PreFlySignals(
            trend = 0.60, central = 0.0, plane = 0.20, movement = 0.0, multiplier = 0.0
        )
        val candidate = PreFlyTiming.candidate(signals)
        assertTrue(candidate < 0.34)

        assertTrue(PreFlyTiming.isEvidence(
            signals, candidate, 0.22, 0.20,
            baselineSampleCount = 2,
            roundFrameCount = 180,
            flightProgress = 0.08,
            roundElapsedMs = PreFlyTiming.LONG_ROUND_THRESHOLD_MS
        ))
    }

    @Test
    fun longRoundCanUseMultiplierAppearanceAsAlternativeCorroboration() {
        val signals = PreFlySignals(
            trend = 0.90, central = 0.15, plane = 0.15, movement = 0.0, multiplier = 0.20
        )
        val candidate = PreFlyTiming.candidate(signals)

        assertTrue(PreFlyTiming.isEvidence(
            signals, candidate, 0.42, 0.23,
            baselineSampleCount = 4,
            roundFrameCount = 180,
            flightProgress = 0.14,
            roundElapsedMs = PreFlyTiming.LONG_ROUND_THRESHOLD_MS
        ))
    }

    @Test
    fun longRoundRejectsVisualAndAircraftPresenceBeforeMinimumFlightProgress() {
        val signals = PreFlySignals(
            trend = 0.90, central = 0.20, plane = 0.80, movement = 0.02, multiplier = 0.0
        )
        val candidate = PreFlyTiming.candidate(signals)

        assertFalse(PreFlyTiming.isEvidence(
            signals, candidate, 0.60, 0.25,
            baselineSampleCount = 4,
            roundFrameCount = 180,
            flightProgress = 0.05,
            roundElapsedMs = PreFlyTiming.LONG_ROUND_THRESHOLD_MS
        ))
    }

    @Test
    fun longRoundRejectsAircraftPresenceWithoutIndependentVisualChange() {
        val signals = PreFlySignals(
            trend = 0.40, central = 0.05, plane = 0.80, movement = 0.02, multiplier = 0.0
        )
        assertFalse(PreFlyTiming.isEvidence(
            signals, PreFlyTiming.candidate(signals), 0.20, 0.10,
            baselineSampleCount = 4,
            roundFrameCount = 180,
            flightProgress = 0.40,
            roundElapsedMs = PreFlyTiming.LONG_ROUND_THRESHOLD_MS
        ))
    }

    @Test
    fun longRoundRequiresTwoCorroboratedConfirmations() {
        assertEquals(2, PreFlyTiming.requiredConfirmations(
            frameDeltaMs = 220L,
            independentSignals = 5,
            longRound = true
        ))
        assertEquals(1, PreFlyTiming.updatedLongRoundHold(2, false))
        assertEquals(2, PreFlyTiming.updatedLongRoundHold(1, true))
    }

    @Test
    fun shortAndMediumPathRemainsAvailableImmediatelyBeforeLongRoundBoundary() {
        val signals = PreFlySignals(
            trend = 0.72, central = 0.20, plane = 0.50, movement = 0.20
        )
        val candidate = PreFlyTiming.candidate(signals)

        assertTrue(PreFlyTiming.isEvidence(
            signals, candidate, 0.55, 0.30,
            baselineSampleCount = 4,
            roundFrameCount = 8,
            flightProgress = 0.20,
            roundElapsedMs = PreFlyTiming.LONG_ROUND_THRESHOLD_MS - 1L
        ))
    }

    @Test
    fun shortMediumDoesNotUseTheRelaxedLongRoundFallbackBeforeBoundary() {
        val signals = PreFlySignals(
            trend = 0.60, central = 0.0, plane = 0.08, movement = 0.0, multiplier = 0.0
        )
        assertFalse(PreFlyTiming.isEvidence(
            signals, PreFlyTiming.candidate(signals), 0.22, 0.20,
            baselineSampleCount = 2,
            roundFrameCount = 180,
            flightProgress = 0.08,
            roundElapsedMs = PreFlyTiming.LONG_ROUND_THRESHOLD_MS - 1L
        ))
    }



    @Test
    fun ordinaryAircraftMovementCannotCorroborateVisualChange() {
        val normalFlight = PreFlySignals(
            trend = 0.90,
            central = 0.20,
            plane = 0.01,
            movement = 0.95,
            multiplier = 0.01
        )
        assertFalse(PreFlyTiming.isEvidence(
            normalFlight,
            PreFlyTiming.candidate(normalFlight),
            smoothedScore = 0.90,
            baselineScore = 0.10,
            baselineSampleCount = 4,
            roundFrameCount = 20,
            flightProgress = 0.35,
            roundElapsedMs = 8_000L
        ))
    }

    @Test
    fun longRoundMovementAloneCannotCorroborateVisualChange() {
        val normalFlight = PreFlySignals(
            trend = 0.90,
            central = 0.20,
            plane = 0.01,
            movement = 0.95,
            multiplier = 0.01
        )
        assertFalse(PreFlyTiming.isEvidence(
            normalFlight,
            PreFlyTiming.candidate(normalFlight),
            smoothedScore = 0.90,
            baselineScore = 0.10,
            baselineSampleCount = 4,
            roundFrameCount = 180,
            flightProgress = 0.35,
            roundElapsedMs = 24_000L
        ))
    }


    @Test
    fun smallAircraftContinuityAnomalyCanCorroborateStrongShortRoundVisualChange() {
        val signals = PreFlySignals(
            trend = 0.80,
            central = 0.30,
            plane = 0.085,
            movement = 0.30,
            multiplier = 0.0
        )
        assertTrue(PreFlyTiming.evidenceCount(signals) >= 3)
        assertTrue(PreFlyTiming.isEvidence(
            signals,
            PreFlyTiming.candidate(signals),
            smoothedScore = 0.50,
            baselineScore = 0.30,
            baselineSampleCount = 3,
            roundFrameCount = 8,
            flightProgress = 0.20,
            roundElapsedMs = 1_200L
        ))
    }


    @Test
    fun longRoundRejectsNormalAircraftTrackingNoiseAsIndependentCorroboration() {
        val ordinaryFlight = PreFlySignals(
            trend = 0.90,
            central = 0.20,
            plane = 0.12,
            movement = 0.95,
            multiplier = 0.01
        )
        assertFalse(PreFlyTiming.isEvidence(
            ordinaryFlight,
            PreFlyTiming.candidate(ordinaryFlight),
            smoothedScore = 0.60,
            baselineScore = 0.10,
            baselineSampleCount = 4,
            roundFrameCount = 240,
            flightProgress = 0.40,
            roundElapsedMs = 30_000L
        ))
    }

}
