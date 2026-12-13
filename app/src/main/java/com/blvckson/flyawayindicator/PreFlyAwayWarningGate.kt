package com.blvckson.flyawayindicator

/** A literal five-of-six decision; does not own alert timing or round state. */
internal object PreFlyAwayWarningGate {
    /**
     * Only build the sustained hold from corroborated evidence. Three of the four
     * score-derived checks plus an independent corroborator are required.
     */
    fun isEvidenceBuilding(
        visualTrend: Boolean,
        baselineRise: Boolean,
        candidateScore: Boolean,
        smoothedPreWarningScore: Boolean,
        corroboratingEvidence: Boolean
    ): Boolean {
        val scoreChecks =
            (if (visualTrend) 1 else 0) +
            (if (baselineRise) 1 else 0) +
            (if (candidateScore) 1 else 0) +
            (if (smoothedPreWarningScore) 1 else 0)
        return corroboratingEvidence && scoreChecks >= 3
    }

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
        // Corroboration is the independent-evidence guard. The other five
        // checks include related score transforms, so they cannot outvote it.
        return corroboratingEvidence && detectedCount >= 5
    }
}
