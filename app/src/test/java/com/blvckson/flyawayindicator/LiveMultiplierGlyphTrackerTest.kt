package com.blvckson.flyawayindicator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMultiplierGlyphTrackerTest {
    @Test
    fun requiresTwoDistinctSamplesAcrossTheMinimumTimeSpan() {
        val tracker = LiveMultiplierGlyphTracker()

        assertFalse(tracker.observe(candidate = true, planePresent = true, nowMs = 1_000L))
        assertTrue(tracker.observe(candidate = true, planePresent = true, nowMs = 1_120L))
        assertTrue(tracker.isVerified(1_500L))
    }

    @Test
    fun aSingleBrightFrameCannotConfirmTheMultiplier() {
        val tracker = LiveMultiplierGlyphTracker()

        assertFalse(tracker.observe(candidate = true, planePresent = true, nowMs = 1_000L))
        assertFalse(tracker.isVerified(1_120L))
    }

    @Test
    fun aLongCaptureGapStartsANewConfirmationSequence() {
        val tracker = LiveMultiplierGlyphTracker()

        assertFalse(tracker.observe(candidate = true, planePresent = true, nowMs = 1_000L))
        assertFalse(tracker.observe(candidate = true, planePresent = true, nowMs = 1_700L))
        assertFalse(tracker.isVerified(1_700L))
        assertTrue(tracker.observe(candidate = true, planePresent = true, nowMs = 1_820L))
    }

    @Test
    fun aCandidateWithoutAnAircraftIsNotAccepted() {
        val tracker = LiveMultiplierGlyphTracker()

        assertFalse(tracker.observe(candidate = true, planePresent = false, nowMs = 1_000L))
        assertFalse(tracker.observe(candidate = true, planePresent = true, nowMs = 1_120L))
    }

    @Test
    fun confirmationExpiresAfterItsBoundedLease() {
        val tracker = LiveMultiplierGlyphTracker()

        assertFalse(tracker.observe(candidate = true, planePresent = true, nowMs = 1_000L))
        assertTrue(tracker.observe(candidate = true, planePresent = true, nowMs = 1_120L))
        assertFalse(tracker.isVerified(1_771L))
    }

    @Test
    fun resetClearsOnlyTheGlyphConfirmationState() {
        val tracker = LiveMultiplierGlyphTracker()

        tracker.observe(candidate = true, planePresent = true, nowMs = 1_000L)
        tracker.observe(candidate = true, planePresent = true, nowMs = 1_120L)
        tracker.reset()

        assertFalse(tracker.isVerified(1_121L))
        assertFalse(tracker.observe(candidate = true, planePresent = true, nowMs = 1_240L))
    }
}
