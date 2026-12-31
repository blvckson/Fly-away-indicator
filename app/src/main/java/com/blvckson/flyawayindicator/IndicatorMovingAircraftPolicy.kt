package com.blvckson.flyawayindicator

/**
 * The established aircraft-only arming fallback. A coloured object is not
 * enough: LiveScreenDetector must confirm a mature, continuous track, with a
 * separate chart and directional-motion signal. OCR and the corroborated
 * multiplier-glyph route are handled independently by the caller.
 */
internal object IndicatorMovingAircraftPolicy {
    fun isCandidate(
        detectorLive: Boolean,
        sceneScore: Double,
        planeScore: Double,
        multiplierVisualScore: Double,
        planeMotionScore: Double,
        chartAppearanceFloor: Double
    ): Boolean =
        detectorLive &&
            sceneScore >= 0.16 &&
            planeScore >= 0.08 &&
            multiplierVisualScore >= chartAppearanceFloor &&
            planeMotionScore >= 0.35
}

/**
 * The fast glyph recognizer may identify a real chart multiplier before OCR
 * returns, but a white text row by itself can also be static chart/UI text.
 * Require an independently directional aircraft track and measured movement
 * before using the glyph as a live-round identity anchor.
 *
 * The 0.50 motion score means at least three of the detector's four directional
 * observations are consistent. The movement floor is the existing portrait
 * displacement floor, not a warning threshold.
 */
internal object IndicatorVisualMultiplierArmingPolicy {
    fun isCandidate(
        glyphVerified: Boolean,
        planeMotionScore: Double,
        measuredMovement: Double,
        minimumMovement: Double = 0.035
    ): Boolean =
        glyphVerified &&
            planeMotionScore >= 0.50 &&
            measuredMovement >= minimumMovement
}
