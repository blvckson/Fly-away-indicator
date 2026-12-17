package com.blvckson.flyawayindicator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CashOutTargetMatcherTest {
    @Test fun acceptsCashOutButtonLabels() {
        assertTrue(CashOutTargetMatcher.matches("CASH OUT"))
        assertTrue(CashOutTargetMatcher.matches("Cash out 1.25x"))
        assertTrue(CashOutTargetMatcher.matches("cash-out 2.00"))
        assertTrue(CashOutTargetMatcher.matches("CASH OUT 35.70 INR"))
        assertTrue(CashOutTargetMatcher.matches("Cash Out\\n35.70 INR"))
        assertTrue(CashOutTargetMatcher.matches("CASH OUT ₹35.70"))
        assertTrue(CashOutTargetMatcher.matches("Cashout"))
    }

    @Test fun rejectsAmbiguousOrUnrelatedLabels() {
        assertFalse(CashOutTargetMatcher.matches("Cash Out Your Winnings"))
        assertFalse(CashOutTargetMatcher.matches("Cash"))
        assertFalse(CashOutTargetMatcher.matches("Collect"))
        assertFalse(CashOutTargetMatcher.matches("Bet"))
        assertFalse(CashOutTargetMatcher.matches(null))
    }
}
