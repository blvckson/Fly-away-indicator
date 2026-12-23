package com.blvckson.flyawayindicator

/**
 * Preserves a pre-fly evidence hold across brief detector dropouts.
 *
 * Live aircraft segmentation is not perfectly continuous: a single missed frame
 * must not erase all previously accumulated warning evidence. Evidence expires
 * after a bounded gap/window so stale signals cannot carry into another event.
 */
internal class PreFlyEvidenceContinuity(
    private val maxEvidenceGapMs: Long = 650L,
    private val evidenceWindowMs: Long = 1_000L,
    private val normalRequiredSpanMs: Long = 350L,
    private val strongRequiredSpanMs: Long = 180L,
    private val minimumEvidenceSamples: Int = 2
) {
    private var firstEvidenceAtMs: Long? = null
    private var lastEvidenceAtMs: Long? = null
    private var evidenceSamples = 0
    private var confirmed = false

    init {
        require(maxEvidenceGapMs > 0L)
        require(evidenceWindowMs >= maxEvidenceGapMs)
        require(normalRequiredSpanMs > 0L)
        require(strongRequiredSpanMs > 0L)
        require(minimumEvidenceSamples >= 2)
    }

    /**
     * Returns true once enough distinct positive samples span the required time.
     * A false sample is tolerated while the last positive is still inside the
     * gap lease. Strong short-round evidence uses a shorter span, but still needs
     * two distinct observations rather than a single noisy frame.
     */
    fun observe(
        evidence: Boolean,
        nowMs: Long,
        strongSignal: Boolean = false
    ): Boolean {
        if (confirmed) return true

        if (!evidence) {
            expireIfNeeded(nowMs)
            return false
        }

        val first = firstEvidenceAtMs
        val last = lastEvidenceAtMs
        if (first != null && last != null &&
            (nowMs < last ||
                nowMs - last > maxEvidenceGapMs ||
                nowMs - first > evidenceWindowMs)
        ) {
            clearSequence()
        }

        val start = firstEvidenceAtMs ?: nowMs.also { firstEvidenceAtMs = it }
        lastEvidenceAtMs = nowMs
        evidenceSamples++

        val requiredSpan = if (strongSignal) strongRequiredSpanMs else normalRequiredSpanMs
        if (evidenceSamples >= minimumEvidenceSamples && nowMs - start >= requiredSpan) {
            confirmed = true
        }
        return confirmed
    }

    fun reset() {
        clearSequence()
        confirmed = false
    }

    private fun expireIfNeeded(nowMs: Long) {
        val first = firstEvidenceAtMs
        val last = lastEvidenceAtMs
        if (last != null && (nowMs < last || nowMs - last > maxEvidenceGapMs)) {
            clearSequence()
        } else if (first != null && nowMs - first > evidenceWindowMs) {
            clearSequence()
        }
    }

    private fun clearSequence() {
        firstEvidenceAtMs = null
        lastEvidenceAtMs = null
        evidenceSamples = 0
    }
}
