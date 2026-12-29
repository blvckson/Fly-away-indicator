package com.blvckson.flyawayindicator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AviatorOcrCropPolicyTest {
    @Test
    fun portraitCropIncludesTheVisibleMultiplierBand() {
        val crop = AviatorOcrCropPolicy.forFrame(width = 1_440, height = 2_560)

        // The bundled Android 8.1 short-round screenshot places 1.13x near x=0.5, y=0.33.
        assertTrue(crop.contains(x = 0.50f, y = 0.33f))
        assertTrue(crop.contains(x = 0.38f, y = 0.30f))
        assertTrue(crop.contains(x = 0.62f, y = 0.40f))
    }

    @Test
    fun portraitCropExcludesTheHeaderAndLowerBettingControls() {
        val crop = AviatorOcrCropPolicy.forFrame(width = 1_440, height = 2_560)

        assertFalse(crop.contains(x = 0.50f, y = 0.08f))
        assertFalse(crop.contains(x = 0.50f, y = 0.75f))
    }

    @Test
    fun portraitCropRetainsHorizontalAndVerticalMarginsAroundMultiplier() {
        val crop = AviatorOcrCropPolicy.forFrame(width = 1_440, height = 2_560)

        assertTrue(crop.contains(x = 0.20f, y = 0.24f))
        assertTrue(crop.contains(x = 0.80f, y = 0.44f))
        assertFalse(crop.contains(x = 0.50f, y = 0.52f))
    }

    @Test
    fun landscapeCropPreservesTheEstablishedChartRegion() {
        val crop = AviatorOcrCropPolicy.forFrame(width = 2_560, height = 1_440)

        assertTrue(crop.contains(x = 0.50f, y = 0.50f))
        assertFalse(crop.contains(x = 0.50f, y = 0.90f))
    }

    @Test
    fun portraitOcrUsesSmallerFocusedInputWhileLandscapeKeepsItsEstablishedSize() {
        assertEquals(320.0, AviatorOcrCropPolicy.maxOcrDimension(1_440, 2_560), 0.0)
        assertEquals(640.0, AviatorOcrCropPolicy.maxOcrDimension(2_560, 1_440), 0.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidFrameDimensionsAreRejected() {
        AviatorOcrCropPolicy.forFrame(width = 0, height = 2_560)
    }
}
