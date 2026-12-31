package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Test

class IndicatorBaselinePolicyTest {
    @Test
    fun oneExtremeCaptureSampleCannotInflateThreeSampleBaseline() {
        val baseline = IndicatorBaselinePolicy.median(
            listOf(0.205, 0.209, 0.7915)
        )
        assertEquals(0.209, baseline, 0.000001)
    }

    @Test
    fun regularThreeSampleBaselineUsesMiddleValue() {
        val baseline = IndicatorBaselinePolicy.median(
            listOf(0.186, 0.151, 0.143)
        )
        assertEquals(0.151, baseline, 0.000001)
    }

    @Test
    fun evenSampleCountUsesMeanOfTwoMiddleValues() {
        val baseline = IndicatorBaselinePolicy.median(
            listOf(0.10, 0.20, 0.80, 0.90)
        )
        assertEquals(0.50, baseline, 0.000001)
    }

    @Test
    fun ignoresNonFiniteSamplesAndReturnsZeroWhenEmpty() {
        assertEquals(0.20, IndicatorBaselinePolicy.median(listOf(0.20, Double.NaN, Double.POSITIVE_INFINITY)), 0.000001)
        assertEquals(0.0, IndicatorBaselinePolicy.median(emptyList()), 0.000001)
    }
}
