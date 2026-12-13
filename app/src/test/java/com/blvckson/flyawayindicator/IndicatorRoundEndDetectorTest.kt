package com.blvckson.flyawayindicator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorRoundEndDetectorTest {
    private fun readyEvidence(
        observedAt: Long,
        cashOutPresent: Boolean = false,
        waitingForNextRoundPresent: Boolean = false
    ) = AviatorTextEvidence(
        verified = true,
        multiplierPresent = true,
        aviatorLabelPresent = true,
        gameControlsPresent = true,
        betButtonPresent = true,
        cashOutPresent = cashOutPresent,
        endConfirmed = false,
        observedAtMillis = observedAt,
        waitingForNextRoundPresent = waitingForNextRoundPresent
    )

    private fun liveEvidence(observedAt: Long) = AviatorTextEvidence(
        verified = true,
        multiplierPresent = true,
        gameControlsPresent = true,
        betButtonPresent = false,
        cashOutPresent = true,
        endConfirmed = false,
        observedAtMillis = observedAt
    )

    private fun establishCandidate(detector: IndicatorRoundEndDetector) {
        detector.beginRound(planePresent = true, lastObservedTextAtMs = 10_000L)
        detector.observeFrame(1_100L, 10_100L, false, readyEvidence(10_100L))
        detector.observeFrame(1_400L, 10_400L, false, readyEvidence(10_400L))
        detector.observeFrame(2_900L, 11_900L, false, readyEvidence(11_900L))
    }

    @Test
    fun ocrMissFallbackConfirmsAfterSustainedPlaneLossAndFreshBetReadyText() {
        val detector = IndicatorRoundEndDetector()
        establishCandidate(detector)
        val evidence = readyEvidence(11_900L)

        // Plane absence began at 1,100 ms. The result layout must be confirmed
        // only after the 700ms absence window and two distinct fresh OCR samples.
        assertFalse(detector.isConfirmed(1_799L, 12_500L, evidence))
        assertTrue(detector.isConfirmed(1_800L, 12_500L, evidence))
    }

    @Test
    fun cashOutControlBlocksTheFallbackEvenWhenAPlaneIsMissing() {
        val detector = IndicatorRoundEndDetector()
        establishCandidate(detector)
        val cashOut = readyEvidence(11_900L, cashOutPresent = true)
        assertFalse(detector.isConfirmed(3_500L, 12_500L, cashOut))
    }

    @Test
    fun unrelatedOrStaleOcrCannotConfirmTheFallback() {
        val detector = IndicatorRoundEndDetector()
        establishCandidate(detector)
        val unrelated = AviatorTextEvidence(observedAtMillis = 11_900L)
        assertFalse(detector.isConfirmed(3_500L, 12_500L, unrelated))
        assertFalse(detector.isConfirmed(3_500L, 13_200L, readyEvidence(11_900L)))
    }

    @Test
    fun reacquiredAircraftCancelsThePendingRoundEndCandidate() {
        val detector = IndicatorRoundEndDetector()
        establishCandidate(detector)
        detector.observeFrame(3_000L, 12_000L, true, readyEvidence(12_000L))
        assertFalse(detector.isConfirmed(5_000L, 14_000L, readyEvidence(14_000L)))
    }

    @Test
    fun cachedPreRoundOcrDoesNotCountAsPostRoundEndEvidence() {
        val detector = IndicatorRoundEndDetector(maximumTextAgeMs = 5_000L)
        detector.beginRound(planePresent = true, lastObservedTextAtMs = 10_000L)
        val firstPostRoundSample = readyEvidence(10_100L)
        detector.observeFrame(1_100L, 10_100L, false, firstPostRoundSample)

        // The 700ms absence window has elapsed, but repeating the same cached
        // OCR timestamp still counts as only one post-round observation.
        detector.observeFrame(3_500L, 12_500L, false, firstPostRoundSample)
        assertFalse(detector.isConfirmed(3_500L, 12_500L, firstPostRoundSample))

        val secondPostRoundSample = readyEvidence(12_501L)
        detector.observeFrame(3_501L, 12_501L, false, secondPostRoundSample)
        assertTrue(detector.isConfirmed(3_501L, 12_501L, secondPostRoundSample))
    }

    @Test
    fun anUnseenAircraftCannotCauseAFalseRoundEnd() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(planePresent = false, lastObservedTextAtMs = 10_000L)
        detector.observeFrame(5_000L, 15_000L, false, readyEvidence(15_000L))
        detector.observeFrame(5_500L, 15_500L, false, readyEvidence(15_500L))
        assertFalse(detector.isConfirmed(10_000L, 20_000L, readyEvidence(20_000L)))
    }

    @Test
    fun quickNewRoundRestartEndsThePreviousRoundBeforeTheOldClockCanCarryOver() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )

        // The previous aircraft has travelled well away from its opening position.
        detector.observeFrame(
            1_100L, 10_100L, true,
            readyEvidence(10_100L, cashOutPresent = true),
            planeX = 350f, planeY = 900f,
            frameWidth = 1_000, frameHeight = 2_000
        )

        // A short inter-round interval supplies two distinct fresh BET-ready OCR
        // observations. It is deliberately shorter than the normal 2.4s fallback.
        detector.observeFrame(1_200L, 10_200L, false, readyEvidence(10_200L))
        detector.observeFrame(1_500L, 10_500L, false, readyEvidence(10_500L))

        // The first opening-position frame is only a candidate. It must not
        // erase the absence timer while a second coherent aircraft frame arrives.
        val firstRestartFrame = detector.observeFrame(
            1_700L, 10_700L, true, readyEvidence(10_700L),
            planeX = 105f, planeY = 1_495f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertFalse(firstRestartFrame)

        val restarted = detector.observeFrame(
            1_770L, 10_770L, true, readyEvidence(10_770L, cashOutPresent = true),
            planeX = 110f, planeY = 1_492f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertTrue(restarted)
    }

    @Test
    fun quickRestartDoesNotConfirmOnBriefLossOrInsufficientFlightProgress() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )
        detector.observeFrame(
            1_100L, 10_100L, true, readyEvidence(10_100L, cashOutPresent = true),
            planeX = 120f, planeY = 1_480f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        detector.observeFrame(1_200L, 10_200L, false, readyEvidence(10_200L))
        detector.observeFrame(1_500L, 10_500L, false, readyEvidence(10_500L))

        // Geometry is near the opening position, but this old flight never made
        // enough progress to prove that a separate round had completed.
        val restarted = detector.observeFrame(
            1_700L, 10_700L, true, readyEvidence(10_700L),
            planeX = 105f, planeY = 1_495f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertFalse(restarted)
    }

    @Test
    fun quickRestartDoesNotAcceptGeometryWithoutFreshOcr() {
        val detector = IndicatorRoundEndDetector(maximumTextAgeMs = 1_200L)
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )
        detector.observeFrame(
            1_100L, 10_100L, true, readyEvidence(10_100L, cashOutPresent = true),
            planeX = 350f, planeY = 900f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        detector.observeFrame(1_200L, 10_200L, false, AviatorTextEvidence(observedAtMillis = 10_200L))
        detector.observeFrame(1_500L, 10_500L, false, AviatorTextEvidence(observedAtMillis = 10_500L))

        val firstRestartFrame = detector.observeFrame(
            1_700L, 10_700L, true, AviatorTextEvidence(observedAtMillis = 10_700L),
            planeX = 105f, planeY = 1_495f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        val secondRestartFrame = detector.observeFrame(
            1_770L, 10_770L, true, AviatorTextEvidence(observedAtMillis = 10_770L),
            planeX = 110f, planeY = 1_492f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertFalse(firstRestartFrame)
        assertFalse(secondRestartFrame)
    }

    @Test
    fun quickRestartUsesTwoFreshLiveOcrSamplesWhenBetReadyIntervalWasMissed() {
        val detector = IndicatorRoundEndDetector(maximumTextAgeMs = 1_200L)
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )
        detector.observeFrame(
            1_100L, 10_100L, true, readyEvidence(10_100L, cashOutPresent = true),
            planeX = 350f, planeY = 900f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        detector.observeFrame(1_200L, 10_200L, false, AviatorTextEvidence(observedAtMillis = 10_200L))
        detector.observeFrame(1_500L, 10_500L, false, AviatorTextEvidence(observedAtMillis = 10_500L))

        fun liveEvidence(observedAt: Long) = AviatorTextEvidence(
            verified = true,
            multiplierPresent = true,
            gameControlsPresent = true,
            betButtonPresent = false,
            cashOutPresent = true,
            endConfirmed = false,
            observedAtMillis = observedAt
        )

        val firstRestartFrame = detector.observeFrame(
            1_700L, 10_700L, true, liveEvidence(10_700L),
            planeX = 105f, planeY = 1_495f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertFalse(firstRestartFrame)

        val secondRestartFrame = detector.observeFrame(
            1_770L, 10_770L, true, liveEvidence(10_770L),
            planeX = 110f, planeY = 1_492f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertTrue(secondRestartFrame)
    }


    @Test
    fun veryShortFlightRestartWaitsForTwoFreshLiveOcrSamplesBeforeReleasingTheOldRound() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )

        // This flight travels only about 3% of the screen diagonal: below the
        // normal 8% boundary, but enough to establish a measurable short flight.
        detector.observeFrame(
            1_050L, 10_050L, true, liveEvidence(10_050L),
            planeX = 170f, planeY = 1_500f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        detector.observeFrame(
            1_100L, 10_100L, false, AviatorTextEvidence(observedAtMillis = 10_100L)
        )
        detector.observeFrame(
            1_400L, 10_400L, false, AviatorTextEvidence(observedAtMillis = 10_400L)
        )

        // The plane returns before OCR has confirmed the new live layout.
        // The detector must keep the pending boundary rather than discarding it.
        val returnBeforeOcr = detector.observeFrame(
            1_700L, 10_700L, true, AviatorTextEvidence(observedAtMillis = 10_700L),
            planeX = 105f, planeY = 1_495f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertFalse(returnBeforeOcr)

        // Two subsequent distinct live OCR observations plus coherent geometry
        // and the 750ms absence prove this is a new flight, not a one-frame miss.
        val firstLiveOcr = detector.observeFrame(
            1_800L, 10_800L, true, liveEvidence(10_800L),
            planeX = 108f, planeY = 1_494f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        val secondLiveOcr = detector.observeFrame(
            1_900L, 10_900L, true, liveEvidence(10_900L),
            planeX = 110f, planeY = 1_492f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertFalse(firstLiveOcr)
        assertTrue(secondLiveOcr)
    }

    @Test
    fun ultraShortRoundRestartCanConfirmBeforeTheNewAircraftLeavesItsOpeningRegion() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )

        // The old flight travels enough to prove a real short round, then vanishes.
        detector.observeFrame(
            1_050L, 10_050L, true, liveEvidence(10_050L),
            planeX = 170f, planeY = 1_500f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        detector.observeFrame(
            1_100L, 10_100L, false, AviatorTextEvidence(observedAtMillis = 10_100L)
        )

        // The next flight reappears quickly. Two distinct live OCR samples and
        // coherent opening geometry must release the old round within 350ms.
        val first = detector.observeFrame(
            1_350L, 10_350L, true, liveEvidence(10_350L),
            planeX = 105f, planeY = 1_495f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        val second = detector.observeFrame(
            1_450L, 10_450L, true, liveEvidence(10_450L),
            planeX = 110f, planeY = 1_492f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertFalse(first)
        assertTrue(second)
    }

    @Test
    fun shortFlightRestartCannotReuseTheFirstLiveOcrTimestamp() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )
        detector.observeFrame(
            1_050L, 10_050L, true, liveEvidence(10_050L),
            planeX = 170f, planeY = 1_500f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        detector.observeFrame(
            1_100L, 10_100L, false, AviatorTextEvidence(observedAtMillis = 10_100L)
        )
        detector.observeFrame(
            1_400L, 10_400L, false, AviatorTextEvidence(observedAtMillis = 10_400L)
        )

        val returnBeforeOcr = detector.observeFrame(
            1_700L, 10_700L, true, AviatorTextEvidence(observedAtMillis = 10_700L),
            planeX = 105f, planeY = 1_495f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        val firstLiveOcr = detector.observeFrame(
            1_800L, 10_800L, true, liveEvidence(10_800L),
            planeX = 108f, planeY = 1_494f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        val reusedOcrFrame = detector.observeFrame(
            1_900L, 10_900L, true, liveEvidence(10_800L),
            planeX = 110f, planeY = 1_492f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertFalse(returnBeforeOcr)
        assertFalse(firstLiveOcr)
        assertFalse(reusedOcrFrame)
    }

    @Test
    fun quickRestartCannotCountTheSameLiveOcrSampleTwice() {
        val detector = IndicatorRoundEndDetector(maximumTextAgeMs = 1_200L)
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )
        detector.observeFrame(
            1_100L, 10_100L, true, readyEvidence(10_100L, cashOutPresent = true),
            planeX = 350f, planeY = 900f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        detector.observeFrame(1_200L, 10_200L, false, AviatorTextEvidence(observedAtMillis = 10_200L))
        detector.observeFrame(1_500L, 10_500L, false, AviatorTextEvidence(observedAtMillis = 10_500L))

        fun liveEvidence() = AviatorTextEvidence(
            verified = true,
            multiplierPresent = true,
            gameControlsPresent = true,
            cashOutPresent = true,
            endConfirmed = false,
            observedAtMillis = 10_700L
        )

        assertFalse(
            detector.observeFrame(
                1_700L, 10_700L, true, liveEvidence(),
                planeX = 105f, planeY = 1_495f,
                frameWidth = 1_000, frameHeight = 2_000
            )
        )
        assertFalse(
            detector.observeFrame(
                1_770L, 10_770L, true, liveEvidence(),
                planeX = 110f, planeY = 1_492f,
                frameWidth = 1_000, frameHeight = 2_000
            )
        )
        assertFalse(
            detector.observeFrame(
                1_840L, 10_840L, true, liveEvidence(),
                planeX = 115f, planeY = 1_488f,
                frameWidth = 1_000, frameHeight = 2_000
            )
        )
    }

    @Test
    fun ordinaryPlaneReacquisitionAwayFromOpeningCancelsTheEndCandidate() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )
        detector.observeFrame(
            1_100L, 10_100L, true, readyEvidence(10_100L),
            planeX = 350f, planeY = 900f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        detector.observeFrame(1_200L, 10_200L, false, readyEvidence(10_200L))
        detector.observeFrame(1_500L, 10_500L, false, readyEvidence(10_500L))

        // The same old aircraft reappears at its previous position, not the
        // round-opening position. This is a detector reacquisition, not a restart.
        val reacquired = detector.observeFrame(
            1_700L, 10_700L, true, readyEvidence(10_700L),
            planeX = 350f, planeY = 900f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertFalse(reacquired)
        assertFalse(detector.isConfirmed(5_000L, 14_000L, readyEvidence(14_000L)))
    }

    @Test
    fun aOneOrTwoFrameMissRequiresTwoFreshFramesBeforeScoringResumes() {
        val gate = IndicatorReacquisitionGate(requiredStableFrames = 2)
        assertFalse(gate.shouldSkipScoring(true, IndicatorPhase.GREEN, true))

        gate.shouldSkipScoring(true, IndicatorPhase.GREEN, false)
        assertTrue(gate.isPending)
        assertTrue(gate.shouldSkipScoring(true, IndicatorPhase.GREEN, true))
        assertTrue(gate.shouldSkipScoring(true, IndicatorPhase.GREEN, true))
        assertFalse(gate.isPending)
        assertFalse(gate.shouldSkipScoring(true, IndicatorPhase.GREEN, true))
    }

    @Test
    fun longerLossAlsoWaitsForTwoStableFramesAfterBlackToGreenResume() {
        val gate = IndicatorReacquisitionGate(requiredStableFrames = 2)
        gate.shouldSkipScoring(true, IndicatorPhase.GREEN, false)
        gate.shouldSkipScoring(true, IndicatorPhase.GREEN, false)
        gate.shouldSkipScoring(true, IndicatorPhase.BLACK, false)
        assertTrue(gate.shouldSkipScoring(true, IndicatorPhase.GREEN, true))
        assertTrue(gate.shouldSkipScoring(true, IndicatorPhase.GREEN, true))
        assertFalse(gate.shouldSkipScoring(true, IndicatorPhase.GREEN, true))
    }

    @Test
    fun aFreshRoundDoesNotInheritThePreviousRoundsReacquisitionHold() {
        val gate = IndicatorReacquisitionGate(requiredStableFrames = 2)
        gate.shouldSkipScoring(true, IndicatorPhase.GREEN, false)
        assertTrue(gate.shouldSkipScoring(true, IndicatorPhase.GREEN, true))
        assertFalse(gate.shouldSkipScoring(false, IndicatorPhase.BLACK, false))
        assertFalse(gate.shouldSkipScoring(true, IndicatorPhase.GREEN, true))
    }
    @Test
    fun firstFreshResultSampleCountsBeforeTheScreenIdentityLatchCompletes() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(planePresent = true, lastObservedTextAtMs = 10_000L)

        fun firstStageReadyEvidence(observedAt: Long) = AviatorTextEvidence(
            verified = false,
            multiplierPresent = true,
            // OCR can miss the AVIATOR label on an individual result frame.
            // In the already-confirmed session, BET/AUTO plus multiplier is
            // sufficient; the round-age and aircraft-absence gates remain.
            aviatorLabelPresent = false,
            gameControlsPresent = true,
            betButtonPresent = true,
            cashOutPresent = false,
            endConfirmed = false,
            observedAtMillis = observedAt
        )

        // The first OCR match is structurally complete but is still reported as
        // "confirming 1/2" by AviatorTextVerifier. It must count as sample one.
        detector.observeFrame(1_100L, 10_100L, false, firstStageReadyEvidence(10_100L))
        detector.observeFrame(1_400L, 10_400L, false, firstStageReadyEvidence(10_400L))

        val current = firstStageReadyEvidence(12_500L)
        detector.observeFrame(1_799L, 12_500L, false, current)
        assertFalse(detector.isConfirmed(1_799L, 12_500L, current))

        // Only the sustained absence gate releases the lock; the same valid
        // result layout confirms at the 700ms boundary.
        assertTrue(detector.isConfirmed(1_800L, 12_500L, current))
    }



    @Test
    fun resultToLiveBridgeConfirmsRestartWhenNewAircraftIsAlreadyBeyondOpeningRegion() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )

        // Establish meaningful travel in the previous round.
        detector.observeFrame(
            1_050L, 10_050L, true, liveEvidence(10_050L),
            planeX = 350f, planeY = 900f,
            frameWidth = 1_000, frameHeight = 2_000
        )

        // Two distinct, fresh result-layout samples arrive while the aircraft is absent.
        detector.observeFrame(1_200L, 10_200L, false, readyEvidence(10_200L, waitingForNextRoundPresent = true))
        detector.observeFrame(1_500L, 10_500L, false, readyEvidence(10_500L, waitingForNextRoundPresent = true))

        // The next round's first detected aircraft is already far from the old
        // opening point. The result-to-live OCR transition, not guessed geometry,
        // must release the previous round's one-warning lock.
        val firstLiveFrame = detector.observeFrame(
            1_700L, 10_700L, true, liveEvidence(10_700L),
            planeX = 700f, planeY = 350f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertFalse(firstLiveFrame)

        val secondLiveFrame = detector.observeFrame(
            1_800L, 10_800L, true, liveEvidence(10_800L),
            planeX = 750f, planeY = 300f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        assertTrue(secondLiveFrame)
    }

    @Test
    fun resultToLiveBridgeCannotReuseTheSameLiveOcrTimestamp() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )
        detector.observeFrame(
            1_050L, 10_050L, true, liveEvidence(10_050L),
            planeX = 350f, planeY = 900f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        detector.observeFrame(1_200L, 10_200L, false, readyEvidence(10_200L, waitingForNextRoundPresent = true))
        detector.observeFrame(1_500L, 10_500L, false, readyEvidence(10_500L, waitingForNextRoundPresent = true))

        assertFalse(
            detector.observeFrame(
                1_700L, 10_700L, true, liveEvidence(10_700L),
                planeX = 700f, planeY = 350f,
                frameWidth = 1_000, frameHeight = 2_000
            )
        )
        assertFalse(
            detector.observeFrame(
                1_770L, 10_770L, true, liveEvidence(10_700L),
                planeX = 720f, planeY = 330f,
                frameWidth = 1_000, frameHeight = 2_000
            )
        )
        assertTrue(
            detector.observeFrame(
                1_840L, 10_840L, true, liveEvidence(10_840L),
                planeX = 740f, planeY = 310f,
                frameWidth = 1_000, frameHeight = 2_000
            )
        )
    }

    @Test
    fun resultToLiveBridgeDoesNotConfirmWithoutMeasuredPriorFlightProgress() {
        val detector = IndicatorRoundEndDetector()
        detector.beginRound(
            planePresent = true,
            lastObservedTextAtMs = 10_000L,
            planeX = 100f,
            planeY = 1_500f,
            screenWidth = 1_000,
            screenHeight = 2_000
        )
        detector.observeFrame(
            1_050L, 10_050L, true, liveEvidence(10_050L),
            planeX = 120f, planeY = 1_480f,
            frameWidth = 1_000, frameHeight = 2_000
        )
        detector.observeFrame(1_200L, 10_200L, false, readyEvidence(10_200L, waitingForNextRoundPresent = true))
        detector.observeFrame(1_500L, 10_500L, false, readyEvidence(10_500L, waitingForNextRoundPresent = true))

        assertFalse(
            detector.observeFrame(
                1_700L, 10_700L, true, liveEvidence(10_700L),
                planeX = 700f, planeY = 350f,
                frameWidth = 1_000, frameHeight = 2_000
            )
        )
        assertFalse(
            detector.observeFrame(
                1_800L, 10_800L, true, liveEvidence(10_800L),
                planeX = 750f, planeY = 300f,
                frameWidth = 1_000, frameHeight = 2_000
            )
        )
    }

}