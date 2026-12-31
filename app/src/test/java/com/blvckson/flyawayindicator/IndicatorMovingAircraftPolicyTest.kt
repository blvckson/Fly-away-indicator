package com.blvckson.flyawayindicator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorMovingAircraftPolicyTest {
    @Test
    fun portraitAcceptsMeasuredMovingAircraftWithoutRedundantDirectionGate() {
        assertTrue(
            IndicatorMovingAircraftPolicy.isCandidate(
                isLandscape = false,
                planePresent = true,
                detectorLive = false,
                sceneScore = 0.50,
                planeScore = 1.0,
                multiplierVisualScore = 0.047,
                planeMotionScore = 0.0,
                measuredMovement = 0.066,
                chartAppearanceFloor = 0.015
            )
        )
    }

    @Test
    fun portraitRequiresAircraftSceneChartAppearanceAndActualMovement() {
        fun candidate(
            planePresent: Boolean = true,
            sceneScore: Double = 0.50,
            planeScore: Double = 1.0,
            multiplierVisualScore: Double = 0.047,
            measuredMovement: Double = 0.066
        ) = IndicatorMovingAircraftPolicy.isCandidate(
            isLandscape = false,
            planePresent = planePresent,
            detectorLive = false,
            sceneScore = sceneScore,
            planeScore = planeScore,
            multiplierVisualScore = multiplierVisualScore,
            planeMotionScore = 0.0,
            measuredMovement = measuredMovement,
            chartAppearanceFloor = 0.015
        )

        assertFalse(candidate(planePresent = false))
        assertFalse(candidate(sceneScore = 0.279))
        assertFalse(candidate(planeScore = 0.349))
        assertFalse(candidate(multiplierVisualScore = 0.0149))
        assertFalse(candidate(measuredMovement = 0.0349))
        assertTrue(candidate(measuredMovement = 0.035))
    }

    @Test
    fun landscapeStillRequiresDetectorLiveDirectionalTrack() {
        fun candidate(
            detectorLive: Boolean = true,
            sceneScore: Double = 0.20,
            planeScore: Double = 0.50,
            multiplierVisualScore: Double = 0.02,
            planeMotionScore: Double = 0.35
        ) = IndicatorMovingAircraftPolicy.isCandidate(
            isLandscape = true,
            planePresent = true,
            detectorLive = detectorLive,
            sceneScore = sceneScore,
            planeScore = planeScore,
            multiplierVisualScore = multiplierVisualScore,
            planeMotionScore = planeMotionScore,
            measuredMovement = 0.20,
            chartAppearanceFloor = 0.008
        )

        assertTrue(candidate())
        assertFalse(candidate(detectorLive = false))
        assertFalse(candidate(sceneScore = 0.159))
        assertFalse(candidate(planeScore = 0.079))
        assertFalse(candidate(multiplierVisualScore = 0.0079))
        assertFalse(candidate(planeMotionScore = 0.349))
    }
}
