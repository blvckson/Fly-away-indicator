package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveScreenDetectorLifecycleTest {
    @Test
    fun detectorActivatesOnceAndStaysActiveAcrossRoundNotifications() {
        val detector = LiveScreenDetector()

        assertFalse(detector.isMonitoringActive)
        assertTrue(detector.notifyRoundStarted())
        assertTrue(detector.isMonitoringActive)
        assertEquals(1, detector.activationCountForTest)

        detector.notifyRoundEnded()
        assertTrue("Round end must not deactivate the monitor.", detector.isMonitoringActive)

        assertFalse("A later round must not reactivate the session.", detector.notifyRoundStarted())
        assertTrue(detector.isMonitoringActive)
        detector.notifyRoundEnded()

        assertTrue(detector.isMonitoringActive)
        assertEquals(1, detector.activationCountForTest)
        assertEquals(2, detector.roundStartCountForTest)
        assertEquals(2, detector.roundEndCountForTest)
    }

    @Test
    fun fixtureOrRoundResetDoesNotClearSessionActivation() {
        val detector = LiveScreenDetector()
        detector.notifyRoundStarted()
        detector.notifyRoundEnded()
        detector.reset()

        assertTrue(detector.isMonitoringActive)
        assertEquals(1, detector.activationCountForTest)
    }

    @Test
    fun explicitSessionStopIsTheOnlyOperationThatDeactivatesMonitoring() {
        val detector = LiveScreenDetector()
        detector.notifyRoundStarted()
        detector.stopMonitoring()

        assertFalse(detector.isMonitoringActive)
        assertTrue(detector.notifyRoundStarted())
        assertEquals(2, detector.activationCountForTest)
    }
}
