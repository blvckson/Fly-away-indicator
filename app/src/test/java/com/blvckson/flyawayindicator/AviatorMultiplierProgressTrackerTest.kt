package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AviatorMultiplierProgressTrackerTest {
    @Test
    fun firstObservationSeedsBaselineWithoutArtificialGrowth() {
        val tracker = AviatorMultiplierProgressTracker()
        val state = tracker.observe(1.25, 1_000L)

        assertEquals(1.25, state.value!!, 0.000001)
        assertEquals(0.0, state.delta, 0.000001)
        assertEquals(0.0, state.growthPerSecond, 0.000001)
        assertEquals(1, state.samples)
        assertFalse(state.reanchored)
    }

    @Test
    fun multiplierGrowthReportsDeltaAndRateForDescriptiveTelemetry() {
        val tracker = AviatorMultiplierProgressTracker()
        tracker.observe(1.0, 1_000L)
        val state = tracker.observe(1.5, 1_500L)

        assertEquals(0.5, state.delta, 0.000001)
        assertEquals(1.0, state.growthPerSecond, 0.000001)
        assertEquals(2, state.samples)
        assertFalse(state.reanchored)
    }

    @Test
    fun repeatedOrOlderOcrTimestampDoesNotCreateAnotherSample() {
        val tracker = AviatorMultiplierProgressTracker()
        tracker.observe(1.0, 1_000L)
        val first = tracker.observe(1.5, 1_500L)
        val repeated = tracker.observe(1.8, 1_500L)
        val older = tracker.observe(1.9, 1_400L)

        assertEquals(first.samples, repeated.samples)
        assertEquals(first.samples, older.samples)
        assertEquals(first.value!!, repeated.value!!, 0.000001)
        assertEquals(first.value!!, older.value!!, 0.000001)
    }

    @Test
    fun unexpectedValueDecreaseReanchorsWithoutNegativeGrowth() {
        val tracker = AviatorMultiplierProgressTracker()
        tracker.observe(2.5, 1_000L)
        val state = tracker.observe(1.0, 1_500L)

        assertEquals(1.0, state.value!!, 0.000001)
        assertEquals(0.0, state.delta, 0.000001)
        assertEquals(0.0, state.growthPerSecond, 0.000001)
        assertTrue(state.reanchored)
    }

    @Test
    fun resetStartsNewRoundWithIndependentMultiplierBaseline() {
        val tracker = AviatorMultiplierProgressTracker()
        tracker.observe(18.0, 5_000L)
        tracker.reset()
        val nextRound = tracker.observe(1.0, 5_100L)

        assertEquals(1.0, nextRound.value!!, 0.000001)
        assertEquals(0.0, nextRound.delta, 0.000001)
        assertEquals(1, nextRound.samples)
        assertFalse(nextRound.reanchored)
    }
}
