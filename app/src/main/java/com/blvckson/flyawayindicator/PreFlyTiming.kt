package com.blvckson.flyawayindicator

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Signal blend and adaptive cadence helpers shared by every Aviator round. */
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
        "Signal indices /100 — trend $trend, central $central, aircraft $aircraft, " +
            "movement $movement, multiplier appearance $multiplier; combined $combined."
}

/**
 * One round-relative scoring path for flights of every duration.
 *
 * Round duration is deliberately not an input: readiness comes from fresh
 * round samples and measured aircraft travel, while smoothing/confirmation
 * adapt to the actual frame cadence.
 */
internal object PreFlyTiming {
    const val OPENING_BASELINE_SAMPLE_TARGET = 4
    const val MIN_ADAPTIVE_BASELINE_SAMPLES = 2
    const val MIN_ADAPTIVE_FRAME_COUNT = 4
    const val MIN_ADAPTIVE_FLIGHT_PROGRESS = 0.005

    fun shouldCollectOpeningBaseline(sampleCount: Int): Boolean =
        sampleCount < OPENING_BASELINE_SAMPLE_TARGET

    fun isAdaptivePathReady(
        baselineSampleCount: Int,
        roundFrameCount: Int,
        flightProgress: Double
    ): Boolean =
        baselineSampleCount >= MIN_ADAPTIVE_BASELINE_SAMPLES &&
            roundFrameCount >= MIN_ADAPTIVE_FRAME_COUNT &&
            flightProgress >= MIN_ADAPTIVE_FLIGHT_PROGRESS

    /** Exponential smoothing with one time constant, adjusted to real capture cadence. */
    fun smoothingAlpha(frameDeltaMs: Long): Double {
        val boundedDelta = frameDeltaMs.coerceIn(16L, 500L)
        return (1.0 - exp(-boundedDelta.toDouble() / 85.0))
            .coerceIn(0.25, 0.85)
    }

    fun candidate(signals: PreFlySignals): Double =
        // Preserve the established Build-74 proportions and reserve 12% for
        // independent multiplier-display appearance behaviour.
        (signals.trend * 0.3344 + signals.central * 0.2112 +
            signals.plane * 0.1408 + signals.movement * 0.1936 +
            signals.multiplier * 0.12).coerceIn(0.0, 1.0)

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

    /**
     * Movement is recorded as a signal but cannot be the independent
     * corroborator: normal aircraft travel occurs throughout every flight.
     * A visual-change channel must pair with aircraft continuity anomaly or
     * multiplier-display appearance change.
     */
    fun hasCorroboratingEvidence(signals: PreFlySignals): Boolean {
        val independentSignals = evidenceCount(signals)
        val visualChange = signals.trend >= 0.62 || signals.central >= 0.13
        val distinctBehaviour = signals.plane >= 0.08 || signals.multiplier >= 0.12
        return independentSignals >= 2 && visualChange && distinctBehaviour
    }

    /**
     * Learn gradual normal drift, but freeze the reference as soon as two
     * independent channels begin to show an unusual change.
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

    /** Confirmation responds to measured frame cadence, not elapsed round length. */
    fun requiredConfirmations(frameDeltaMs: Long, independentSignals: Int): Int =
        if (frameDeltaMs >= 90L || independentSignals >= 3) 2 else 3
}
