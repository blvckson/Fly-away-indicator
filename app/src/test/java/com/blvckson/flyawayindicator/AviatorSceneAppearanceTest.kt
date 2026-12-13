package com.blvckson.flyawayindicator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AviatorSceneAppearanceTest {
    @Test
    fun diagnosticReportsGraphFillGlowBrightnessTextureAndTheirChanges() {
        val report = AviatorSceneAppearance(
            graphRedCoverage = 0.24,
            graphRedRightExtent = 0.81,
            graphRedVerticalCenter = 0.56,
            blueGlowCoverage = 0.12,
            purpleGlowCoverage = 0.21,
            brightCoverage = 0.38,
            meanLuminance = 0.19,
            luminanceSpread = 0.27,
            edgeActivity = 0.31,
            redCoverageDelta = 0.04,
            redExtentDelta = 0.08,
            glowCoverageDelta = -0.03,
            luminanceDelta = 0.02,
            edgeActivityDelta = 0.01
        ).diagnosticLine()

        assertTrue(report.contains("graph red=24%"))
        assertTrue(report.contains("extent=81%"))
        assertTrue(report.contains("center=56%"))
        assertTrue(report.contains("glow blue/purple=12/21%"))
        assertTrue(report.contains("bright=38%"))
        assertTrue(report.contains("luma=19±27%"))
        assertTrue(report.contains("edges=31%"))
        assertTrue(report.contains("redΔ=+4%"))
        assertTrue(report.contains("Δ-3%"))
    }

    @Test
    fun uiSummaryShowsAllRoundRelatedOcrLabelsWithoutMultiplierDigits() {
        val evidence = AviatorTextEvidence(
            multiplierPresent = true,
            betButtonPresent = true,
            cashOutPresent = true,
            endConfirmed = true,
            waitingForNextRoundPresent = true,
            cancelPresent = true,
            autoControlPresent = true,
            winBannerPresent = true,
            historyPanelPresent = true,
            brandMarkPresent = true
        )
        val line = evidence.visualUiLine()

        assertTrue(line.contains("UI=RESULT"))
        assertTrue(line.contains("BET"))
        assertTrue(line.contains("CASH-OUT"))
        assertTrue(line.contains("CANCEL"))
        assertTrue(line.contains("AUTO"))
        assertTrue(line.contains("WAITING"))
        assertTrue(line.contains("WIN-TOAST"))
        assertTrue(line.contains("HISTORY/PANEL"))
        assertTrue(line.contains("BRAND"))
        assertTrue(line.contains("FLEW-AWAY"))
        assertFalse(line.contains("1.00"))
    }

    @Test
    fun ordinaryLiveAndWaitingScreensAreClassifiedSeparately() {
        assertTrue(AviatorTextEvidence(
            multiplierPresent = true,
            cashOutPresent = true
        ).visualUiLine().contains("UI=FLIGHT/CASH-OUT"))

        assertTrue(AviatorTextEvidence(
            waitingForNextRoundPresent = true,
            betButtonPresent = true
        ).visualUiLine().contains("UI=WAITING"))

        assertFalse(AviatorTextEvidence().visualUiLine().contains("UI=RESULT"))
    }
}
