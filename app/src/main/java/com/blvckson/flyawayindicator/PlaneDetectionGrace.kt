package com.blvckson.flyawayindicator

import kotlin.math.max
import kotlin.math.pow

/**
 * Bounded aircraft-detection dropout policy.
 *
 * The last measured plane score can survive at most two missed captures, and
 * only when the caller independently confirms that the game is still showing
 * fresh live-round UI. This is continuity protection, not synthetic plane data.
 */
internal data class PlaneDetectionGraceState(
    val score: Double = 0.0,
    val holding: Boolean = false,
    val missFrames: Int = 0,
    val retention: Double = 0.0
)

internal class PlaneDetectionGrace(
    private val maximumMissFrames: Int = 2,
    private val retentionPerMiss: Double = 0.90,
    private val minimumRetainedScore: Double = 0.08
) {
    private var lastDetectedScore = 0.0
    private var missFrames = 0

    init {
        require(maximumMissFrames >= 1)
        require(retentionPerMiss in 0.0..1.0)
        require(minimumRetainedScore in 0.0..1.0)
    }

    fun onDetection(score: Double): PlaneDetectionGraceState {
        val measured = if (score.isFinite()) score.coerceIn(0.0, 1.0) else 0.0
        lastDetectedScore = measured
        missFrames = 0
        return PlaneDetectionGraceState(score = measured)
    }

    fun onMiss(allowGrace: Boolean): PlaneDetectionGraceState {
        if (!allowGrace || lastDetectedScore < minimumRetainedScore) {
            reset()
            return PlaneDetectionGraceState()
        }

        missFrames++
        if (missFrames > maximumMissFrames) {
            reset()
            return PlaneDetectionGraceState()
        }

        val retention = retentionPerMiss.pow(missFrames.toDouble())
        return PlaneDetectionGraceState(
            score = max(minimumRetainedScore, lastDetectedScore * retention),
            holding = true,
            missFrames = missFrames,
            retention = retention
        )
    }

    fun reset() {
        lastDetectedScore = 0.0
        missFrames = 0
    }
}
