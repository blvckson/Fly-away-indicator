package com.blvckson.flyawayindicator

import kotlin.math.max
import kotlin.math.min

/** Build-74 adaptive signal blend plus a separate multiplier-appearance channel. */
internal data class PreFlySignals(
    val trend: Double,
    val central: Double,
    val plane: Double,
    val movement: Double,
    /** Appearance-only multiplier signal; numeric multiplier values are never supplied. */
    val multiplier: Double = 0.0
)

internal data class PreFlySignalScores(
    val trend: Int,
    val central: Int,
    val aircraft: Int,
    val movement: Int,
    val multiplier: Int,
    val combined: Int
) {
    fun diagnosticLine(): String =
        "Signal indices /100 — trend $trend, central $central, aircraft $aircraft, movement $movement, multiplier appearance $multiplier; combined $combined."
}

internal object PreFlyTiming {
    /**
     * Nominal 4.00x boundary for the standard Aviator flight curve.
     * The long-round path uses elapsed time only; it never reads multiplier growth.
     */
    const val LONG_ROUND_THRESHOLD_MS = 17_000L
    const val OPENING_BASELINE_SAMPLE_TARGET = 4
    const val ULTRA_SHORT_WINDOW_MS = 2_500L

    fun shouldCollectOpeningBaseline(sampleCount: Int): Boolean =
        sampleCount < OPENING_BASELINE_SAMPLE_TARGET

    fun isUltraShortPathReady(
        roundElapsedMs: Long,
        baselineSampleCount: Int,
        roundFrameCount: Int,
        flightProgress: Double
    ): Boolean =
        roundElapsedMs in 350L..ULTRA_SHORT_WINDOW_MS &&
            // The same deque becomes a rolling baseline after its opening
            // samples. Its size can therefore exceed the opening target during
            // a live round; a larger history must not disable the ultra-short path.
            baselineSampleCount >= 2 &&
            roundFrameCount >= 4 &&
            flightProgress >= 0.005

    fun isFastShortPathReady(
        isLongRound: Boolean,
        baselineSampleCount: Int,
        roundFrameCount: Int,
        flightProgress: Double
    ): Boolean =
        !isLongRound &&
            // Rolling baseline history may exceed the opening sample target.
            // Eligibility depends on having a usable baseline, not its current size.
            baselineSampleCount >= 2 &&
            roundFrameCount >= 5 &&
            flightProgress >= 0.08

    fun isNormalPathReady(
        isLongRound: Boolean,
        baselineReady: Boolean,
        baselineSampleCount: Int,
        roundFrameCount: Int,
        flightProgress: Double
    ): Boolean =
        !isLongRound &&
            baselineReady &&
            baselineSampleCount >= 3 &&
            roundFrameCount >= 8 &&
            flightProgress >= 0.18

    fun candidate(signals: PreFlySignals): Double =
        // Preserve the pre-existing Build 74 signal proportions in 88% of the
        // score and reserve 12% for multiplier-display appearance behaviour.
        (signals.trend * 0.3344 + signals.central * 0.2112 +
            signals.plane * 0.1408 + signals.movement * 0.1936 +
            signals.multiplier * 0.12).coerceIn(0.0, 1.0)

    /** Report all five independent input levels on the same 0..100 scale. */
    fun signalScores(signals: PreFlySignals): PreFlySignalScores =
        PreFlySignalScores(
            trend = toPercent(signals.trend),
            central = toPercent(signals.central),
            aircraft = toPercent(signals.plane),
            movement = toPercent(signals.movement),
            multiplier = toPercent(signals.multiplier),
            combined = toPercent(candidate(signals))
        )

    private fun toPercent(value: Double): Int =
        // Tiny epsilon prevents a mathematically exact 100% blend from flooring
        // to 99 because of binary floating-point representation.
        (value.coerceIn(0.0, 1.0) * 100.0 + 1e-9).toInt().coerceIn(0, 100)

    fun medianBaseline(samples: List<Double>): Double {
        val sorted = samples.filter { it.isFinite() }.sorted()
        if (sorted.isEmpty()) return 0.0
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        } else {
            sorted[middle]
        }
    }

    fun evidenceCount(signals: PreFlySignals): Int =
        (if (signals.trend >= 0.62) 1 else 0) +
            (if (signals.central >= 0.13) 1 else 0) +
            (if (signals.plane >= 0.08) 1 else 0) +
            (if (signals.movement >= 0.11) 1 else 0) +
        (if (signals.multiplier >= 0.12) 1 else 0)

    fun isEvidence(
        signals: PreFlySignals,
        candidate: Double,
        smoothedScore: Double,
        baselineScore: Double,
        baselineSampleCount: Int = 4,
        roundFrameCount: Int = 8,
        flightProgress: Double = 1.0,
        roundElapsedMs: Long = 0L
    ): Boolean {
        val trendEvidence = signals.trend >= 0.62
        val centralEvidence = signals.central >= 0.13
        val planeEvidence = signals.plane >= 0.08
        val movementEvidence = signals.movement >= 0.11
        val multiplierEvidence = signals.multiplier >= 0.12
        val count = evidenceCount(signals)
        // Require one visual-change channel and one distinct behaviour/
        // appearance channel; two score inputs from the same group are not enough.
        // Normal movement is inherent to every flight and cannot independently
        // corroborate an apparent pre-fly visual change.
        val pairedEvidence =
            (trendEvidence || centralEvidence) &&
                (planeEvidence || multiplierEvidence)

        val baselineRise = candidate - baselineScore

        // The launch animation produces simultaneous movement and visual change.
        // Do not evaluate the short-round fallback until four real intra-round
        // observations exist, and require measurable movement away from the
        // aircraft's own opening position.
        val beforeLongRound = roundElapsedMs < LONG_ROUND_THRESHOLD_MS
        val fastShortRoundEvidence = beforeLongRound &&
            baselineSampleCount in 2..4 &&
            roundFrameCount >= 5 &&
            signals.trend >= 0.76 &&
            signals.central >= 0.13 &&
            signals.plane >= 0.08 &&
            signals.movement >= 0.11 &&
            count >= 3 &&
            (multiplierEvidence || count >= 4) &&
            candidate >= max(0.38, baselineScore * 1.25) &&
            baselineRise >= 0.075 &&
            flightProgress >= 0.08 &&
            smoothedScore >= max(0.42, baselineScore + 0.06)

        // The normal path additionally requires the aircraft to have advanced
        // beyond the take-off region. This is a relative path-progress measure,
        // not a fixed multiplier or a far-edge position cutoff.
        val normalEvidence = beforeLongRound &&
            baselineSampleCount >= 3 &&
            roundFrameCount >= 8 &&
            flightProgress >= 0.18 &&
            candidate >= max(0.34, baselineScore * 1.28) &&
            baselineRise >= 0.06 &&
            smoothedScore >= max(0.40, baselineScore + 0.05) &&
            count >= 2

        // Once a round passes the nominal 4x duration, use a dedicated
        // corroboration-based path with no upper time limit. It still requires
        // multiple independent signal channels, actual aircraft travel, opening
        // samples, and repeated evidence. Short/medium rules above remain unchanged.
        val longTrendEvidence = signals.trend >= 0.58
        val longCentralEvidence = signals.central >= 0.10
        val longPlaneEvidence = signals.plane >= 0.20
        val longMovementEvidence = signals.movement >= 0.06
        val longMultiplierEvidence = signals.multiplier >= 0.10
        val longEvidenceCount =
            (if (longTrendEvidence) 1 else 0) +
                (if (longCentralEvidence) 1 else 0) +
                (if (longPlaneEvidence) 1 else 0) +
                (if (longMovementEvidence) 1 else 0) +
                (if (longMultiplierEvidence) 1 else 0)
        val longPairedEvidence =
            (longTrendEvidence && (longCentralEvidence || longPlaneEvidence ||
                longMultiplierEvidence)) ||
                (longCentralEvidence && (longPlaneEvidence || longMultiplierEvidence)) ||
                (longPlaneEvidence && longMultiplierEvidence)

        val longRoundEvidence = roundElapsedMs >= LONG_ROUND_THRESHOLD_MS &&
            baselineSampleCount >= 2 &&
            roundFrameCount >= 16 &&
            flightProgress >= 0.08 &&
            longEvidenceCount >= 2 &&
            longPairedEvidence &&
            hasLongRoundCorroboration(signals)

        return if (roundElapsedMs >= LONG_ROUND_THRESHOLD_MS) {
            longRoundEvidence
        } else {
            pairedEvidence && (fastShortRoundEvidence || normalEvidence)
        }
    }

    private fun hasLongRoundCorroboration(signals: PreFlySignals): Boolean {
        val visualChange = signals.trend >= 0.58 || signals.central >= 0.10
        // A tracked aircraft observation can corroborate the visual change even
        // when the current capture interval shows little movement. Cumulative
        // flightProgress above still proves the aircraft has travelled this round.
        val aircraftAnomaly = signals.plane >= 0.20
        val multiplierAppearance = signals.multiplier >= 0.10
        return visualChange && (aircraftAnomaly || multiplierAppearance)
    }

    /**
     * Keep a rolling baseline for long rounds, but freeze learning when the
     * score is rising or multiple channels hint at an unusual event.
     */
    fun shouldLearnBaseline(
        candidate: Double,
        baselineScore: Double,
        signals: PreFlySignals
    ): Boolean {
        val earlyHints =
            (if (signals.trend >= 0.58) 1 else 0) +
                (if (signals.central >= 0.10) 1 else 0) +
                (if (signals.plane >= 0.20) 1 else 0) +
                (if (signals.movement >= 0.08) 1 else 0) +
                (if (signals.multiplier >= 0.10) 1 else 0)
        return candidate - baselineScore < 0.035 && earlyHints < 2
    }

    fun updatedHold(current: Int, evidence: Boolean): Int =
        if (evidence) min(8, current + 1) else max(0, current - 1)

    /**
     * Carry at most one already-earned confirmation into the long-round rules.
     * This prevents a hard reset at the 17-second class boundary while ensuring
     * that at least one fresh long-round confirmation is still required.
     */
    fun carryIntoLongRoundHold(previous: Int): Int = previous.coerceIn(0, 1)

    /** A weak long-round capture reduces the hold by one instead of erasing it. */
    fun updatedLongRoundHold(current: Int, evidence: Boolean): Int {
        val bounded = current.coerceIn(0, 3)
        return if (evidence) min(3, bounded + 1) else max(0, bounded - 1)
    }

    /** Long rounds need two corroborated positives; the hold already decays on weak frames. */
    fun requiredConfirmations(
        frameDeltaMs: Long,
        independentSignals: Int,
        longRound: Boolean = false,
        ultraShortRound: Boolean = false
    ): Int =
        when {
            // Ultra-short eligibility already requires independent visual and
            // behaviour corroboration. Two confirmations are enough; a third
            // frame consumes too much of a 1.5-second flight.
            longRound || ultraShortRound -> 2
            frameDeltaMs >= 90L || independentSignals >= 3 -> 2
            else -> 3
        }
}
