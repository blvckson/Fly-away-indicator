package com.blvckson.flyawayindicator

/**
 * Conservative fallback for the terminal part of a live round.
 *
 * Some genuine Aviator trajectories curve or descend slightly as they reach the
 * upper-right chart boundary. The directional up-right check remains mandatory
 * for the original terminal-motion and short-round paths. This fallback instead
 * requires the aircraft and movement signals, plus either central-scene activity
 * or a strong rising trend. The latter substitution tolerates a brief brightness
 * dip without losing the required three independent signals.
 */
internal object PreFlyAwayEvidencePolicy {
    // The same late-flight geometry appears several seconds before the verified
    // end card in some recordings. A minimum elapsed-round guard prevents the
    // direction-independent fallback from firing on that early plateau. The
    // dedicated short-round path remains independent and unchanged.
    const val MIN_ROUND_ELAPSED_MS = 5_000L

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
        val sceneOrTrendEvidence = visualEvidence || trend >= 0.54
        return lateFlightRegion &&
            aboveRoundBaseline &&
            roundElapsedMs >= MIN_ROUND_ELAPSED_MS &&
            trend >= 0.30 &&
            baselineRise >= 0.055 &&
            candidate >= maxOf(0.25, baselineScore * 1.40) &&
            smoothedPreScore >= 0.26 &&
            planeEvidence &&
            movementEvidence &&
            sceneOrTrendEvidence &&
            evidenceCount >= 3 &&
            pairedEvidence
    }
}
