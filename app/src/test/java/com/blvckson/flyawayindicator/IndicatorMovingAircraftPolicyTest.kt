package com.blvckson.flyawayindicator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorMovingAircraftPolicyTest {
    @Test
    fun aircraftFallbackRequiresMatureDetectorTrackAndIndependentSignals() {
        fun candidate(
            detectorLive: Boolean = true,
            sceneScore: Double = 0.20,
            planeScore: Double = 0.50,
            multiplierVisualScore: Double = 0.08,
            planeMotionScore: Double = 0.50
        ) = IndicatorMovingAircraftPolicy.isCandidate(
            detectorLive = detectorLive,
            sceneScore = sceneScore,
            planeScore = planeScore,
            multiplierVisualScore = multiplierVisualScore,
            planeMotionScore = planeMotionScore,
            chartAppearanceFloor = 0.07
        )

        assertTrue(candidate())
        assertFalse(candidate(detectorLive = false))
        assertFalse(candidate(sceneScore = 0.159))
        assertFalse(candidate(planeScore = 0.079))
        assertFalse(candidate(multiplierVisualScore = 0.0699))
        assertFalse(candidate(planeMotionScore = 0.349))
        assertTrue(candidate(planeMotionScore = 0.35))
    }

    @Test
    fun glyphArmingRejectsStaticWhiteTextAndUnstableAircraftTrack() {
        assertFalse(
            IndicatorVisualMultiplierArmingPolicy.isCandidate(
                glyphVerified = false,
                planeMotionScore = 1.0,
                measuredMovement = 0.20
            )
        )
        assertFalse(
            IndicatorVisualMultiplierArmingPolicy.isCandidate(
                glyphVerified = true,
                planeMotionScore = 0.25,
                measuredMovement = 0.20
            )
        )
        assertFalse(
            IndicatorVisualMultiplierArmingPolicy.isCandidate(
                glyphVerified = true,
                planeMotionScore = 0.50,
                measuredMovement = 0.0349
            )
        )
    }


    @Test
    fun portraitGlyphArmingCanUseEarlierMotionFloorButDefaultRemainsStrict() {
        assertFalse(
            IndicatorVisualMultiplierArmingPolicy.isCandidate(
                glyphVerified = true,
                planeMotionScore = 0.50,
                measuredMovement = 0.0249
            )
        )
        assertTrue(
            IndicatorVisualMultiplierArmingPolicy.isCandidate(
                glyphVerified = true,
                planeMotionScore = 0.50,
                measuredMovement = 0.025,
                minimumMovement = 0.025
            )
        )
        assertFalse(
            IndicatorVisualMultiplierArmingPolicy.isCandidate(
                glyphVerified = true,
                planeMotionScore = 0.49,
                measuredMovement = 0.03,
                minimumMovement = 0.025
            )
        )
    }

    @Test
    fun glyphArmingAcceptsCorroboratedDirectionalMovementAtBoundaries() {
        assertTrue(
            IndicatorVisualMultiplierArmingPolicy.isCandidate(
                glyphVerified = true,
                planeMotionScore = 0.50,
                measuredMovement = 0.035
            )
        )
    }
}
