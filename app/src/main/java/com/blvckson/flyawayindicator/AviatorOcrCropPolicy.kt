package com.blvckson.flyawayindicator

/**
 * Normalized OCR bounds for the live multiplier region.
 *
 * The portrait gameplay multiplier is centered in the upper-middle chart area.
 * Keeping this crop tight avoids spending ML Kit time on betting controls,
 * page chrome, and overlay text while preserving margins for layout variation.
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
    /** Smaller portrait input is an empirical speed experiment; preserve landscape OCR size. */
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
            // The live portrait multiplier is around the chart's vertical
            // centre (roughly 0.30–0.40 of the screen), not in the header.
            NormalizedOcrCrop(
                left = 0.08f,
                top = 0.16f,
                right = 0.92f,
                bottom = 0.50f
            )
        }
    }
}
