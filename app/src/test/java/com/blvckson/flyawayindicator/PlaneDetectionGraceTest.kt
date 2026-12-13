package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaneDetectionGraceTest {
    @Test
    fun retainsOnlyTwoMissedCapturesWithDecayingConfidence() {
        val grace = PlaneDetectionGrace()
        assertEquals(0.8, grace.onDetection(0.8).score, 0.000001)

        val firstMiss = grace.onMiss(allowGrace = true)
        assertTrue(firstMiss.holding)
        assertEquals(1, firstMiss.missFrames)
        assertEquals(0.72, firstMiss.score, 0.000001)

        val secondMiss = grace.onMiss(allowGrace = true)
        assertTrue(secondMiss.holding)
        assertEquals(2, secondMiss.missFrames)
        assertEquals(0.648, secondMiss.score, 0.000001)

        val thirdMiss = grace.onMiss(allowGrace = true)
        assertFalse(thirdMiss.holding)
        assertEquals(0.0, thirdMiss.score, 0.0)
    }

    @Test
    fun resultOrWaitingLayoutImmediatelyCancelsTheGrace() {
        val grace = PlaneDetectionGrace()
        grace.onDetection(0.7)

        val result = grace.onMiss(allowGrace = false)

        assertFalse(result.holding)
        assertEquals(0.0, result.score, 0.0)
        assertFalse(grace.onMiss(allowGrace = true).holding)
    }

    @Test
    fun aNewDetectionReanchorsTheDropoutScore() {
        val grace = PlaneDetectionGrace()
        grace.onDetection(0.9)
        grace.onMiss(allowGrace = true)

        val detected = grace.onDetection(0.5)
        assertFalse(detected.holding)
        assertEquals(0.5, detected.score, 0.000001)

        val nextMiss = grace.onMiss(allowGrace = true)
        assertEquals(0.45, nextMiss.score, 0.000001)
    }

    @Test
    fun weakOrInvalidDetectionCannotSeedGrace() {
        val grace = PlaneDetectionGrace()
        grace.onDetection(0.02)

        assertFalse(grace.onMiss(allowGrace = true).holding)
    }
}
