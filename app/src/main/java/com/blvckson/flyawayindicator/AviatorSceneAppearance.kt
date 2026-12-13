package com.blvckson.flyawayindicator

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Descriptive measurements from the main Aviator flight area.
 *
 * These values document what appeared on screen. They are deliberately not
 * prediction scores and are not connected to the RED-warning decision.
 */
internal data class AviatorSceneAppearance(
    val graphRedCoverage: Double = 0.0,
    val graphRedRightExtent: Double = 0.0,
    val graphRedVerticalCenter: Double = 0.0,
    val blueGlowCoverage: Double = 0.0,
    val purpleGlowCoverage: Double = 0.0,
    val brightCoverage: Double = 0.0,
    val meanLuminance: Double = 0.0,
    val luminanceSpread: Double = 0.0,
    val edgeActivity: Double = 0.0,
    val redCoverageDelta: Double = 0.0,
    val redExtentDelta: Double = 0.0,
    val glowCoverageDelta: Double = 0.0,
    val luminanceDelta: Double = 0.0,
    val edgeActivityDelta: Double = 0.0
) {
    fun diagnosticLine(): String {
        return "graph red=${percent(graphRedCoverage)}% " +
            "extent=${percent(graphRedRightExtent)}% (Δ${signedPercent(redExtentDelta)}) " +
            "center=${percent(graphRedVerticalCenter)}%; " +
            "glow blue/purple=${percent(blueGlowCoverage)}/${percent(purpleGlowCoverage)}% " +
            "(Δ${signedPercent(glowCoverageDelta)}); " +
            "bright=${percent(brightCoverage)}%; " +
            "luma=${percent(meanLuminance)}±${percent(luminanceSpread)}% " +
            "(Δ${signedPercent(luminanceDelta)}); " +
            "edges=${percent(edgeActivity)}% " +
            "(Δ${signedPercent(edgeActivityDelta)}); " +
            "redΔ=${signedPercent(redCoverageDelta)}"
    }

    private fun percent(value: Double): Int =
        (value.coerceIn(0.0, 1.0) * 100.0).roundToInt()

    private fun signedPercent(value: Double): String {
        val amount = (value * 100.0).roundToInt()
        return if (amount > 0) "+$amount%" else "$amount%"
    }
}

/**
 * Samples a layout-aware region that contains the flight graph/sky, while
 * avoiding the lower bet panels on portrait and desktop layouts.
 *
 * We record red graph fill/trail extent, blue and purple glow, brightness,
 * luminance spread and spatial edge activity. The per-frame deltas describe
 * change only; they are not interpreted as evidence that a crash is near.
 */
internal class AviatorSceneAppearanceTracker {
    private var previous: AviatorSceneAppearance? = null

    fun reset() {
        previous = null
    }

    fun observe(frame: Bitmap): AviatorSceneAppearance {
        if (frame.width < 2 || frame.height < 2) return AviatorSceneAppearance()

        val landscape = frame.width > frame.height * 1.2
        val x0 = (frame.width * if (landscape) 0.28 else 0.05).toInt()
            .coerceIn(0, frame.width - 1)
        val x1 = (frame.width * 0.98).toInt().coerceIn(x0 + 1, frame.width)
        val y0 = (frame.height * 0.08).toInt().coerceIn(0, frame.height - 1)
        val y1 = (frame.height * if (landscape) 0.70 else 0.58).toInt()
            .coerceIn(y0 + 1, frame.height)

        // A compact fixed sampling grid keeps the work bounded on both a Tecno P703
        // portrait display and high-resolution desktop recordings in replay.
        val columns = 24
        val rows = 16
        var redCount = 0
        var blueCount = 0
        var purpleCount = 0
        var brightCount = 0
        var total = 0
        var redXSum = 0.0
        var redYSum = 0.0
        var rightmostRedX = -1
        var luminanceSum = 0.0
        var luminanceSquaredSum = 0.0
        var edgeSum = 0.0
        var edgePairs = 0

        for (gy in 0 until rows) {
            val y = (y0 + ((gy + 0.5) * (y1 - y0) / rows)).toInt()
                .coerceIn(y0, y1 - 1)
            var previousLuminance = Double.NaN
            for (gx in 0 until columns) {
                val x = (x0 + ((gx + 0.5) * (x1 - x0) / columns)).toInt()
                    .coerceIn(x0, x1 - 1)
                val color = frame.getPixel(x, y)
                val r = (color shr 16) and 255
                val g = (color shr 8) and 255
                val b = color and 255
                val luminance = (r * 0.299 + g * 0.587 + b * 0.114) / 255.0

                val red = r > 90 && r - g > 32 && r - b > 24 &&
                    r > g * 1.25 && r > b * 1.12
                val blue = b > 72 && b > r * 1.12 && b > g * 1.02
                val purple = r > 65 && b > 75 && r > g * 1.18 &&
                    b > g * 1.12 && abs(r - b) < 105

                if (red) {
                    redCount++
                    redXSum += gx.toDouble() / (columns - 1)
                    redYSum += gy.toDouble() / (rows - 1)
                    rightmostRedX = maxOf(rightmostRedX, gx)
                }
                if (blue) blueCount++
                if (purple) purpleCount++
                if (luminance >= 0.70) brightCount++
                luminanceSum += luminance
                luminanceSquaredSum += luminance * luminance
                if (!previousLuminance.isNaN()) {
                    edgeSum += abs(luminance - previousLuminance)
                    edgePairs++
                }
                previousLuminance = luminance
                total++
            }
        }

        val denominator = total.coerceAtLeast(1).toDouble()
        val mean = luminanceSum / denominator
        val variance = (luminanceSquaredSum / denominator - mean * mean).coerceAtLeast(0.0)
        val redRatio = redCount / denominator
        val blueRatio = blueCount / denominator
        val purpleRatio = purpleCount / denominator
        val extent = if (rightmostRedX >= 0) {
            rightmostRedX.toDouble() / (columns - 1)
        } else 0.0
        val redVerticalCenter = if (redCount > 0) redYSum / redCount else 0.0
        val edgeActivity = if (edgePairs > 0) {
            (edgeSum / edgePairs).coerceIn(0.0, 1.0)
        } else 0.0

        val old = previous
        val current = AviatorSceneAppearance(
            graphRedCoverage = redRatio,
            graphRedRightExtent = extent,
            graphRedVerticalCenter = redVerticalCenter,
            blueGlowCoverage = blueRatio,
            purpleGlowCoverage = purpleRatio,
            brightCoverage = brightCount / denominator,
            meanLuminance = mean,
            luminanceSpread = sqrt(variance),
            edgeActivity = edgeActivity,
            redCoverageDelta = if (old == null) 0.0 else redRatio - old.graphRedCoverage,
            redExtentDelta = if (old == null) 0.0 else extent - old.graphRedRightExtent,
            glowCoverageDelta = if (old == null) 0.0 else
                (blueRatio + purpleRatio) - (old.blueGlowCoverage + old.purpleGlowCoverage),
            luminanceDelta = if (old == null) 0.0 else mean - old.meanLuminance,
            edgeActivityDelta = if (old == null) 0.0 else edgeActivity - old.edgeActivity
        )
        previous = current
        return current
    }
}

/** Numeric multiplier progress is descriptive only and is never warning evidence. */
internal data class AviatorMultiplierProgress(
    val value: Double? = null,
    val delta: Double = 0.0,
    val growthPerSecond: Double = 0.0,
    val growthAccelerationPerSecondSquared: Double = 0.0,
    val samples: Int = 0,
    val reanchored: Boolean = false
) {
    fun diagnosticLine(): String {
        val number = value?.let { String.format(java.util.Locale.US, "%.3fx", it) } ?: "unread"
        return "multiplier=$number Δ=${String.format(java.util.Locale.US, "%+.3f", delta)}" +
            " rate=${String.format(java.util.Locale.US, "%.3f", growthPerSecond)}/s" +
            " accel=${String.format(java.util.Locale.US, "%+.3f", growthAccelerationPerSecondSquared)}/s²" +
            if (reanchored) " (re-anchored)" else ""
    }
}

/**
 * Tracks the OCR-visible multiplier's numeric progression only for replay reports.
 * Its output is intentionally excluded from PreFlyTiming and RED confirmation.
 */
internal class AviatorMultiplierProgressTracker {
    private var previousValue: Double? = null
    private var previousAtMillis = 0L
    private var previousRate = 0.0
    private var sampleCount = 0
    private var lastState = AviatorMultiplierProgress()

    fun reset() {
        previousValue = null
        previousAtMillis = 0L
        previousRate = 0.0
        sampleCount = 0
        lastState = AviatorMultiplierProgress()
    }

    fun observe(value: Double?, observedAtMillis: Long): AviatorMultiplierProgress {
        if (value == null || !value.isFinite() || value < 1.0 ||
            observedAtMillis <= 0L || observedAtMillis == previousAtMillis
        ) return lastState

        val oldValue = previousValue
        val oldAt = previousAtMillis
        if (oldValue == null || oldAt <= 0L || observedAtMillis < oldAt ||
            value + 0.000001 < oldValue
        ) {
            previousValue = value
            previousAtMillis = observedAtMillis
            previousRate = 0.0
            sampleCount++
            lastState = AviatorMultiplierProgress(
                value = value,
                samples = sampleCount,
                reanchored = oldValue != null
            )
            return lastState
        }

        val seconds = ((observedAtMillis - oldAt).coerceAtLeast(1L)) / 1000.0
        val delta = value - oldValue
        val rate = delta / seconds
        val acceleration = (rate - previousRate) / seconds
        previousValue = value
        previousAtMillis = observedAtMillis
        previousRate = rate
        sampleCount++
        lastState = AviatorMultiplierProgress(
            value = value,
            delta = delta,
            growthPerSecond = rate,
            growthAccelerationPerSecondSquared = acceleration,
            samples = sampleCount
        )
        return lastState
    }
}

/** A text-only state summary; no multiplier digits or monetary amounts are retained. */
internal fun AviatorTextEvidence.visualUiLine(): String {
    val mode = when {
        endConfirmed -> "RESULT"
        waitingForNextRoundPresent -> "WAITING"
        multiplierPresent && cashOutPresent -> "FLIGHT/CASH-OUT"
        multiplierPresent && betButtonPresent -> "FLIGHT/BET-READY"
        else -> "SCREEN/TRANSITION"
    }
    val labels = buildList {
        if (betButtonPresent) add("BET")
        if (cashOutPresent) add("CASH-OUT")
        if (cancelPresent) add("CANCEL")
        if (autoControlPresent) add("AUTO")
        if (waitingForNextRoundPresent) add("WAITING")
        if (winBannerPresent) add("WIN-TOAST")
        if (historyPanelPresent) add("HISTORY/PANEL")
        if (brandMarkPresent) add("BRAND")
        if (endConfirmed) add("FLEW-AWAY")
    }.ifEmpty { listOf("no-known-label") }
    return "UI=$mode [${labels.joinToString(",")}]"
}
