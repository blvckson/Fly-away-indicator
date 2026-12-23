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
    val planeY: Float = Float.NaN
)

/**
 * Conservative Aviator scene gate. A screen change alone is never evidence of a
 * round: we require a compact red aircraft-like visual in the flight region and
 * a separate central game/multiplier-area signal.
 *
 * Live confirmation is elapsed-time based, not a fixed number of captured frames,
 * so different capture frame rates do not change the arming delay.
 */
class LiveScreenDetector {
    private var lastPlaneX = Float.NaN
    private var lastPlaneY = Float.NaN
    private var lastInspectAtMs = 0L
    private var candidateSinceMs = 0L
    private var lastCandidateAtMs = 0L
    private var missSinceMs = 0L
    private var confidence = 0.0

    fun inspect(frame: Bitmap, nowMs: Long = SystemClock.elapsedRealtime()): LiveScreenState {
        val w = frame.width
        val h = frame.height
        val step = max(2, minOf(w, h) / 240)
        val gx0 = (w * 0.04).toInt()
        val gx1 = (w * 0.96).toInt()
        val gy0 = (h * if (w > h) 0.08 else 0.14).toInt()
        val gy1 = (h * 0.74).toInt()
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
            // Reject components too large to be the aircraft before selecting the
            // best candidate. Previously oversized red outcome text could still
            // populate planeX/planeY and masquerade as a visible aircraft.
            val compact = count in 2..componentLimit &&
                bw <= maxComponentWidth && bh <= maxComponentHeight &&
                aspect in 0.30..5.2
            val cx = gx0 + (sumX / count * step).toFloat()
            val cy = gy0 + (sumY / count * step).toFloat()
            val inFlightArea = cx in (w * 0.04f)..(w * 0.98f) &&
                cy in (h * 0.08f)..(h * 0.56f)
            if (compact && inFlightArea && count > bestCount) {
                bestCount = count
                bestX = cx
                bestY = cy
                bestAspect = aspect
            }
        }

        var movementScore = 0.0
        if (!bestX.isNaN() && !lastPlaneX.isNaN()) {
            val d = sqrt((bestX - lastPlaneX) * (bestX - lastPlaneX) +
                (bestY - lastPlaneY) * (bestY - lastPlaneY))
            movementScore = (d / (w * 0.025)).coerceIn(0.0, 1.0)
        }
        if (!bestX.isNaN()) {
            lastPlaneX = bestX
            lastPlaneY = bestY
        } else {
            lastPlaneX = Float.NaN
            lastPlaneY = Float.NaN
        }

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

        val elapsedMs = if (lastInspectAtMs > 0L)
            (nowMs - lastInspectAtMs).coerceIn(1L, 600L) else 0L
        lastInspectAtMs = nowMs
        if (candidate) {
            if (lastCandidateAtMs == 0L || nowMs - lastCandidateAtMs > 650L) {
                candidateSinceMs = nowMs
            }
            lastCandidateAtMs = nowMs
            missSinceMs = 0L
            if (elapsedMs > 0L) {
                confidence = (confidence + elapsedMs / 420.0).coerceAtMost(1.0)
            }
        } else {
            if (missSinceMs == 0L) missSinceMs = nowMs
            if (elapsedMs > 0L) {
                confidence = (confidence - elapsedMs / 350.0).coerceAtLeast(0.0)
            }
            if (nowMs - missSinceMs >= 350L) {
                candidateSinceMs = 0L
                lastCandidateAtMs = 0L
            }
        }

        val candidateFresh = lastCandidateAtMs > 0L && nowMs - lastCandidateAtMs <= 650L
        val candidateMature = candidateSinceMs > 0L && nowMs - candidateSinceMs >= 320L
        val live = confidence >= 0.60 && candidateFresh && candidateMature

        return LiveScreenState(
            live, planeScore, central, sceneScore,
            bestX, bestY
        )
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