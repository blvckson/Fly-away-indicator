package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreFlyTimingTest {
    @Test
    fun openingBaselineCollectsFourSamplesThenUsesRollingHistory() {
        for (count in 0 until PreFlyTiming.OPENING_BASELINE_SAMPLE_TARGET) {
            assertTrue(PreFlyTiming.shouldCollectOpeningBaseline(count))
        }
        assertFalse(PreFlyTiming.shouldCollectOpeningBaseline(4))
        assertFalse(PreFlyTiming.shouldCollectOpeningBaseline(12))
    }

    @Test
    fun oneAdaptivePathUsesRoundEvidenceRatherThanElapsedDuration() {
        // The same readiness decision applies regardless of whether the observed
        // flight later proves short, medium, or long. Duration is not an input.
        assertTrue(PreFlyTiming.isAdaptivePathReady(2, 4, 0.006))
        assertTrue(PreFlyTiming.isAdaptivePathReady(4, 8, 0.18))
        assertTrue(PreFlyTiming.isAdaptivePathReady(12, 1_800, 0.42))
    }

    @Test
    fun adaptivePathWaitsForUsableBaselineFramesAndActualMovement() {
        assertFalse(PreFlyTiming.isAdaptivePathReady(1, 10, 0.30))
        assertFalse(PreFlyTiming.isAdaptivePathReady(2, 3, 0.30))
        assertFalse(PreFlyTiming.isAdaptivePathReady(4, 8, 0.004))
    }

    @Test
    fun smoothingRespondsToActualFrameCadenceAndStaysBounded() {
        val fast = PreFlyTiming.smoothingAlpha(40L)
        val normal = PreFlyTiming.smoothingAlpha(100L)
        val delayed = PreFlyTiming.smoothingAlpha(300L)
        assertTrue(fast in 0.25..0.85)
        assertTrue(normal > fast)
        assertTrue(delayed > normal)
        assertEquals(0.25, PreFlyTiming.smoothingAlpha(1L), 0.000001)
        assertEquals(0.85, PreFlyTiming.smoothingAlpha(5_000L), 0.000001)
    }

    @Test
    fun medianBaselineIgnoresOneLargeOpeningSpike() {
        assertEquals(0.115, PreFlyTiming.medianBaseline(listOf(0.10, 0.11, 0.12, 0.99)), 0.000001)
        assertEquals(0.0, PreFlyTiming.medianBaseline(emptyList()), 0.000001)
    }

    @Test
    fun candidateIncludesMultiplierAppearanceWithoutReadingMultiplierValue() {
        val score = PreFlyTiming.candidate(
            PreFlySignals(trend = 0.70, central = 0.50, plane = 0.80, movement = 0.40)
        )
        assertEquals(0.52976, score, 0.000001)

        val quiet = PreFlyTiming.candidate(
            PreFlySignals(trend = 0.0, central = 0.0, plane = 0.0, movement = 0.0)
        )
        val appearance = PreFlyTiming.candidate(
            PreFlySignals(trend = 0.0, central = 0.0, plane = 0.0, movement = 0.0, multiplier = 1.0)
        )
        assertEquals(0.0, quiet, 0.000001)
        assertEquals(0.12, appearance, 0.000001)
    }

    @Test
    fun eachSignalHasAnIndependentZeroToOneHundredIndex() {
        val scores = PreFlyTiming.signalScores(
            PreFlySignals(1.0, 1.0, 1.0, 1.0, 1.0)
        )
        assertEquals(100, scores.trend)
        assertEquals(100, scores.central)
        assertEquals(100, scores.aircraft)
        assertEquals(100, scores.movement)
        assertEquals(100, scores.multiplier)
        assertEquals(100, scores.combined)
    }

    @Test
    fun evidenceCountDoesNotTreatNumericMultiplierGrowthAsEvidence() {
        val signals = PreFlySignals(
            trend = 0.0, central = 0.0, plane = 0.0, movement = 0.0, multiplier = 0.11
        )
        assertEquals(0, PreFlyTiming.evidenceCount(signals))
    }

    @Test
    fun normalAircraftMovementAloneDoesNotBecomeAnIndependentVisualSignal() {
        val normalFlight = PreFlySignals(
            trend = 0.90, central = 0.20, plane = 0.01,
            movement = 0.95, multiplier = 0.01
        )
        // Movement contributes to the raw count, but cannot serve as the
        // independent behaviour corroborator for a visual-change signal.
        assertEquals(3, PreFlyTiming.evidenceCount(normalFlight))
        assertFalse(PreFlyTiming.hasCorroboratingEvidence(normalFlight))
        assertTrue(PreFlyTiming.hasCorroboratingEvidence(
            PreFlySignals(0.70, 0.0, 0.12, 0.95, 0.01)
        ))
        assertTrue(PreFlyTiming.hasCorroboratingEvidence(
            PreFlySignals(0.0, 0.20, 0.01, 0.0, 0.15)
        ))
    }

    @Test
    fun rollingBaselineLearnsNormalDriftButFreezesOnMultipleEarlyHints() {
        val normal = PreFlySignals(0.52, 0.04, 0.04, 0.03)
        assertTrue(PreFlyTiming.shouldLearnBaseline(0.31, 0.30, normal))

        val unusual = PreFlySignals(0.65, 0.12, 0.12, 0.03)
        assertFalse(PreFlyTiming.shouldLearnBaseline(0.33, 0.30, unusual))
    }

    @Test
    fun weakFramesDecayTheHoldWithoutWipingItImmediately() {
        assertEquals(2, PreFlyTiming.updatedHold(3, false))
        assertEquals(4, PreFlyTiming.updatedHold(3, true))
        assertEquals(0, PreFlyTiming.updatedHold(0, false))
    }

    @Test
    fun confirmationCountDependsOnCaptureCadenceNotRoundAge() {
        assertEquals(3, PreFlyTiming.requiredConfirmations(50L, 2))
        assertEquals(2, PreFlyTiming.requiredConfirmations(100L, 2))
        assertEquals(2, PreFlyTiming.requiredConfirmations(50L, 3))
        assertEquals(2, PreFlyTiming.requiredConfirmations(220L, 4))
    }
}
