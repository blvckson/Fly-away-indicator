package com.blvckson.flyawayindicator

import android.graphics.Bitmap
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

data class LiveScreenState(
    val isLive: Boolean,
    val planeScore: Double,
    val multiplierVisualScore: Double,
    val sceneScore: Double,
    val planeX: Float = Float.NaN,
    val planeY: Float = Float.NaN,
    val planeMotionScore: Double = 0.0
)

/**
 * Conservative Aviator scene gate. A screen change alone is never evidence of a
 * round: we require a compact red aircraft-like visual in the flight region and
 * a separate central game/multiplier-area signal.
 *
 * Live confirmation uses elapsed time and a short missed-frame tolerance rather
 * than requiring a fixed number of frames at every capture rate.
 */
class LiveScreenDetector {
    private var lastPlaneX = Float.NaN
    private var lastPlaneY = Float.NaN
    private var candidateSinceMs = 0L
    private var lastCandidateAtMs = 0L
    private var candidateHits = 0
    private var lastPlaneAtMs = 0L
    private var upRightHits = 0

    fun inspect(frame: Bitmap, nowMs: Long = SystemClock.elapsedRealtime()): LiveScreenState {
        val w = frame.width
        val h = frame.height
        val step = max(2, minOf(w, h) / 240)
        val gx0 = (w * 0.04).toInt()
        val gx1 = (w * 0.96).toInt()
        // Keep portrait detection inside the Aviator graph. The old 74% scan
        // extended into betting controls and could latch onto red UI borders.
        val gy0 = (h * if (w > h) 0.08 else 0.13).toInt()
        val gy1 = (h * if (w > h) 0.62 else 0.54).toInt()
        val cols = max(1, (gx1 - gx0 + step - 1) / step)
        val rows = max(1, (gy1 - gy0 + step - 1) / step)
        val redMask = BooleanArray(cols * rows)
        var bright = 0
        var total = 0

        for (gy in 0 until rows) {
            val y = (gy0 + gy * step).coerceAtMost(h - 1)
            for (gx in 0 until cols) {
                val x = (gx0 + gx * step).coerceAtMost(w - 1)
                val c = frame.getPixel(x, y)
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                redMask[gy * cols + gx] =
                    r > 155 && r > g * 1.28 && r > b * 1.25 && (r - g) > 45
                if ((r + g + b) / 3 > 185) bright++
                total++
            }
        }

        val seen = BooleanArray(redMask.size)
        var bestCount = 0
        var bestX = Float.NaN
        var bestY = Float.NaN
        var bestAspect = 0.0
        var bestSelectionScore = Double.NEGATIVE_INFINITY
        val trackFresh = !lastPlaneX.isNaN() && lastPlaneAtMs > 0L &&
            nowMs - lastPlaneAtMs in 1L..650L
        val trackRadius = max(36.0, minOf(w, h) * 0.22)
        val maxComponentCount = max(160, redMask.size / 110)
        val componentLimit = if (w > h) maxComponentCount else 160
        val queue = IntArray(redMask.size)
        for (start in redMask.indices) {
            if (!redMask[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var count = 0
            var minX = cols
            var maxX = 0
            var minY = rows
            var maxY = 0
            var sumX = 0.0
            var sumY = 0.0
            while (head < tail) {
                val idx = queue[head++]
                val x = idx % cols
                val y = idx / cols
                count++
                minX = minOf(minX, x); maxX = maxOf(maxX, x)
                minY = minOf(minY, y); maxY = maxOf(maxY, y)
                sumX += x; sumY += y
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx; val ny = y + dy
                    if (nx !in 0 until cols || ny !in 0 until rows) continue
                    val ni = ny * cols + nx
                    if (redMask[ni] && !seen[ni]) {
                        seen[ni] = true
                        queue[tail++] = ni
                    }
                }
            }
            val bw = max(1, maxX - minX + 1)
            val bh = max(1, maxY - minY + 1)
            val aspect = bw.toDouble() / bh
            val maxComponentWidth = max(30, cols / 7)
            val maxComponentHeight = max(22, rows / 6)
            // Preserve the established component-selection behavior. The OCR
            // verifier now independently distinguishes white live multipliers
            // from red results and waiting screens.
            val compact = count in 2..maxComponentCount &&
                bw <= maxComponentWidth && bh <= maxComponentHeight &&
                aspect in 0.30..5.2
            val cx = gx0 + (sumX / count * step).toFloat()
            val cy = gy0 + (sumY / count * step).toFloat()
            val flightBottom = h * (if (w > h) 0.58f else 0.52f)
            val inFlightArea = cx in (w * 0.04f)..(w * 0.96f) &&
                cy in (h * 0.08f)..flightBottom
            if (compact && inFlightArea) {
                // Prefer a red aircraft candidate that continues from the previous
                // location. This reduces jumps to unrelated red buttons, logos and
                // promotional artwork elsewhere on the screen.
                val distance = if (trackFresh) {
                    sqrt(
                        (cx - lastPlaneX) * (cx - lastPlaneX) +
                            (cy - lastPlaneY) * (cy - lastPlaneY)
                    ).toDouble()
                } else {
                    0.0
                }
                val continuity = if (trackFresh) {
                    (1.0 - distance / trackRadius).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                val areaQuality = (count.toDouble() / 28.0).coerceIn(0.0, 1.0)
                val selectionScore = if (trackFresh) {
                    continuity * 0.78 + areaQuality * 0.22
                } else {
                    areaQuality
                }
                if (selectionScore > bestSelectionScore) {
                    bestSelectionScore = selectionScore
                    bestCount = count
                    bestX = cx
                    bestY = cy
                    bestAspect = aspect
                }
            }
        }

        if (!bestX.isNaN()) {
            if (!lastPlaneX.isNaN() && lastPlaneAtMs > 0L &&
                nowMs - lastPlaneAtMs in 1L..650L) {
                val dx = bestX - lastPlaneX
                val dy = bestY - lastPlaneY
                val minimumForward = max(1.5f, w * 0.0015f)
                val allowedBackstep = max(3.0f, w * 0.008f)
                val directionallyConsistent = dx >= -allowedBackstep &&
                    dy <= h * 0.008f &&
                    (dx >= minimumForward || dy <= -h * 0.0015f)
                if (directionallyConsistent) {
                    upRightHits = (upRightHits + 1).coerceAtMost(5)
                } else {
                    upRightHits = max(0, upRightHits - 1)
                }
            } else {
                upRightHits = 0
            }
            lastPlaneX = bestX
            lastPlaneY = bestY
            lastPlaneAtMs = nowMs
        } else if (lastPlaneAtMs == 0L || nowMs - lastPlaneAtMs > 700L) {
            lastPlaneX = Float.NaN
            lastPlaneY = Float.NaN
            lastPlaneAtMs = 0L
            upRightHits = 0
        }
        val planeMotionScore = (upRightHits / 4.0).coerceIn(0.0, 1.0)

        val central = centralAppearance(frame)
        val planeScore = if (bestCount > 0) (bestCount / 16.0).coerceIn(0.08, 1.0) else 0.0
        val brightScore = bright.toDouble() / max(1, total)
        val sceneScore = (planeScore * 0.48 + central * 0.42 +
            brightScore.coerceIn(0.0, 1.0) * 0.10).coerceIn(0.0, 1.0)

        val centralThreshold = if (w > h) 0.008 else 0.07
        val candidate = bestCount in 2..componentLimit &&
            bestAspect in 0.35..4.8 &&
            central >= centralThreshold &&
            sceneScore >= 0.16

        if (candidate) {
            if (lastCandidateAtMs == 0L || nowMs - lastCandidateAtMs > 650L) {
                candidateSinceMs = nowMs
                candidateHits = 1
            } else {
                candidateHits = (candidateHits + 1).coerceAtMost(8)
            }
            lastCandidateAtMs = nowMs
        } else if (lastCandidateAtMs > 0L && nowMs - lastCandidateAtMs > 500L) {
            candidateSinceMs = 0L
            lastCandidateAtMs = 0L
            candidateHits = 0
        }

        val candidateFresh = lastCandidateAtMs > 0L && nowMs - lastCandidateAtMs <= 500L
        val candidateMature = candidateSinceMs > 0L && nowMs - candidateSinceMs >= 180L
        val live = candidateHits >= 2 && candidateFresh && candidateMature

        return LiveScreenState(
            live, planeScore, central, sceneScore,
            bestX, bestY, planeMotionScore
        )
    }

    fun reset() {
        lastPlaneX = Float.NaN
        lastPlaneY = Float.NaN
        candidateSinceMs = 0L
        lastCandidateAtMs = 0L
        candidateHits = 0
        lastPlaneAtMs = 0L
        upRightHits = 0
    }

    private fun centralAppearance(frame: Bitmap): Double {
        val w = frame.width
        val h = frame.height
        val x0 = (w * 0.24).toInt()
        val x1 = (w * 0.76).toInt()
        val y0 = (h * 0.14).toInt()
        val y1 = (h * 0.50).toInt()
        var bright = 0
        var red = 0
        var varied = 0
        var n = 0
        var previous = -1
        for (y in y0 until y1 step 8) for (x in x0 until x1 step 8) {
            val c = frame.getPixel(x, y)
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            if ((r + g + b) / 3 > 160) bright++
            if (r > 145 && r > g * 1.20 && r > b * 1.20) red++
            val luminance = (r * 3 + g * 6 + b) / 10
            if (previous >= 0 && abs(luminance - previous) > 24) varied++
            previous = luminance
            n++
        }
        val brightRatio = bright.toDouble() / max(1, n)
        val redRatio = red.toDouble() / max(1, n)
        val variation = varied.toDouble() / max(1, n)
        return (brightRatio * 0.55 + redRatio * 1.8 + variation * 0.35)
            .coerceIn(0.0, 1.0)
    }
}