package com.blvckson.flyawayindicator

/**
 * The red-warning decision is a literal five-of-six vote.
 * The caller is responsible for measuring each signal and the sustained hold.
 */
internal object PreFlyAwayWarningGate {
    fun isTriggered(
        visualTrend: Boolean,
        baselineRise: Boolean,
        candidateScore: Boolean,
        smoothedPreWarningScore: Boolean,
        corroboratingEvidence: Boolean,
        sustainedEvidence: Boolean
    ): Boolean {
        val detectedCount =
            (if (visualTrend) 1 else 0) +
            (if (baselineRise) 1 else 0) +
            (if (candidateScore) 1 else 0) +
            (if (smoothedPreWarningScore) 1 else 0) +
            (if (corroboratingEvidence) 1 else 0) +
            (if (sustainedEvidence) 1 else 0)
        return detectedCount >= 5
    }
}
