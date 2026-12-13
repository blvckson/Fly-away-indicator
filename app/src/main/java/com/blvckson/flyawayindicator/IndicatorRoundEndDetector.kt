package com.blvckson.flyawayindicator

import kotlin.math.sqrt

/**
 * Confirms the end of a round when the explicit "FLEW AWAY" OCR event was missed.
 *
 * Normal fallback: the aircraft is absent for 700 ms and fresh OCR confirms
 * the bet-ready result layout twice. Fast-transition fallback: a returning aircraft
 * matches the next-round opening geometry for two consecutive observations.
 * A separate live-OCR path covers very short flights whose aircraft may not travel
 * far enough to meet the normal distance threshold. It requires a measured prior
 * flight, a short absence, two distinct fresh live OCR results, and coherent
 * opening-position geometry. Geometry alone is never sufficient.
 * The first candidate frame is retained while confirmation is pending.
 */
internal class IndicatorRoundEndDetector(
    private val requiredPlaneAbsenceMs: Long = 700L,
    private val maximumTextAgeMs: Long = 1_200L,
    private val requiredBetReadyTextSamples: Int = 2,
    private val minimumRestartAbsenceMs: Long = 250L,
    private val minimumFlightProgress: Double = 0.08,
    private val maximumReturnToOpeningDistance: Double = 0.10,
    private val minimumRestartDisplacement: Double = 0.08,
    private val minimumShortFlightProgress: Double = 0.015,
    private val minimumShortRestartDisplacement: Double = 0.02,
    private val minimumShortRestartAbsenceMs: Long = 350L
) {
    private var planeSeenInRound = false
    private var planeMissingSinceMs = 0L
    private var lastTextObservedAtMs = 0L
    private var betReadyTextSamples = 0

    // A round can restart before OCR sees the new aircraft at its opening
    // coordinates. A fresh result-layout -> live-CASH-OUT transition is an
    // independent boundary signal, but it is accepted only after measured
    // flight progress, an aircraft-absence interval, and distinct OCR samples.
    private var postFlightBetReadySamples = 0
    private var resultBridgeArmed = false
    private var resultBridgeLiveTextSamples = 0
    private var resultBridgeLastLiveTextAtMs = 0L
    private var resultBridgePlaneFrames = 0
    private var resultBridgeLastPlaneFrameAtMs = 0L

    private var roundStartX = Float.NaN
    private var roundStartY = Float.NaN
    private var lastPlaneX = Float.NaN
    private var lastPlaneY = Float.NaN
    private var screenWidth = 0
    private var screenHeight = 0
    private var maximumFlightProgress = 0.0
    private var restartCandidateFrames = 0
    private var restartCandidateLiveTextSamples = 0
    private var restartCandidateLastTextAtMs = 0L
    private var restartCandidateBetReadyConfirmed = false
    private var restartCandidateShortFlightPath = false
    private var restartCandidateLastX = Float.NaN
    private var restartCandidateLastY = Float.NaN
    private var restartCandidateLastAtMs = 0L

    private val requiredRestartCandidateFrames = 2
    private val maximumRestartCandidateOpeningDistance =
        (maximumReturnToOpeningDistance + 0.12).coerceAtMost(0.25)
    private val maximumRestartCandidateStepDistance = 0.14

    init {
        require(requiredPlaneAbsenceMs >= 1L)
        require(maximumTextAgeMs >= 1L)
        require(requiredBetReadyTextSamples >= 2)
        require(minimumRestartAbsenceMs >= 1L)
        require(minimumFlightProgress in 0.0..1.0)
        require(maximumReturnToOpeningDistance in 0.0..1.0)
        require(minimumRestartDisplacement in 0.0..1.0)
        require(minimumShortFlightProgress in 0.0..minimumFlightProgress)
        require(minimumShortRestartDisplacement in 0.0..minimumRestartDisplacement)
        require(minimumShortRestartAbsenceMs >= minimumRestartAbsenceMs)
    }

    @Synchronized
    fun reset() {
        planeSeenInRound = false
        planeMissingSinceMs = 0L
        lastTextObservedAtMs = 0L
        betReadyTextSamples = 0
        postFlightBetReadySamples = 0
        resultBridgeArmed = false
        resetResultBridgeCandidate()
        roundStartX = Float.NaN
        roundStartY = Float.NaN
        lastPlaneX = Float.NaN
        lastPlaneY = Float.NaN
        screenWidth = 0
        screenHeight = 0
        maximumFlightProgress = 0.0
        clearRestartCandidate()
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
     * meaningful flight, sustained absence, and either two fresh BET-ready OCR
     * samples or two fresh live-flight OCR samples. Geometry alone is insufficient.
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
        // Start the absence epoch before counting OCR. This prevents old BET-ready
        // samples from the lobby/current flight being reused as end evidence.
        if (!planePresent && planeSeenInRound && planeMissingSinceMs == 0L) {
            planeMissingSinceMs = nowElapsedMs
            postFlightBetReadySamples = 0
            resultBridgeArmed = false
            resetResultBridgeCandidate()
        }

        // Only strictly newer OCR results count. A delayed callback or repeatedly
        // reused cached frame cannot manufacture multiple result/live samples.
        if (evidence.observedAtMillis > lastTextObservedAtMs) {
            lastTextObservedAtMs = evidence.observedAtMillis
            val freshText = isTextFresh(nowWallMs, evidence)
            val betReady = freshText && isBetReadyEvidence(evidence)
            val liveRestart = freshText && isLiveRestartEvidence(nowWallMs, evidence)

            if (betReady) {
                betReadyTextSamples =
                    (betReadyTextSamples + 1).coerceAtMost(requiredBetReadyTextSamples + 1)
                if (!planePresent && planeMissingSinceMs > 0L) {
                    postFlightBetReadySamples =
                        (postFlightBetReadySamples + 1).coerceAtMost(requiredBetReadyTextSamples)
                    if (postFlightBetReadySamples >= requiredBetReadyTextSamples) {
                        resultBridgeArmed = true
                    }
                }
            } else {
                betReadyTextSamples = 0
                if (!planePresent && planeMissingSinceMs > 0L) {
                    postFlightBetReadySamples = 0
                    resultBridgeArmed = false
                    resetResultBridgeCandidate()
                }
            }

            if (planePresent && resultBridgeArmed && liveRestart) {
                resultBridgeLiveTextSamples =
                    (resultBridgeLiveTextSamples + 1).coerceAtMost(requiredBetReadyTextSamples)
                resultBridgeLastLiveTextAtMs = evidence.observedAtMillis
            }
        }

        if (!planePresent) {
            clearRestartCandidate()
            resetResultBridgeCandidate()
            return false
        }

        if (planeMissingSinceMs > 0L) {

            // Keep the preceding flight's absence clock and last aircraft position
            // until a possible new aircraft survives the restart gate.
            if (restartCandidateFrames > 0) {
                if (isRestartCandidateContinuation(
                        nowElapsedMs, planeX, planeY, frameWidth, frameHeight
                    )
                ) {
                    if (evidence.observedAtMillis > restartCandidateLastTextAtMs &&
                        isLiveRestartEvidence(nowWallMs, evidence)
                    ) {
                        restartCandidateLiveTextSamples++
                        restartCandidateLastTextAtMs = evidence.observedAtMillis
                    }
                    restartCandidateFrames++
                    restartCandidateLastX = planeX
                    restartCandidateLastY = planeY
                    restartCandidateLastAtMs = nowElapsedMs
                    val hasFreshOcrConfirmation = if (restartCandidateShortFlightPath) {
                        // The relaxed distance threshold is available only to a
                        // verified live-flight candidate, so it must be corroborated
                        // by two distinct fresh live OCR results (not cached BET text).
                        restartCandidateLiveTextSamples >= requiredBetReadyTextSamples
                    } else {
                        restartCandidateBetReadyConfirmed ||
                            restartCandidateLiveTextSamples >= requiredBetReadyTextSamples
                    }
                    val requiredAbsenceMs = if (restartCandidateShortFlightPath) {
                        minimumShortRestartAbsenceMs
                    } else {
                        minimumRestartAbsenceMs
                    }
                    return restartCandidateFrames >= requiredRestartCandidateFrames &&
                        nowElapsedMs >= planeMissingSinceMs &&
                        nowElapsedMs - planeMissingSinceMs >= requiredAbsenceMs &&
                        hasFreshOcrConfirmation
                }

                // The candidate failed continuity. Treat this as ordinary visual
                // reacquisition and cancel the previous round's missing-plane timer.
                clearRestartCandidate()
                planeMissingSinceMs = 0L
                betReadyTextSamples = 0
                planeSeenInRound = true
                updatePlanePosition(planeX, planeY, frameWidth, frameHeight)
                return false
            }

            val betReadyConfirmed =
                betReadyTextSamples >= requiredBetReadyTextSamples
            val liveTextConfirmed = isLiveRestartEvidence(nowWallMs, evidence)
            val normalRestartGeometry = isRestartStartFrame(
                nowElapsedMs, planeX, planeY, frameWidth, frameHeight
            )
            // Very short flights may not reach the normal 8%-of-screen travel gate.
            // This geometry is allowed to wait for the verified live OCR to arrive,
            // but it cannot start a candidate from BET-ready text alone.
            val shortFlightRestartGeometry = !normalRestartGeometry &&
                isRestartStartFrame(
                    nowElapsedMs, planeX, planeY, frameWidth, frameHeight,
                    allowShortFlight = true
                )
            // When the new aircraft is first detected far along its path, opening-
            // geometry matching is impossible. Accept that boundary only if the old
            // aircraft made measurable progress, was absent, two fresh BET-ready OCR
            // samples appeared during the gap, and two fresh live-CASH-OUT OCR samples
            // now confirm the new flight. A plane returning at the same old position
            // still cancels the candidate as ordinary detector reacquisition.
            if (resultBridgeArmed && !normalRestartGeometry && !shortFlightRestartGeometry) {
                val normalProgress = maximumFlightProgress >= minimumFlightProgress
                val shortProgress = maximumFlightProgress >= minimumShortFlightProgress
                val requiredAbsence = when {
                    normalProgress -> minimumRestartAbsenceMs
                    shortProgress -> minimumShortRestartAbsenceMs
                    else -> Long.MAX_VALUE
                }
                val width = if (frameWidth > 0) frameWidth else screenWidth
                val height = if (frameHeight > 0) frameHeight else screenHeight
                val hasPositionHistory = lastPlaneX.isFinite() && lastPlaneY.isFinite() &&
                    planeX.isFinite() && planeY.isFinite() && width > 0 && height > 0
                val diagonal = sqrt(width.toDouble() * width + height.toDouble() * height)
                    .coerceAtLeast(1.0)
                val restartDisplacement = if (hasPositionHistory) {
                    normalizedDistance(lastPlaneX, lastPlaneY, planeX, planeY, diagonal)
                } else 0.0
                val requiredDisplacement = if (normalProgress) {
                    minimumRestartDisplacement
                } else {
                    minimumShortRestartDisplacement
                }
                val clearlyDifferentFlightPosition =
                    hasPositionHistory && restartDisplacement >= requiredDisplacement

                if (requiredAbsence != Long.MAX_VALUE && clearlyDifferentFlightPosition) {
                    val previousPlaneFrameAt = resultBridgeLastPlaneFrameAtMs
                    resultBridgePlaneFrames = if (
                        previousPlaneFrameAt == 0L ||
                        nowElapsedMs <= previousPlaneFrameAt ||
                        nowElapsedMs - previousPlaneFrameAt > 750L
                    ) 1 else resultBridgePlaneFrames + 1
                    resultBridgeLastPlaneFrameAtMs = nowElapsedMs

                    val liveOcrIsFresh = resultBridgeLastLiveTextAtMs > 0L &&
                        nowWallMs >= resultBridgeLastLiveTextAtMs &&
                        nowWallMs - resultBridgeLastLiveTextAtMs <= maximumTextAgeMs
                    if (
                        nowElapsedMs >= planeMissingSinceMs &&
                        nowElapsedMs - planeMissingSinceMs >= requiredAbsence &&
                        resultBridgePlaneFrames >= requiredRestartCandidateFrames &&
                        resultBridgeLiveTextSamples >= requiredBetReadyTextSamples &&
                        liveOcrIsFresh
                    ) {
                        return true
                    }
                    // Preserve the old boundary only while the plane is clearly
                    // displaced and fresh live OCR is still being confirmed.
                    return false
                }
            }
            if (normalRestartGeometry || shortFlightRestartGeometry) {
                val canStartCandidate = if (shortFlightRestartGeometry) {
                    liveTextConfirmed
                } else {
                    betReadyConfirmed || liveTextConfirmed
                }
                if (canStartCandidate) {
                    restartCandidateFrames = 1
                    restartCandidateLiveTextSamples = if (liveTextConfirmed) 1 else 0
                    restartCandidateLastTextAtMs =
                        if (liveTextConfirmed) evidence.observedAtMillis else 0L
                    restartCandidateBetReadyConfirmed = betReadyConfirmed
                    restartCandidateShortFlightPath = shortFlightRestartGeometry
                    restartCandidateLastX = planeX
                    restartCandidateLastY = planeY
                    restartCandidateLastAtMs = nowElapsedMs
                }
                // Keep the absence clock and previous-flight geometry while the
                // returning aircraft is near its opening position. This is
                // important when the first fresh OCR result arrives a frame later.
                return false
            }

            // A plane returning away from the opening position is a temporary
            // detector miss, not proof of a new flight.
            planeMissingSinceMs = 0L
            betReadyTextSamples = 0
        }

        clearRestartCandidate()
        planeSeenInRound = true
        updatePlanePosition(planeX, planeY, frameWidth, frameHeight)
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
            restartCandidateFrames == 0 &&
            planeMissingSinceMs > 0L &&
            nowElapsedMs - planeMissingSinceMs >= requiredPlaneAbsenceMs &&
            betReadyTextSamples >= requiredBetReadyTextSamples &&
            isBetReadyEvidence(evidence) &&
            isTextFresh(nowWallMs, evidence)

    private fun isRestartStartFrame(
        nowElapsedMs: Long,
        planeX: Float,
        planeY: Float,
        frameWidth: Int,
        frameHeight: Int,
        allowShortFlight: Boolean = false
    ): Boolean {
        if (!planeSeenInRound || planeMissingSinceMs <= 0L ||
            nowElapsedMs < planeMissingSinceMs ||
            !planeX.isFinite() || !planeY.isFinite() ||
            !roundStartX.isFinite() || !roundStartY.isFinite() ||
            !lastPlaneX.isFinite() || !lastPlaneY.isFinite()
        ) return false

        val width = if (frameWidth > 0) frameWidth else screenWidth
        val height = if (frameHeight > 0) frameHeight else screenHeight
        if (width <= 0 || height <= 0) return false

        val diagonal = sqrt(width.toDouble() * width + height.toDouble() * height)
            .coerceAtLeast(1.0)
        val progress = normalizedDistance(roundStartX, roundStartY, lastPlaneX, lastPlaneY, diagonal)
        val returnedDistance = normalizedDistance(roundStartX, roundStartY, planeX, planeY, diagonal)
        val restartDisplacement = normalizedDistance(lastPlaneX, lastPlaneY, planeX, planeY, diagonal)

        val observedProgress = maxOf(maximumFlightProgress, progress)
        val normalFlightGeometry =
            observedProgress >= minimumFlightProgress &&
                restartDisplacement >= minimumRestartDisplacement
        val shortFlightGeometry = allowShortFlight &&
            observedProgress >= minimumShortFlightProgress &&
            restartDisplacement >= minimumShortRestartDisplacement
        return returnedDistance <= maximumReturnToOpeningDistance &&
            (normalFlightGeometry || shortFlightGeometry)
    }

    /**
     * A fresh multiplier plus the live CASH OUT control confirms that the
     * returning aircraft belongs to a newly started flight, not just a visual
     * detector reacquisition. Cached OCR samples never count twice.
     */
    private fun isLiveRestartEvidence(
        nowWallMs: Long,
        evidence: AviatorTextEvidence
    ): Boolean =
        evidence.verified &&
            evidence.multiplierPresent &&
            evidence.gameControlsPresent &&
            evidence.cashOutPresent &&
            !evidence.endConfirmed &&
            isTextFresh(nowWallMs, evidence)

    /** The returning aircraft must remain near the opening region across frames. */
    private fun isRestartCandidateContinuation(
        nowElapsedMs: Long,
        planeX: Float,
        planeY: Float,
        frameWidth: Int,
        frameHeight: Int
    ): Boolean {
        if (nowElapsedMs <= restartCandidateLastAtMs ||
            !planeX.isFinite() || !planeY.isFinite() ||
            !restartCandidateLastX.isFinite() || !restartCandidateLastY.isFinite() ||
            !roundStartX.isFinite() || !roundStartY.isFinite()
        ) return false

        val width = if (frameWidth > 0) frameWidth else screenWidth
        val height = if (frameHeight > 0) frameHeight else screenHeight
        if (width <= 0 || height <= 0) return false

        val diagonal = sqrt(width.toDouble() * width + height.toDouble() * height)
            .coerceAtLeast(1.0)
        val distanceFromOpening =
            normalizedDistance(roundStartX, roundStartY, planeX, planeY, diagonal)
        val movementSinceCandidate =
            normalizedDistance(restartCandidateLastX, restartCandidateLastY, planeX, planeY, diagonal)

        return distanceFromOpening <= maximumRestartCandidateOpeningDistance &&
            movementSinceCandidate <= maximumRestartCandidateStepDistance
    }

    private fun resetResultBridgeCandidate() {
        resultBridgeLiveTextSamples = 0
        resultBridgeLastLiveTextAtMs = 0L
        resultBridgePlaneFrames = 0
        resultBridgeLastPlaneFrameAtMs = 0L
    }

    private fun clearRestartCandidate() {
        restartCandidateFrames = 0
        restartCandidateLiveTextSamples = 0
        restartCandidateLastTextAtMs = 0L
        restartCandidateBetReadyConfirmed = false
        restartCandidateShortFlightPath = false
        restartCandidateLastX = Float.NaN
        restartCandidateLastY = Float.NaN
        restartCandidateLastAtMs = 0L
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
        // Count the first structurally complete OCR sample even while the wider
        // Aviator identity verifier is still on its 1/2 confirmation frame.
        // Fresh timestamps are counted separately above; CASH OUT still blocks
        // the result-layout fallback while a live flight is visible.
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
