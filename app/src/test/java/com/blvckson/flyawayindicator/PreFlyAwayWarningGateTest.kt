package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Test

class PreFlyAwayWarningGateTest {
    @Test
    fun everyCombinationWithFiveOrSixSignalsTriggers() {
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
            val expected = Integer.bitCount(mask) >= 5
            assertEquals("Unexpected result for six-signal mask $mask", expected, actual)
        }
    }
}
