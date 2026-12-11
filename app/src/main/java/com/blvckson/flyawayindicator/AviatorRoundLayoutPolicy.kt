package com.blvckson.flyawayindicator

/**
 * Separates a fresh result-screen layout from a live flight. A missing OCR
 * sample is not treated as a result: BET-ready controls must be paired with a
 * visible multiplier and a fresh timestamp, while CASH OUT indicates live play.
 */
internal object AviatorRoundLayoutPolicy {
    const val MAX_RESULT_TEXT_AGE_MS = 1_200L

    fun isResultLayout(
        evidence: AviatorTextEvidence,
        nowWallMs: Long,
        maximumAgeMs: Long = MAX_RESULT_TEXT_AGE_MS
    ): Boolean {
        if (evidence.endConfirmed) return true
        if (maximumAgeMs < 0L || evidence.observedAtMillis <= 0L ||
            nowWallMs < evidence.observedAtMillis ||
            nowWallMs - evidence.observedAtMillis > maximumAgeMs
        ) return false

        return evidence.multiplierPresent &&
            evidence.gameControlsPresent &&
            evidence.betButtonPresent &&
            !evidence.cashOutPresent
    }
}
