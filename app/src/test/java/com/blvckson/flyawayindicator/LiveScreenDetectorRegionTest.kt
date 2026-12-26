package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveScreenDetectorRegionTest {
    @Test
    fun landscapeScanIncludesAircraftObservedLowInTheFlightChart() {
        val bottom = flightScanBottomFraction(isLandscape = true)

        assertEquals(0.86f, bottom, 0.0001f)
        assertTrue("Observed aircraft at y=0.77 must remain inside the scan.", 0.77f < bottom)
        assertTrue("Lower betting controls at y=0.89 must remain outside the scan.", 0.89f > bottom)
    }

    @Test
    fun portraitScanKeepsItsExistingChartBoundary() {
        assertEquals(0.52f, flightScanBottomFraction(isLandscape = false), 0.0001f)
    }
}
