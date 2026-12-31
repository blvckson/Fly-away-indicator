package com.blvckson.flyawayindicator

import android.graphics.Bitmap
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Bottom edge of the active flight chart. Landscape Aviator places the aircraft
 * lower in the graph (observed around 0.76–0.78 of screen height); a 0.70 cut
 * silently discarded those real aircraft samples. Keep the scan above the lower
 * betting controls while including the full plotted flight path.
 */
internal fun flightScanBottomFraction(isLandscape: Boolean): Float =
    if (isLandscape) 0.86f else 0.52f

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
    private var previousPlaneX = Float.NaN
    private var previousPlaneY = Float.NaN
    private var previousPlaneAtMs = 0L
    private var planeVelocityX = 0.0
    private var planeVelocityY = 0.0
    private var upRightHits = 0

    // Monitoring is a session-level lifecycle. Individual round notifications may
    // clear trajectory history, but they must never switch the monitor off.
    @Volatile private var monitoringActive = false
    private var currentRoundActive = false
    private var monitoringActivationCount = 0
    private var roundStartNotificationCount = 0
    private var roundEndNotificationCount = 0

    internal val isMonitoringActive: Boolean
        get() = monitoringActive

    internal val activationCountForTest: Int
        get() = monitoringActivationCount

    internal val roundStartCountForTest: Int
        get() = roundStartNotificationCount

    internal val roundEndCountForTest: Int
        get() = roundEndNotificationCount

    /**
     * Announces the start of a round and activates monitoring only once per
     * service session. The current visual track is preserved: it is the evidence
     * that caused this round to be recognized in the first place.
     *
     * @return true only when this call activates the detector for the session.
     */
    fun notifyRoundStarted(): Boolean {
        val activatedNow = !monitoringActive
        if (activatedNow) {
            monitoringActive = true
            monitoringActivationCount++
        }
        currentRoundActive = true
        roundStartNotificationCount++
        return activatedNow
    }

    /**
     * Announces a round end. The session remains active and GREEN; only the
     * aircraft/candidate history tied to the completed round is cleared.
     */
    fun notifyRoundEnded() {
        if (monitoringActive && currentRoundActive) {
            roundEndNotificationCount++
        }
        currentRoundActive = false
        clearRoundTracking()
    }

    /** Called only when the monitoring service/session itself is stopped. */
    fun stopMonitoring() {
        monitoringActive = false
        currentRoundActive = false
        clearRoundTracking()
    }

    fun inspect(frame: Bitmap, nowMs: Long = SystemClock.elapsedRealtime()): LiveScreenState {
        val w = frame.width
        val h = frame.height
        val step = max(2, minOf(w, h) / 240)
        // Exclude landscape betting/history panels and the top multiplier-history
        // strip. The aircraft is rendered inside the active graph in both layouts.
        val gx0 = (w * if (w > h) 0.19 else 0.04).toInt()
        val gx1 = (w * 0.98).toInt()
        val gy0 = (h * 0.13).toInt()
        val gy1 = (h * flightScanBottomFraction(isLandscape = w > h)).toInt()
        val cols = max(1, (gx1 - gx0 + step - 1) / step)
        val rows = max(1, (gy1 - gy0 + step - 1) / step)
        val redMask = BooleanArray(cols * rows)
        var bright = 0
        var total = 0

        for (gy in 0 until rows) {
            val y = (gy0 + gy * step).coerceAtMost(h - 1)
            for (gx in 0 until cols) {
                val x = (gx0 + gx * step).coerceAtMost(w - 1)
                val color = frame.getPixel(x, y)
                val r = (color shr 16) and 255
                val g = (color shr 8) and 255
                val b = color and 255
                redMask[gy * cols + gx] =
                    r > 155 && r > g * 1.28 && r > b * 1.25 && (r - g) > 45
                if ((r + g + b) / 3 > 185) bright++
                total++
            }
        }

        // The red flight trail touches the aircraft and makes one enormous red
        // connected component. Keep only dense 3x3 red neighbourhoods first; this
        // removes the thin trail while preserving the thicker aircraft silhouette.
        val denseMask = BooleanArray(redMask.size)
        for (y in 1 until rows - 1) {
            for (x in 1 until cols - 1) {
                var neighbours = 0
                for (dy in -1..1) for (dx in -1..1) {
                    if (redMask[(y + dy) * cols + (x + dx)]) neighbours++
                }
                denseMask[y * cols + x] = neighbours >= 6
            }
        }
        // Reconnect small gaps inside the aircraft silhouette without restoring the
        // long one-pixel graph curve that was removed above.
        val aircraftMask = BooleanArray(redMask.size)
        for (y in 0 until rows) {
            for (x in 0 until cols) {
                var present = false
                for (dy in -1..1) for (dx in -1..1) {
                    val ny = y + dy
                    val nx = x + dx
                    if (ny in 0 until rows && nx in 0 until cols &&
                        denseMask[ny * cols + nx]) present = true
                }
                aircraftMask[y * cols + x] = present
            }
        }

        val seen = BooleanArray(aircraftMask.size)
        var bestCount = 0
        var bestX = Float.NaN
        var bestY = Float.NaN
        var bestAspect = 0.0
        var bestSelectionScore = Double.NEGATIVE_INFINITY
        val trackFresh = !lastPlaneX.isNaN() && lastPlaneAtMs > 0L &&
            nowMs - lastPlaneAtMs in 1L..900L
        val trackDt = if (lastPlaneAtMs > 0L) (nowMs - lastPlaneAtMs).coerceIn(1L, 900L) else 1L
        val predictedX = if (trackFresh) {
            lastPlaneX + (planeVelocityX * trackDt * 0.55).toFloat()
        } else Float.NaN
        val predictedY = if (trackFresh) {
            lastPlaneY + (planeVelocityY * trackDt * 0.55).toFloat()
        } else Float.NaN
        val trackRadius = max(28.0, minOf(w, h) * 0.14)
        val maxComponentCount = max(650, aircraftMask.size / 45)
        val componentLimit = maxComponentCount
        val queue = IntArray(aircraftMask.size)
        for (start in aircraftMask.indices) {
            if (!aircraftMask[start] || seen[start]) continue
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
                    if (aircraftMask[ni] && !seen[ni]) {
                        seen[ni] = true
                        queue[tail++] = ni
                    }
                }
            }
            val bw = max(1, maxX - minX + 1)
            val bh = max(1, maxY - minY + 1)
            val aspect = bw.toDouble() / bh
            val maxComponentWidth = max(45, cols / 3)
            val maxComponentHeight = max(28, rows / 5)
            // A plane glyph is a dense, horizontally elongated shape. The large
            // central multiplier/vertical trail and thin graph curve are rejected.
            val compact = count in 8..maxComponentCount &&
                bw <= maxComponentWidth && bh <= maxComponentHeight &&
                aspect in 1.0..6.0
            val cx = gx0 + (sumX / count * step).toFloat()
            val cy = gy0 + (sumY / count * step).toFloat()
            val inFlightArea = cx in (gx0.toFloat())..(gx1.toFloat()) &&
                cy in (gy0.toFloat())..(gy1.toFloat())
            if (compact && inFlightArea) {
                // Follow the same aircraft across frames. Predict its next position
                // using its recent velocity and reject distant red UI candidates.
                val distance = if (trackFresh) {
                    sqrt(
                        (cx - predictedX) * (cx - predictedX) +
                            (cy - predictedY) * (cy - predictedY)
                    ).toDouble()
                } else 0.0
                if (!trackFresh || distance <= trackRadius) {
                    val continuity = if (trackFresh) {
                        (1.0 - distance / trackRadius).coerceIn(0.0, 1.0)
                    } else 0.0
                    val areaQuality = (count.toDouble() / 250.0).coerceIn(0.0, 1.0)
                    val selectionScore = if (trackFresh) {
                        continuity * 0.85 + areaQuality * 0.15
                    } else areaQuality
                    if (selectionScore > bestSelectionScore) {
                        bestSelectionScore = selectionScore
                        bestCount = count
                        bestX = cx
                        bestY = cy
                        bestAspect = aspect
                    }
                }
            }
        }

        if (!bestX.isNaN()) {
            if (!lastPlaneX.isNaN() && lastPlaneAtMs > 0L &&
                nowMs - lastPlaneAtMs in 1L..900L) {
                val deltaMs = (nowMs - lastPlaneAtMs).coerceAtLeast(1L).toDouble()
                val dx = bestX - lastPlaneX
                val dy = bestY - lastPlaneY
                val measuredVx = dx / deltaMs
                val measuredVy = dy / deltaMs
                planeVelocityX = planeVelocityX * 0.45 + measuredVx * 0.55
                planeVelocityY = planeVelocityY * 0.45 + measuredVy * 0.55
                val minimumForward = max(1.0f, w * 0.001f)
                val allowedBackstep = max(2.5f, w * 0.006f)
                val directionallyConsistent = dx >= -allowedBackstep &&
                    dy <= h * 0.006f &&
                    (dx >= minimumForward || dy <= -h * 0.001f)
                if (directionallyConsistent) {
                    upRightHits = (upRightHits + 1).coerceAtMost(5)
                } else {
                    upRightHits = max(0, upRightHits - 1)
                }
            } else {
                planeVelocityX = 0.0
                planeVelocityY = 0.0
                upRightHits = 0
            }
            previousPlaneX = lastPlaneX
            previousPlaneY = lastPlaneY
            previousPlaneAtMs = lastPlaneAtMs
            lastPlaneX = bestX
            lastPlaneY = bestY
            lastPlaneAtMs = nowMs
        } else if (lastPlaneAtMs == 0L || nowMs - lastPlaneAtMs > 900L) {
            lastPlaneX = Float.NaN
            lastPlaneY = Float.NaN
            lastPlaneAtMs = 0L
            previousPlaneX = Float.NaN
            previousPlaneY = Float.NaN
            previousPlaneAtMs = 0L
            planeVelocityX = 0.0
            planeVelocityY = 0.0
            upRightHits = 0
        }
        val planeMotionScore = (upRightHits / 4.0).coerceIn(0.0, 1.0)

        val central = centralAppearance(frame)
        val planeScore = if (bestCount > 0) (bestCount / 16.0).coerceIn(0.08, 1.0) else 0.0
        val brightScore = bright.toDouble() / max(1, total)
        val sceneScore = (planeScore * 0.48 + central * 0.42 +
            brightScore.coerceIn(0.0, 1.0) * 0.10).coerceIn(0.0, 1.0)

        val centralThreshold = if (w > h) 0.008 else 0.07
        val candidate = bestCount in 8..componentLimit &&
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

    /**
     * Compatibility reset for round-scoped visual history. It deliberately does
     * not deactivate the monitor session.
     */
    fun reset() {
        clearRoundTracking()
    }

    private fun clearRoundTracking() {
        lastPlaneX = Float.NaN
        lastPlaneY = Float.NaN
        previousPlaneX = Float.NaN
        previousPlaneY = Float.NaN
        previousPlaneAtMs = 0L
        planeVelocityX = 0.0
        planeVelocityY = 0.0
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