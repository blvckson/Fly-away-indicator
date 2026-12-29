package com.blvckson.flyawayindicator

/**
 * Conservative fallback for the terminal part of a live round.
 *
 * Some genuine Aviator trajectories curve or descend slightly as they reach the
 * upper-right chart boundary. The directional up-right check remains mandatory
 * for the original terminal-motion and short-round paths; this fallback instead
 * requires independent plane, central-scene and movement evidence together with
 * rising trend/baseline and a late-flight position.
 */
internal object PreFlyAwayEvidencePolicy {
    fun isLateFlightMultiSignal(
        lateFlightRegion: Boolean,
        aboveRoundBaseline: Boolean,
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
        return lateFlightRegion &&
            aboveRoundBaseline &&
            trend >= 0.30 &&
            baselineRise >= 0.055 &&
            candidate >= maxOf(0.25, baselineScore * 1.40) &&
            smoothedPreScore >= 0.26 &&
            planeEvidence &&
            visualEvidence &&
            movementEvidence &&
            evidenceCount >= 3 &&
            pairedEvidence
    }
}
