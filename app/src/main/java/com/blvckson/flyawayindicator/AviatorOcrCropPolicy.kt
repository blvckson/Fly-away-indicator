package com.blvckson.flyawayindicator

/**
 * Normalized OCR bounds for the live multiplier region.
 *
 * Portrait OCR is restricted to the upper-middle multiplier band. The crop
 * excludes the app header and betting controls so ML Kit spends less time on
 * irrelevant pixels while retaining the live multiplier and its margins.
 */
internal data class NormalizedOcrCrop(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    init {
        require(left >= 0f && top >= 0f)
        require(right <= 1f && bottom <= 1f)
        require(left < right && top < bottom)
    }

    fun contains(x: Float, y: Float): Boolean =
        x in left..right && y in top..bottom
}

internal object AviatorOcrCropPolicy {
    /**
     * The Android 8.1 portrait replay still took 2.7–3.6s at 384px.
     * A tighter crop with 320px input preserves approximate multiplier glyph
     * height while reducing OCR work; the established landscape size is retained.
     */
    fun maxOcrDimension(width: Int, height: Int): Double {
        require(width > 0 && height > 0)
        return if (width > height) 640.0 else 384.0
    }

    fun forFrame(width: Int, height: Int): NormalizedOcrCrop {
        require(width > 0 && height > 0)
        return if (width > height) {
            // Preserve the established landscape chart coverage.
            NormalizedOcrCrop(
                left = 0.18f,
                top = 0.14f,
                right = 0.90f,
                bottom = 0.72f
            )
        } else {
            // Real-video emulator screenshots place the multiplier near y=0.30–0.40.
            // Keep a margin around the full multiplier without scanning lower controls.
            NormalizedOcrCrop(
                left = 0.12f,
                top = 0.20f,
                right = 0.88f,
                bottom = 0.48f
            )
        }
    }
}
