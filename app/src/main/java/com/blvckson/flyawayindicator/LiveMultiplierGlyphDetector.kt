package com.blvckson.flyawayindicator

import android.graphics.Bitmap
import kotlin.math.max

/**
 * Fast chart-multiplier recognizer for Android 8.1 devices where ML Kit OCR can
 * take several seconds to return. It looks for a large white multiplier glyph
 * row in the active flight chart, not small history chips or betting labels.
 *
 * A tracked aircraft must also be present, and two independent frame samples
 * must agree before this can arm a round. This is an identification fallback,
 * not a pre-fly-away warning signal.
 */
internal class LiveMultiplierGlyphDetector(
    private val confirmation: LiveMultiplierGlyphTracker = LiveMultiplierGlyphTracker(),
    private val minimumScanIntervalMs: Long = 120L
) {
    private var lastScanAtMs = Long.MIN_VALUE
    var lastRawCandidate: Boolean = false
        private set

    fun inspect(frame: Bitmap, planePresent: Boolean, nowMs: Long): Boolean {
        if (lastScanAtMs == Long.MIN_VALUE ||
            nowMs < lastScanAtMs ||
            nowMs - lastScanAtMs >= minimumScanIntervalMs
        ) {
            lastScanAtMs = nowMs
            lastRawCandidate = planePresent && containsLargeWhiteMultiplier(frame)
            confirmation.observe(lastRawCandidate, planePresent, nowMs)
        }
        return confirmation.isVerified(nowMs)
    }

    fun isVerified(nowMs: Long): Boolean = confirmation.isVerified(nowMs)

    fun reset() {
        lastScanAtMs = Long.MIN_VALUE
        lastRawCandidate = false
        confirmation.reset()
    }

    private fun containsLargeWhiteMultiplier(frame: Bitmap): Boolean {
        val width = frame.width
        val height = frame.height
        if (width < 80 || height < 120) return false

        // The replay screen and the live portrait game place the large multiplier
        // in the central flight area. A broad vertical band handles both display
        // scaling modes while excluding the small multiplier-history row.
        val left = (width * 0.18f).toInt().coerceIn(0, width - 1)
        val right = (width * 0.82f).toInt().coerceIn(left + 1, width)
        val top = (height * 0.12f).toInt().coerceIn(0, height - 1)
        val bottom = (height * 0.80f).toInt().coerceIn(top + 1, height)
        val step = max(2, minOf(width, height) / 360)
        val cols = max(1, (right - left + step - 1) / step)
        val rows = max(1, (bottom - top + step - 1) / step)
        val mask = BooleanArray(cols * rows)

        for (gy in 0 until rows) {
            val y = (top + gy * step).coerceAtMost(height - 1)
            for (gx in 0 until cols) {
                val x = (left + gx * step).coerceAtMost(width - 1)
                val color = frame.getPixel(x, y)
                val r = (color shr 16) and 255
                val g = (color shr 8) and 255
                val b = color and 255
                val high = max(r, max(g, b))
                val low = minOf(r, minOf(g, b))
                // Bright, low-saturation pixels retain the solid white multiplier
                // strokes while rejecting the blue/purple history-chip lettering.
                mask[gy * cols + gx] = low >= 180 && high - low <= 70
            }
        }

        val minimumGlyphHeight = max(4, (height * 0.030f / step).toInt())
        val minimumGlyphWidth = max(2, (width * 0.0035f / step).toInt())
        val maximumGlyphWidth = max(minimumGlyphWidth + 1, (width * 0.10f / step).toInt())
        val minimumGlyphPixels = max(8, minimumGlyphHeight * minimumGlyphWidth / 2)
        val seen = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        val centersY = ArrayList<Double>(8)
        val centersX = ArrayList<Double>(8)

        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var count = 0
            var minX = cols
            var maxX = 0
            var minY = rows
            var maxY = 0
            var sumX = 0.0
            var sumY = 0.0

            while (head < tail) {
                val index = queue[head++]
                val x = index % cols
                val y = index / cols
                count++
                minX = minOf(minX, x)
                maxX = maxOf(maxX, x)
                minY = minOf(minY, y)
                maxY = maxOf(maxY, y)
                sumX += x
                sumY += y

                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    val ny = y + dy
                    if (nx !in 0 until cols || ny !in 0 until rows) continue
                    val next = ny * cols + nx
                    if (mask[next] && !seen[next]) {
                        seen[next] = true
                        queue[tail++] = next
                    }
                }
            }

            val glyphWidth = maxX - minX + 1
            val glyphHeight = maxY - minY + 1
            val aspect = glyphWidth.toDouble() / max(1, glyphHeight)
            if (count >= minimumGlyphPixels &&
                glyphHeight >= minimumGlyphHeight &&
                glyphWidth >= minimumGlyphWidth &&
                glyphWidth <= maximumGlyphWidth &&
                aspect in 0.12..1.8
            ) {
                centersX.add(left + sumX / count * step)
                centersY.add(top + sumY / count * step)
            }
        }

        if (centersX.size < 2) return false

        // At least two tall components must form one horizontal text row. This
        // rejects isolated white UI icons and tall vertical separators.
        val rowSpread = (centersY.maxOrNull() ?: 0.0) - (centersY.minOrNull() ?: 0.0)
        val horizontalSpan = (centersX.maxOrNull() ?: 0.0) - (centersX.minOrNull() ?: 0.0)
        return rowSpread <= height * 0.035 && horizontalSpan >= width * 0.025
    }
}

/**
 * Time-based confirmation for the glyph recognizer. Missed capture frames are
 * tolerated, but a single bright frame cannot identify a live round.
 */
internal class LiveMultiplierGlyphTracker(
    private val minimumSamples: Int = 2,
    private val minimumSpanMs: Long = 100L,
    private val maximumGapMs: Long = 650L,
    private val verificationLeaseMs: Long = 650L
) {
    private var firstCandidateAtMs = Long.MIN_VALUE
    private var lastCandidateAtMs = Long.MIN_VALUE
    private var candidateSamples = 0
    private var verifiedUntilMs = 0L
    private var lastObservedAtMs = Long.MIN_VALUE

    init {
        require(minimumSamples >= 2)
        require(minimumSpanMs > 0L)
        require(maximumGapMs >= minimumSpanMs)
        require(verificationLeaseMs > 0L)
    }

    fun observe(candidate: Boolean, planePresent: Boolean, nowMs: Long): Boolean {
        if (nowMs < 0L) return false
        if (lastObservedAtMs != Long.MIN_VALUE && nowMs < lastObservedAtMs) reset()
        lastObservedAtMs = nowMs

        if (!candidate || !planePresent) {
            if (lastCandidateAtMs != Long.MIN_VALUE && nowMs - lastCandidateAtMs > maximumGapMs) {
                clearCandidateSequence()
            }
            if (nowMs > verifiedUntilMs) {
                verifiedUntilMs = 0L
                clearCandidateSequence()
            }
            return nowMs <= verifiedUntilMs
        }

        if (lastCandidateAtMs == Long.MIN_VALUE || nowMs - lastCandidateAtMs > maximumGapMs) {
            firstCandidateAtMs = nowMs
            candidateSamples = 1
        } else if (nowMs > lastCandidateAtMs) {
            candidateSamples++
        }
        lastCandidateAtMs = nowMs

        if (candidateSamples >= minimumSamples &&
            nowMs - firstCandidateAtMs >= minimumSpanMs
        ) {
            verifiedUntilMs = nowMs + verificationLeaseMs
        }
        return nowMs <= verifiedUntilMs
    }

    fun isVerified(nowMs: Long): Boolean = verifiedUntilMs > 0L && nowMs >= 0L && nowMs <= verifiedUntilMs

    fun reset() {
        clearCandidateSequence()
        verifiedUntilMs = 0L
        lastObservedAtMs = Long.MIN_VALUE
    }

    private fun clearCandidateSequence() {
        firstCandidateAtMs = Long.MIN_VALUE
        lastCandidateAtMs = Long.MIN_VALUE
        candidateSamples = 0
    }
}
