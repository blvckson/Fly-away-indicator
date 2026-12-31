package com.blvckson.flyawayindicator

/**
 * Layout-aware live-round candidate policy.
 *
 * Landscape keeps the stricter detector-confirmed directional track. Portrait
 * uses the service's independent measured 2D aircraft displacement plus chart
 * and scene evidence: requiring the detector's separate directional score as
 * well can reject genuine short/curved flights even when the tracked aircraft
 * is demonstrably moving. The caller still requires two stable observations
 * spanning at least 200 ms before arming a round.
 */
internal object IndicatorMovingAircraftPolicy {
    fun isCandidate(
        isLandscape: Boolean,
        planePresent: Boolean,
        detectorLive: Boolean,
        sceneScore: Double,
        planeScore: Double,
        multiplierVisualScore: Double,
        planeMotionScore: Double,
        measuredMovement: Double,
        chartAppearanceFloor: Double
    ): Boolean {
        return if (isLandscape) {
            detectorLive &&
                sceneScore >= 0.16 &&
                planeScore >= 0.08 &&
                multiplierVisualScore >= chartAppearanceFloor &&
                planeMotionScore >= 0.35
        } else {
            planePresent &&
                sceneScore >= 0.28 &&
                planeScore >= 0.35 &&
                multiplierVisualScore >= chartAppearanceFloor &&
                measuredMovement >= 0.035
        }
    }
}
