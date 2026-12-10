package com.blvckson.flyawayindicator

import kotlin.math.sqrt

/**
 * Confirms the end of a round when the explicit "FLEW AWAY" OCR event was missed.
 *
 * Normal fallback: the aircraft is absent for 2.4 seconds and fresh OCR confirms
 * the bet-ready result layout twice. Fast-transition fallback: if a new aircraft
 * appears back at this round's opening position after a meaningful flight, a
 * short absence and two fresh bet-ready observations, it confirms the boundary
 * immediately. This prevents the old round clock and baseline leaking into the
 * next flight when the inter-round gap is shorter than 2.4 seconds.
 */
internal class IndicatorRoundEndDetector(
    private val requiredPlaneAbsenceMs: Long = 2_400L,
    private val maximumTextAgeMs: Long = 1_200L,
    private val requiredBetReadyTextSamples: Int = 2,
    private val minimumRestartAbsenceMs: Long = 500L,
    private val minimumFlightProgress: Double = 0.08,
    private val maximumReturnToOpeningDistance: Double = 0.10,
    private val minimumRestartDisplacement: Double = 0.08
) {
    private var planeSeenInRound = false
    private var planeMissingSinceMs = 0L
    private var lastTextObservedAtMs = 0L
    private var lastBetReadyObservedAtMs = 0L
    private var betReadyTextSamples = 0

    private var roundStartX = Float.NaN
    private var roundStartY = Float.NaN
    private var lastPlaneX = Float.NaN
    private var lastPlaneY = Float.NaN
    private var screenWidth = 0
    private var screenHeight = 0
    private var maximumFlightProgress = 0.0

    init {
        require(requiredPlaneAbsenceMs >= 1L)
        require(maximumTextAgeMs >= 1L)
        require(requiredBetReadyTextSamples >= 2)
        require(minimumRestartAbsenceMs >= 1L)
        require(minimumFlightProgress in 0.0..1.0)
        require(maximumReturnToOpeningDistance in 0.0..1.0)
        require(minimumRestartDisplacement in 0.0..1.0)
    }

    @Synchronized
    fun reset() {
        planeSeenInRound = false
        planeMissingSinceMs = 0L
        lastTextObservedAtMs = 0L
        lastBetReadyObservedAtMs = 0L
        betReadyTextSamples = 0
        roundStartX = Float.NaN
        roundStartY = Float.NaN
        lastPlaneX = Float.NaN
        lastPlaneY = Float.NaN
        screenWidth = 0
        screenHeight = 0
        maximumFlightProgress = 0.0
    }

    /** Seed identity and the opening aircraft position from the accepted live frame. */
    @Synchronized
    fun beginRound(
        planePresent: Boolean,
        lastObservedTextAtMs: Long,
        planeX: Float = Float.NaN,
        planeY: Float = Float.NaN,
        screenWidth: Int = 0,
        screenHeight: Int = 0
    ) {
        reset()
        planeSeenInRound = planePresent
        lastTextObservedAtMs = lastObservedTextAtMs
        this.screenWidth = screenWidth
        this.screenHeight = screenHeight
        if (planePresent && planeX.isFinite() && planeY.isFinite()) {
            roundStartX = planeX
            roundStartY = planeY
            lastPlaneX = planeX
            lastPlaneY = planeY
        }
    }

    /**
     * Returns true once when a plane reappears at the opening position after a
     * meaningful flight and a short, OCR-confirmed bet-ready interval.
     * Brief detector dropouts and stale/cached OCR cannot satisfy the gate.
     */
    @Synchronized
    fun observeFrame(
        nowElapsedMs: Long,
        nowWallMs: Long,
        planePresent: Boolean,
        evidence: AviatorTextEvidence,
        planeX: Float = Float.NaN,
        planeY: Float = Float.NaN,
        frameWidth: Int = screenWidth,
        frameHeight: Int = screenHeight
    ): Boolean {
        // Check the new-aircraft geometry before clearing the preceding aircraft's
        // absence timer or consuming a fresh CASH OUT sample from the new round.
        if (planePresent && planeMissingSinceMs > 0L &&
            isQuickNewRoundRestart(nowElapsedMs, nowWallMs, planeX, planeY, frameWidth, frameHeight)
        ) {
            return true
        }

        // Only strictly newer OCR results count. A delayed callback or repeatedly
        // reused cached frame cannot manufacture multiple result-screen samples.
        if (evidence.observedAtMillis > lastTextObservedAtMs) {
            lastTextObservedAtMs = evidence.observedAtMillis
            if (isBetReadyEvidence(evidence) && isTextFresh(nowWallMs, evidence)) {
                betReadyTextSamples =
                    (betReadyTextSamples + 1).coerceAtMost(requiredBetReadyTextSamples + 1)
                lastBetReadyObservedAtMs = evidence.observedAtMillis
            } else {
                betReadyTextSamples = 0
                lastBetReadyObservedAtMs = 0L
            }
        }

        if (planePresent) {
            if (planeMissingSinceMs > 0L) {
                planeMissingSinceMs = 0L
                betReadyTextSamples = 0
                lastBetReadyObservedAtMs = 0L
            }
            planeSeenInRound = true
            updatePlanePosition(planeX, planeY, frameWidth, frameHeight)
        } else if (planeSeenInRound && planeMissingSinceMs == 0L) {
            planeMissingSinceMs = nowElapsedMs
        }
        return false
    }

    /**
     * Confirm only after sustained aircraft absence and repeated, fresh result UI.
     * Brief detector loss, stale/unrelated text, or a visible CASH OUT control cannot
     * release the per-round alert lock.
     */
    @Synchronized
    fun isConfirmed(
        nowElapsedMs: Long,
        nowWallMs: Long,
        evidence: AviatorTextEvidence
    ): Boolean =
        planeSeenInRound &&
            planeMissingSinceMs > 0L &&
            nowElapsedMs - planeMissingSinceMs >= requiredPlaneAbsenceMs &&
            betReadyTextSamples >= requiredBetReadyTextSamples &&
            isBetReadyEvidence(evidence) &&
            isTextFresh(nowWallMs, evidence)

    private fun isQuickNewRoundRestart(
        nowElapsedMs: Long,
        nowWallMs: Long,
        planeX: Float,
        planeY: Float,
        frameWidth: Int,
        frameHeight: Int
    ): Boolean {
        if (!planeSeenInRound || !planeX.isFinite() || !planeY.isFinite() ||
            !roundStartX.isFinite() || !roundStartY.isFinite()
        ) return false

        val absentForMs = nowElapsedMs - planeMissingSinceMs
        if (absentForMs < minimumRestartAbsenceMs) return false
        if (betReadyTextSamples < requiredBetReadyTextSamples ||
            lastBetReadyObservedAtMs <= 0L ||
            nowWallMs < lastBetReadyObservedAtMs ||
            nowWallMs - lastBetReadyObservedAtMs > maximumTextAgeMs
        ) return false

        val width = if (frameWidth > 0) frameWidth else screenWidth
        val height = if (frameHeight > 0) frameHeight else screenHeight
        if (width <= 0 || height <= 0 || !lastPlaneX.isFinite() || !lastPlaneY.isFinite()) {
            return false
        }

        val diagonal = sqrt(width.toDouble() * width + height.toDouble() * height)
            .coerceAtLeast(1.0)
        val progress = normalizedDistance(roundStartX, roundStartY, lastPlaneX, lastPlaneY, diagonal)
        val returnedDistance = normalizedDistance(roundStartX, roundStartY, planeX, planeY, diagonal)
        val restartDisplacement = normalizedDistance(lastPlaneX, lastPlaneY, planeX, planeY, diagonal)

        return maxOf(maximumFlightProgress, progress) >= minimumFlightProgress &&
            returnedDistance <= maximumReturnToOpeningDistance &&
            restartDisplacement >= minimumRestartDisplacement
    }

    private fun updatePlanePosition(x: Float, y: Float, width: Int, height: Int) {
        if (!x.isFinite() || !y.isFinite()) return
        if (width > 0) screenWidth = width
        if (height > 0) screenHeight = height
        if (roundStartX.isFinite() && roundStartY.isFinite()) {
            val diagonal = sqrt(
                screenWidth.toDouble() * screenWidth + screenHeight.toDouble() * screenHeight
            ).coerceAtLeast(1.0)
            maximumFlightProgress = maxOf(
                maximumFlightProgress,
                normalizedDistance(roundStartX, roundStartY, x, y, diagonal)
            )
        } else {
            roundStartX = x
            roundStartY = y
        }
        lastPlaneX = x
        lastPlaneY = y
    }

    private fun normalizedDistance(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        diagonal: Double
    ): Double {
        val dx = (x2 - x1).toDouble()
        val dy = (y2 - y1).toDouble()
        return sqrt(dx * dx + dy * dy) / diagonal.coerceAtLeast(1.0)
    }

    private fun isBetReadyEvidence(evidence: AviatorTextEvidence): Boolean =
        evidence.verified &&
            evidence.multiplierPresent &&
            evidence.gameControlsPresent &&
            evidence.betButtonPresent &&
            !evidence.cashOutPresent &&
            !evidence.endConfirmed

    private fun isTextFresh(nowWallMs: Long, evidence: AviatorTextEvidence): Boolean =
        evidence.observedAtMillis > 0L &&
            nowWallMs >= evidence.observedAtMillis &&
            nowWallMs - evidence.observedAtMillis <= maximumTextAgeMs
}

/** Discard temporal pre-fly samples until two consecutive live observations return. */
internal class IndicatorReacquisitionGate(
    private val requiredStableFrames: Int = 2
) {
    private var pending = false
    private var stableFrames = 0

    val isPending: Boolean
        get() = pending

    init {
        require(requiredStableFrames >= 1)
    }

    fun reset() {
        pending = false
        stableFrames = 0
    }

    /** Returns true for recovered frames that must not enter pre-fly scoring. */
    fun shouldSkipScoring(
        roundActive: Boolean,
        phase: IndicatorPhase,
        visualLive: Boolean
    ): Boolean {
        if (!roundActive) {
            reset()
            return false
        }
        if (phase == IndicatorPhase.RED) return false
        if (!visualLive) {
            pending = true
            stableFrames = 0
            return false
        }
        if (phase != IndicatorPhase.GREEN || !pending) return false

        stableFrames++
        if (stableFrames >= requiredStableFrames) {
            pending = false
            stableFrames = 0
        }
        return true
    }
}
