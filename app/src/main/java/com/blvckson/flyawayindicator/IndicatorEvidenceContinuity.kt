package com.blvckson.flyawayindicator

import kotlin.math.ceil
import kotlin.math.exp

/**
 * Tracks brief losses of live visual evidence without discarding the entire
 * round's warning history. A long gap is treated as a new evidence epoch.
 */
internal data class IndicatorEvidenceRecovery(
    val gapMs: Long,
    val shouldResetTemporalEvidence: Boolean,
    val scoreRetention: Double,
    val holdDecaySteps: Int
)

internal class IndicatorEvidenceContinuity(
    private val maximumRetainedGapMs: Long = 1_500L,
    private val scoreDecayTimeConstantMs: Long = 900L,
    private val holdDecayIntervalMs: Long = 350L
) {
    private var missingSinceMs: Long? = null

    init {
        require(maximumRetainedGapMs >= 1L)
        require(scoreDecayTimeConstantMs >= 1L)
        require(holdDecayIntervalMs >= 1L)
    }

    @Synchronized
    fun markMissing(nowMs: Long) {
        val current = missingSinceMs
        if (current == null || nowMs < current) missingSinceMs = nowMs
    }

    /** Returns a bounded recovery decision once stable live evidence returns. */
    @Synchronized
    fun recover(nowMs: Long): IndicatorEvidenceRecovery? {
        val startedAt = missingSinceMs ?: return null
        missingSinceMs = null
        val gap = (nowMs - startedAt).coerceAtLeast(0L)
        val reset = gap > maximumRetainedGapMs
        val retention = exp(-gap.toDouble() / scoreDecayTimeConstantMs)
            .coerceIn(0.0, 1.0)
        val holdDecay = (gap / holdDecayIntervalMs).toInt()
            .coerceAtLeast(0)
        return IndicatorEvidenceRecovery(
            gapMs = gap,
            shouldResetTemporalEvidence = reset,
            scoreRetention = if (reset) 0.0 else retention,
            holdDecaySteps = if (reset) Int.MAX_VALUE else holdDecay
        )
    }

    @Synchronized
    fun reset() {
        missingSinceMs = null
    }
}
