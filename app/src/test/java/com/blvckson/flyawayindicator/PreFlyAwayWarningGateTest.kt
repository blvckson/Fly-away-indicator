package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreFlyAwayWarningGateTest {
    @Test
    fun fiveOfSixCombinationsTriggerOnlyWhenCorroborationIsPresent() {
        for (mask in 0 until 64) {
            val checks = BooleanArray(6) { bit -> (mask and (1 shl bit)) != 0 }
            val actual = PreFlyAwayWarningGate.isTriggered(
                visualTrend = checks[0],
                baselineRise = checks[1],
                candidateScore = checks[2],
                smoothedPreWarningScore = checks[3],
                corroboratingEvidence = checks[4],
                sustainedEvidence = checks[5]
            )
            assertEquals(
                "Unexpected result for six-signal combination $mask",
                checks[4] && Integer.bitCount(mask) >= 5,
                actual
            )
        }
    }

    @Test
    fun sustainedHoldOnlyAccumulatesFromCorroboratedEvidence() {
        assertFalse(
            PreFlyAwayWarningGate.isEvidenceBuilding(
                visualTrend = true,
                baselineRise = true,
                candidateScore = true,
                smoothedPreWarningScore = true,
                corroboratingEvidence = false
            )
        )
        assertFalse(
            PreFlyAwayWarningGate.isEvidenceBuilding(
                visualTrend = true,
                baselineRise = true,
                candidateScore = false,
                smoothedPreWarningScore = false,
                corroboratingEvidence = true
            )
        )
        assertTrue(
            PreFlyAwayWarningGate.isEvidenceBuilding(
                visualTrend = true,
                baselineRise = true,
                candidateScore = true,
                smoothedPreWarningScore = false,
                corroboratingEvidence = true
            )
        )
    }

    @Test
    fun sustainedEvidenceCannotReplaceIndependentCorroboration() {
        assertEquals(
            false,
            PreFlyAwayWarningGate.isTriggered(
                visualTrend = true,
                baselineRise = true,
                candidateScore = true,
                smoothedPreWarningScore = true,
                corroboratingEvidence = false,
                sustainedEvidence = true
            )
        )
        assertEquals(
            true,
            PreFlyAwayWarningGate.isTriggered(
                visualTrend = true,
                baselineRise = true,
                candidateScore = true,
                smoothedPreWarningScore = true,
                corroboratingEvidence = true,
                sustainedEvidence = false
            )
        )
        assertEquals(
            true,
            PreFlyAwayWarningGate.isTriggered(
                visualTrend = true,
                baselineRise = true,
                candidateScore = true,
                smoothedPreWarningScore = false,
                corroboratingEvidence = true,
                sustainedEvidence = true
            )
        )
    }

    @Test
    fun fiveLiveSignalsDoNotWaitForTheHold() {
        assertEquals(
            true,
            PreFlyAwayWarningGate.isTriggered(
                visualTrend = true,
                baselineRise = true,
                candidateScore = true,
                smoothedPreWarningScore = true,
                corroboratingEvidence = true,
                sustainedEvidence = false
            )
        )
    }
}
