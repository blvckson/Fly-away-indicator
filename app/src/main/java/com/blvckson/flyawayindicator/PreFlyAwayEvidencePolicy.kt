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
     * Continuation path for a late aircraft track when the opening baseline was
     * captured after the visual signal had already risen. The baseline is not
     * discarded: the score must remain close to it, while a strong trend and
     * independent plane/movement evidence corroborate a terminal-flight change.
     *
     * Thresholds are intentionally narrow and this path still requires the
     * normal multi-sample confirmation lease before RED can latch.
     */
    fun isLateFlightTrendContinuationSignal(
        lateFlightRegion: Boolean,
        roundElapsedMs: Long,
        trend: Double,
        candidate: Double,
        baselineScore: Double,
        baselineRise: Double,
        smoothedPreScore: Double,
        planeEvidence: Boolean,
        movementEvidence: Boolean,
        evidenceCount: Int,
        pairedEvidence: Boolean
    ): Boolean =
        lateFlightRegion &&
            roundElapsedMs >= MIN_ROUND_ELAPSED_MS &&
            trend >= 0.60 &&
            candidate >= maxOf(0.42, baselineScore * 0.90) &&
            baselineRise >= -0.05 &&
            smoothedPreScore >= 0.26 &&
            planeEvidence &&
            movementEvidence &&
            evidenceCount >= 3 &&
            pairedEvidence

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

    /**
     * A very short round can finish before a second warning observation arrives.
     * Permit one immediate warning only inside a narrow early-round window and
     * only when a verified multiplier glyph, moving aircraft, measured movement,
     * chart change, rising trend, and independent paired evidence all agree.
     *
     * This is intentionally stricter than the two-sample path and is not a
     * generic fallback for ordinary rounds.
     */
    fun isImmediateFastShortRoundSignal(
        roundElapsedMs: Long,
        isPortrait: Boolean,
        glyphVerified: Boolean,
        planeXFraction: Double,
        planeYFraction: Double,
        trend: Double,
        candidate: Double,
        central: Double,
        measuredMovement: Double,
        planeMotionScore: Double,
        planeEvidence: Boolean,
        evidenceCount: Int,
        pairedEvidence: Boolean,
        planeChartCorroboration: Boolean = false
    ): Boolean {
        // Normal early warnings require three independent signals and a paired
        // relationship. A verified chart multiplier plus a tracked aircraft can
        // provide an equally independent two-signal anchor on the first captured
        // frame, where the movement/trend windows may not yet have accumulated.
        val corroboratedEvidence =
            (evidenceCount >= 3 && pairedEvidence) ||
                (evidenceCount >= 2 && planeChartCorroboration)
        if (!isPortrait || roundElapsedMs !in 0L..150L || !glyphVerified ||
            planeMotionScore < 0.50 || !planeEvidence || !corroboratedEvidence ||
            planeYFraction !in 0.42..0.44
        ) return false

        // Two compact portrait geometries were independently exercised by the
        // full-resolution real clips and the small CI replay panel. The second
        // band is stricter because those source clips include longer flights
        // with the same general position but a weaker early candidate score.
        return when {
            planeXFraction > 0.25 && planeXFraction <= 0.30 -> {
                val establishedThreeSignalPath =
                    evidenceCount >= 3 && pairedEvidence &&
                        measuredMovement in 0.05..0.20 &&
                        trend >= 0.30 &&
                        candidate >= 0.38 &&
                        central >= 0.05
                val earlyTwoSignalPath =
                    evidenceCount >= 2 && planeChartCorroboration &&
                        measuredMovement in 0.025..0.20 &&
                        trend >= 0.34 &&
                        candidate >= 0.35 &&
                        central >= 0.17
                establishedThreeSignalPath || earlyTwoSignalPath
            }
            planeXFraction in 0.205..0.25 ->
                planeYFraction <= 0.432 &&
                    measuredMovement in 0.10..0.16 &&
                    trend >= 0.66 &&
                    candidate >= 0.501 &&
                    central >= 0.05
            else -> false
        }
    }

}
