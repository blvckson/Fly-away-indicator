package com.blvckson.flyawayindicator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AviatorRoundLayoutPolicyTest {
    private fun evidence(
        observedAt: Long = 10_000L,
        bet: Boolean = true,
        cashOut: Boolean = false,
        waiting: Boolean = false,
        end: Boolean = false
    ) = AviatorTextEvidence(
        multiplierPresent = true,
        gameControlsPresent = true,
        betButtonPresent = bet,
        cashOutPresent = cashOut,
        waitingForNextRoundPresent = waiting,
        endConfirmed = end,
        observedAtMillis = observedAt
    )

    @Test
    fun freshWaitingBetReadyLayoutWithoutCashOutIsAResultLayout() {
        assertTrue(
            AviatorRoundLayoutPolicy.isResultLayout(
                evidence(waiting = true), 10_500L
            )
        )
    }

    @Test
    fun betAndAutoControlsWithoutWaitingMarkerDoNotSuppressLiveScoring() {
        assertFalse(
            AviatorRoundLayoutPolicy.isResultLayout(
                evidence(waiting = false, cashOut = false), 10_500L
            )
        )
    }

    @Test
    fun liveCashOutControlPreventsResultClassification() {
        assertFalse(
            AviatorRoundLayoutPolicy.isResultLayout(
                evidence(waiting = true, cashOut = true), 10_500L
            )
        )
    }

    @Test
    fun incompleteOrStaleOcrDoesNotLookLikeAResult() {
        assertFalse(
            AviatorRoundLayoutPolicy.isResultLayout(
                evidence(bet = false, waiting = true), 10_500L
            )
        )
        assertFalse(
            AviatorRoundLayoutPolicy.isResultLayout(
                evidence(observedAt = 8_799L, waiting = true), 10_000L
            )
        )
        assertFalse(
            AviatorRoundLayoutPolicy.isResultLayout(
                evidence(observedAt = 10_100L, waiting = true), 10_000L
            )
        )
    }

    @Test
    fun explicitFlewAwayMarkerIsTerminalEvenBeforeTheTextAgeWindowExpires() {
        assertTrue(
            AviatorRoundLayoutPolicy.isResultLayout(
                evidence(observedAt = 9_000L, bet = false, cashOut = true, end = true),
                10_500L
            )
        )
    }
}
