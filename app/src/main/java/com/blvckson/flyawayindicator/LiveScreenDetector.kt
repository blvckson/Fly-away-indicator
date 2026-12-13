package com.blvckson.flyawayindicator

import android.graphics.Bitmap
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
    val aircraftBehaviourScore: Double = 0.0,
    val movementScore: Double = 0.0,
    val centralScore: Double = 0.0,
    val liveCandidate: Boolean = false,
    val stableHits: Int = 0,
    val missHits: Int = 0,
    val confidence: Double = 0.0,
    val identityConfirmed: Boolean = false
)

/**
 * Conservative Aviator scene gate. A screen change alone is never evidence of a
 * round: we require a compact red aircraft-like visual in the flight region and
 * a separate central game/multiplier-area signal over several consecutive frames.
 */
class LiveScreenDetector {
    private var lastPlaneX = Float.NaN
    private var lastPlaneY = Float.NaN
    private var stableHits = 0
    private var missHits = 0
    private var confidence = 0.0
    private var identityLatched = false
    private val aircraftBehaviourTracker = AircraftBehaviourTracker()
    // A brief detector miss must not turn a still-live round into a false
    // round boundary. The grace is separately gated by fresh CASH OUT OCR.
    private val planeDetectionGrace = PlaneDetectionGrace()
    private var lastSceneScore = 0.0
    private var lastAircraftBehaviour = AircraftBehaviourState()

    /**
     * Clear per-round aircraft tracking after a completed round.
     *
     * Aviator screen identity is session-scoped, not round-scoped: while the
     * verified game screen remains present, a new round must not need to
     * re-prove the same screen identity from scratch. Aircraft position,
     * movement and live-frame confirmation are still reset for every round.
     */
    fun resetRoundTracking() {
        lastPlaneX = Float.NaN
        lastPlaneY = Float.NaN
        stableHits = 0
        missHits = 0
        confidence = 0.0
        aircraftBehaviourTracker.reset()
        planeDetectionGrace.reset()
        lastSceneScore = 0.0
        lastAircraftBehaviour = AircraftBehaviourState()
    }

    /**
     * Clear only aircraft-motion history after a positively recognized fast
     * round restart. Keep the already-confirmed game identity/live gate, so a
     * one-frame boundary does not force the next flight to repeat screen setup.
     */
    fun resetRoundMotionBaseline() {
        lastPlaneX = Float.NaN
        lastPlaneY = Float.NaN
        aircraftBehaviourTracker.reset()
        planeDetectionGrace.reset()
        lastSceneScore = 0.0
        lastAircraftBehaviour = AircraftBehaviourState()
    }

    /** Clear all tracking only after the verified Aviator screen session ends. */
    fun resetTracking() {
        resetRoundTracking()
        identityLatched = false
    }

    internal fun inspect(
        frame: Bitmap,
        textEvidence: AviatorTextEvidence,
        multiplierSamples: Int,
        multiplierStabilityScore: Double
    ): LiveScreenState {
        val w = frame.width
        val h = frame.height
        // Use a denser scan so a small red plane on a portrait phone is not
        // skipped between sample points. OCR remains a separate start gate.
        val step = max(2, minOf(w, h) / 240)
        val gx0 = (w * 0.04).toInt()
        val gx1 = (w * 0.96).toInt()
        val gy0 = (h * 0.08).toInt()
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

        // Find compact connected red objects rather than treating all red pixels
        // on a changing screen (including red text/buttons) as an aircraft.
        val seen = BooleanArray(redMask.size)
        var bestCount = 0
        var bestX = Float.NaN
        var bestY = Float.NaN
        var bestAspect = 0.0
        var bestWidthNorm = 0.0
        var bestHeightNorm = 0.0
        val queue = IntArray(redMask.size)
        val maxComponentCount=max(160, redMask.size/110)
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
            // Exclude broad red labels/buttons and tiny noise. Aircraft icon sizes
            // vary with screen scale, so these are deliberately coarse bounds.
            // Scale bounds with the sampled screen grid. Different phones and
            // display scaling can make the same aircraft occupy different pixel counts.
            val maxComponentWidth=max(30, cols/7)
            val maxComponentHeight=max(22, rows/6)
            val compact = count in 2..maxComponentCount &&
                bw <= maxComponentWidth && bh <= maxComponentHeight &&
                aspect in 0.30..5.2
            val cx = gx0 + (sumX / count * step).toFloat()
            val cy = gy0 + (sumY / count * step).toFloat()
            // Ignore the very bottom UI and the far edges where unrelated red
            // buttons/status indicators are commonly found.
            val inFlightArea = cx in (w * 0.12f)..(w * 0.88f) &&
                cy in (h * 0.12f)..(h * 0.68f)
            if (compact && inFlightArea && count > bestCount) {
                bestCount = count
                bestX = cx
                bestY = cy
                bestAspect = aspect
                bestWidthNorm = (bw * step).toDouble() / w
                bestHeightNorm = (bh * step).toDouble() / h
            }
        }

        val planeDetectedThisFrame = !bestX.isNaN() && !bestY.isNaN()
        var movementScore = 0.0
        if (planeDetectedThisFrame && !lastPlaneX.isNaN()) {
            val d = sqrt((bestX - lastPlaneX) * (bestX - lastPlaneX) +
                (bestY - lastPlaneY) * (bestY - lastPlaneY))
            movementScore = (d / (w * 0.025)).coerceIn(0.0, 1.0)
        }

        val central = centralAppearance(frame)
        val rawPlaneScore = if (planeDetectedThisFrame) {
            (bestCount / 16.0).coerceIn(0.08, 1.0)
        } else 0.0

        // A plane may be hidden for one or two captures by a glow, graph redraw,
        // animation edge, or overlay. Retain the last known detector confidence
        // only while fresh OCR still identifies an active CASH OUT layout. An
        // explicit result/WAITING state immediately disables this grace.
        val nowWallMs = System.currentTimeMillis()
        val textAgeMs = nowWallMs - textEvidence.observedAtMillis
        val freshLiveUi = textEvidence.observedAtMillis > 0L &&
            textAgeMs in 0L..AviatorRoundLayoutPolicy.MAX_RESULT_TEXT_AGE_MS &&
            textEvidence.multiplierPresent &&
            textEvidence.gameControlsPresent &&
            textEvidence.cashOutPresent &&
            !textEvidence.endConfirmed &&
            !textEvidence.waitingForNextRoundPresent
        val planeGraceState = if (planeDetectedThisFrame) {
            planeDetectionGrace.onDetection(rawPlaneScore)
        } else {
            planeDetectionGrace.onMiss(
                allowGrace = identityLatched && freshLiveUi
            )
        }
        val planeGrace = planeGraceState.holding

        val aircraftBehaviour = when {
            planeDetectedThisFrame -> aircraftBehaviourTracker.observe(
                x = bestX.toDouble() / w,
                y = bestY.toDouble() / h,
                width = bestWidthNorm,
                height = bestHeightNorm,
                aspect = bestAspect
            ).also { lastAircraftBehaviour = it }
            planeGrace -> lastAircraftBehaviour
            else -> aircraftBehaviourTracker.miss().also {
                lastAircraftBehaviour = it
            }
        }

        if (planeDetectedThisFrame) {
            lastPlaneX = bestX
            lastPlaneY = bestY
        } else {
            lastPlaneX = Float.NaN
            lastPlaneY = Float.NaN
        }

        val planeScore = planeGraceState.score
        val brightScore = bright.toDouble() / max(1, total)
        val rawSceneScore = (planeScore * 0.48 + central * 0.42 +
            brightScore.coerceIn(0.0, 1.0) * 0.10).coerceIn(0.0, 1.0)
        val sceneScore = if (planeGrace) {
            max(rawSceneScore, max(0.16, lastSceneScore * planeGraceState.retention))
        } else rawSceneScore
        if (planeDetectedThisFrame) {
            lastSceneScore = sceneScore
        } else if (!planeGrace) {
            lastSceneScore = 0.0
        }

        // A compact aircraft-like object, a verified multiplier display and
        // sustained aircraft movement must corroborate the central game scene.
        val freshIdentityEvidence = AviatorIdentityPolicy.isConfirmed(
            textVerified = textEvidence.verified,
            multiplierPresent = textEvidence.multiplierPresent,
            aviatorLabelPresent = textEvidence.aviatorLabelPresent,
            gameControlsPresent = textEvidence.gameControlsPresent,
            multiplierBounds = textEvidence.multiplierBounds,
            multiplierSamples = multiplierSamples,
            multiplierStabilityScore = multiplierStabilityScore,
            aircraftBehaviourScore = aircraftBehaviour.score,
            aircraftMovementScore = aircraftBehaviour.movementScore,
            sceneScore = sceneScore
        )
        if (freshIdentityEvidence) identityLatched = true
        // Once the screen has been positively identified, tolerate an occasional
        // missed OCR frame; plane/scene tracking still has to remain live.
        val identityConfirmed = identityLatched
        val aircraftCandidate = planeDetectedThisFrame &&
            bestCount in 2..maxComponentCount &&
            bestAspect in 0.35..4.8
        val briefOcclusionCandidate = planeGrace && freshLiveUi
        val candidate = (aircraftCandidate || briefOcclusionCandidate) &&
            central >= 0.07 &&
            sceneScore >= 0.16 &&
            identityConfirmed

        if (candidate) {
            stableHits = (stableHits + 1).coerceAtMost(6)
            missHits = 0
            confidence = (confidence + 0.20).coerceAtMost(1.0)
        } else {
            missHits = (missHits + 1).coerceAtMost(6)
            stableHits = max(0, stableHits - 1)
            confidence = (confidence - 0.22).coerceAtLeast(0.0)
        }

        // Permit a two-frame start only when the aircraft and central scene are
        // unusually strong together. Ordinary candidates retain the three-frame
        // confirmation, protecting against red UI elements and splash-screen noise.
        val live = LiveStartPolicy.isConfirmed(
            stableHits = stableHits,
            missHits = missHits,
            confidence = confidence,
            centralScore = central,
            sceneScore = sceneScore,
            planeScore = planeScore
        )
        return LiveScreenState(
            live, planeScore, central, sceneScore,
            bestX, bestY, aircraftBehaviour.score,
            max(movementScore, aircraftBehaviour.movementScore),
            centralScore = central,
            liveCandidate = candidate,
            stableHits = stableHits,
            missHits = missHits,
            confidence = confidence,
            identityConfirmed = identityConfirmed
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
