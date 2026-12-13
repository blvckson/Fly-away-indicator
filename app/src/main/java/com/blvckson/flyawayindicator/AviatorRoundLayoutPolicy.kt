package com.blvckson.flyawayindicator

/**
 * Separates a fresh result-screen layout from a live flight.
 *
 * BET and AUTO controls can remain visible during an active flight, and OCR can
 * briefly miss CASH OUT. Therefore the absence of CASH OUT alone is not terminal
 * evidence. Require an explicit WAITING marker with the fresh result controls,
 * unless FLEW AWAY itself was positively recognised. The separate round-end
 * detector still confirms marker-less results using sustained aircraft absence
 * plus distinct fresh BET-ready OCR samples.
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

        return evidence.waitingForNextRoundPresent &&
            evidence.multiplierPresent &&
            evidence.gameControlsPresent &&
            evidence.betButtonPresent &&
            !evidence.cashOutPresent
    }
}
