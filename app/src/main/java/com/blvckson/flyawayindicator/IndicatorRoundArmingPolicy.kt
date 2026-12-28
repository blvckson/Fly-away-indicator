package com.blvckson.flyawayindicator

/**
 * Decides whether a detected Aviator chart is sufficiently identified to start
 * a new round. A verified white chart multiplier is a strong independent anchor
 * and can arm immediately; the visual fallback still requires a mature moving
 * aircraft track to reject static red graphics and promotional screens.
 */
internal object IndicatorRoundArmingPolicy {
    fun shouldArm(
        verifiedChartMultiplier: Boolean,
        movingAircraftLive: Boolean,
        stableMovingSamples: Int,
        movingCandidateSinceMs: Long,
        nowMs: Long,
        endConfirmed: Boolean,
        endCooldownUntilMs: Long
    ): Boolean {
        if (endConfirmed || nowMs < endCooldownUntilMs) return false
        if (verifiedChartMultiplier) return true

        return movingAircraftLive &&
            stableMovingSamples >= 2 &&
            movingCandidateSinceMs > 0L &&
            nowMs >= movingCandidateSinceMs &&
            nowMs - movingCandidateSinceMs >= 400L
    }
}
