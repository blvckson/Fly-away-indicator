package com.blvckson.flyawayindicator

/**
 * Conservative fallback for the terminal part of a live round.
 *
 * Some genuine Aviator trajectories curve or descend slightly as they reach the
 * upper-right chart boundary. The directional up-right check remains mandatory
 * for the original terminal-motion and short-round paths. This fallback requires
 * a late chart position, a rising score, plane evidence, movement evidence and
 * a corroborating trend signal so momentary scene-brightness dips do not discard
 * otherwise valid adjacent observations.
 */
internal object PreFlyAwayEvidencePolicy {
    // The same late-flight geometry appeared well before the verified end card
    // in an earlier replay. Keep the direction-independent fallback disabled
    // through the early plateau, while leaving the dedicated short-round path
    // independent and unchanged.
    const val MIN_ROUND_ELAPSED_MS = 4_800L

    fun isLateFlightMultiSignal(
        lateFlightRegion: Boolean,
        aboveRoundBaseline: Boolean,
        roundElapsedMs: Long,
        trend: Double,
        baselineRise: Double,
        candidate: Double,
        baselineScore: Double,
        smoothedPreScore: Double,
        planeEvidence: Boolean,
        visualEvidence: Boolean,
        movementEvidence: Boolean,
        evidenceCount: Int,
        pairedEvidence: Boolean
    ): Boolean {
        val corroboratingSceneOrTrend = trend >= 0.22 || (visualEvidence && trend >= 0.18)
        return lateFlightRegion &&
            aboveRoundBaseline &&
            roundElapsedMs >= MIN_ROUND_ELAPSED_MS &&
            corroboratingSceneOrTrend &&
            baselineRise >= 0.055 &&
            candidate >= maxOf(0.25, baselineScore * 1.40) &&
            smoothedPreScore >= 0.26 &&
            planeEvidence &&
            movementEvidence &&
            evidenceCount >= 2 &&
            pairedEvidence
    }
    /**
     * Very short completed flights can end before the aircraft reaches the
     * upper-right region used by the normal and late-flight paths. This path
     * is deliberately confined to the first 700ms after a verified round arm
     * and requires a fast, directionally consistent aircraft track plus three
     * independent signal groups and corroborating chart/trend evidence.
     */
    fun isFastShortRoundSignal(
        roundElapsedMs: Long,
        trend: Double,
        candidate: Double,
        central: Double,
        measuredMovement: Double,
        planeMotionScore: Double,
        planeEvidence: Boolean,
        evidenceCount: Int,
        pairedEvidence: Boolean
    ): Boolean =
        roundElapsedMs in 100L..700L &&
            trend >= 0.35 &&
            candidate >= 0.38 &&
            central >= 0.11 &&
            measuredMovement >= 0.15 &&
            planeMotionScore >= 0.70 &&
            planeEvidence &&
            evidenceCount >= 3 &&
            pairedEvidence

}
