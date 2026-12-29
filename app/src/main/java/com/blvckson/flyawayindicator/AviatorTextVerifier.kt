package com.blvckson.flyawayindicator

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.max

/**
 * Independent OCR confirmation for the Aviator game screen.
 *
 * Only a white multiplier located in the active chart can verify a live round.
 * Header history chips and red end-of-round multipliers must never be accepted
 * as live multiplier evidence.
 */
class AviatorTextVerifier {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    @Volatile private var busy = false
    @Volatile private var verifiedUntil = 0L
    @Volatile private var consecutiveMatches = 0
    @Volatile private var lastWhiteMatchAt = 0L
    @Volatile private var lastResultAt = 0L
    @Volatile private var lastResult = "Waiting for live chart multiplier"
    @Volatile private var endedUntil = 0L
    @Volatile private var inspectionGeneration = 0L

    private val multiplierPattern = Pattern.compile(
        "\\b\\d{1,5}(?:\\.\\d{1,3})?\\s*x\\b",
        Pattern.CASE_INSENSITIVE
    )

    fun inspect(frame: Bitmap, now: Long = System.currentTimeMillis()) {
        if (busy || now - lastResultAt < 280L) return
        busy = true
        lastResultAt = now
        val generationAtStart = inspectionGeneration
        val inspectionStartedAt = SystemClock.elapsedRealtime()

        val frameWidth = frame.width
        val frameHeight = frame.height
        val landscape = frameWidth > frameHeight
        // The portrait multiplier sits around the upper-middle chart (about 0.30–0.40
        // of screen height). Use a focused crop instead of spending OCR time on the
        // header, betting controls and the app's own overlay.
        val cropPolicy = AviatorOcrCropPolicy.forFrame(frameWidth, frameHeight)
        val left = (frameWidth * cropPolicy.left).toInt().coerceIn(0, frameWidth - 1)
        val top = (frameHeight * cropPolicy.top).toInt().coerceIn(0, frameHeight - 1)
        val right = (frameWidth * cropPolicy.right).toInt().coerceIn(left + 1, frameWidth)
        val bottom = (frameHeight * cropPolicy.bottom).toInt().coerceIn(top + 1, frameHeight)
        var crop: Bitmap? = null
        var enlarged: Bitmap? = null
        try {
            crop = Bitmap.createBitmap(frame, left, top, right - left, bottom - top)
            // Android 8.1 replays at 320px still took about 3.0 s and lost multiplier characters.
            // Retain 384px for reliable multiplier recognition while the focused crop limits work;
            // keep the established 640px landscape input and the same recognition gates.
            val maxOcrDimension = AviatorOcrCropPolicy.maxOcrDimension(frameWidth, frameHeight)
            val scale = minOf(2.0, maxOcrDimension / max(crop.width, crop.height).toDouble())
            enlarged = Bitmap.createScaledBitmap(
                crop,
                (crop.width * scale).toInt().coerceAtLeast(2),
                (crop.height * scale).toInt().coerceAtLeast(2),
                true
            )
            recognizer.process(InputImage.fromBitmap(enlarged, 0))
                .addOnSuccessListener { result ->
                    if (generationAtStart != inspectionGeneration) return@addOnSuccessListener
                    val normalizedText = result.text.lowercase(Locale.US)
                        .replace(',', '.')
                        .replace('×', 'x')
                        .replace(Regex("[^a-z0-9.]+"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()

                    val flewAwayText = normalizedText.contains("flew away") ||
                        normalizedText.contains("flewaway")
                    val waitingForNextRound = normalizedText.contains("waiting for next round") ||
                        (normalizedText.contains("waiting") && normalizedText.contains("next round"))

                    val bitmap = enlarged
                    // Keep a short line/box trace so the next emulator run tells us
                    // whether ML Kit sees the multiplier but rejects its location/ink.
                    val lineDiagnostics = result.textBlocks.asSequence()
                        .flatMap { it.lines.asSequence() }
                        .take(8)
                        .joinToString("|") { line ->
                            val box = line.boundingBox
                            "${line.text.replace(Regex("\\s+"), " ").take(28)}@" +
                                "${box?.left},${box?.top},${box?.right},${box?.bottom}"
                        }
                    var whiteChartMultiplier = false
                    var redChartMultiplier = false
                    var multiplierLines = 0
                    var chartMultiplierLines = 0
                    if (bitmap != null) {
                        for (block in result.textBlocks) {
                            for (line in block.lines) {
                                val lineText = line.text.lowercase(Locale.US)
                                    .replace(',', '.')
                                    .replace('×', 'x')
                                if (!multiplierPattern.matcher(lineText).find()) continue
                                multiplierLines++
                                val box = line.boundingBox ?: continue

                                // Convert OCR coordinates back into the source-screen
                                // coordinate system and ignore top-row history chips.
                                val centerX = left + box.exactCenterX() / scale
                                val centerY = top + box.exactCenterY() / scale
                                val nx = centerX / frame.width.toFloat()
                                val ny = centerY / frame.height.toFloat()
                                val inChart = nx in 0.20f..0.80f &&
                                    if (landscape) ny in 0.22f..0.78f else ny in 0.15f..0.52f
                                if (!inChart) continue
                                chartMultiplierLines++

                                when (classifyMultiplierInk(bitmap, box)) {
                                    1 -> whiteChartMultiplier = true
                                    -1 -> redChartMultiplier = true
                                }
                            }
                        }
                    }

                    // FLEW AWAY, the waiting interstitial, or a red chart multiplier
                    // is a round-end/reset cue. A previous result multiplier must not
                    // keep the live detector armed if OCR misses the words.
                    val resultAt = System.currentTimeMillis()
                    if (flewAwayText || waitingForNextRound || redChartMultiplier) {
                        endedUntil = resultAt + 1800L
                        consecutiveMatches = 0
                        lastWhiteMatchAt = 0L
                        verifiedUntil = 0L
                        lastResult = when {
                            flewAwayText -> "Aviator round end confirmed: FLEW AWAY"
                            waitingForNextRound -> "Waiting screen confirmed; round state reset"
                            else -> "Red chart multiplier confirmed; round end/reset"
                        }
                    } else if (whiteChartMultiplier) {
                        // OCR is asynchronous and can miss adjacent frames. Count
                        // confirmations across a 1.1 s window instead of requiring
                        // uninterrupted frame-by-frame recognition.
                        consecutiveMatches = if (
                            lastWhiteMatchAt > 0L && resultAt - lastWhiteMatchAt <= 1100L
                        ) {
                            (consecutiveMatches + 1).coerceAtMost(4)
                        } else {
                            1
                        }
                        lastWhiteMatchAt = resultAt
                        endedUntil = 0L
                        // One geometrically valid white chart multiplier gives a
                        // short start lease; a second hit extends it. The round
                        // state machine then latches the round until explicit end.
                        verifiedUntil = resultAt + if (consecutiveMatches >= 2) 1800L else 900L
                        lastResult = if (consecutiveMatches >= 2) {
                            "Live chart multiplier confirmed"
                        } else {
                            "Live chart multiplier sighted; awaiting repeat confirmation"
                        }
                    } else {
                        // Keep a recent positive OCR result alive through transient
                        // recognition gaps. Expire only after its time lease ends.
                        if (resultAt > verifiedUntil) {
                            consecutiveMatches = 0
                            lastWhiteMatchAt = 0L
                            verifiedUntil = 0L
                        }
                        if (resultAt > endedUntil && resultAt > verifiedUntil) {
                            lastResult = "Waiting for live chart multiplier"
                        }
                    }
                    if (android.util.Log.isLoggable("AviatorTextVerifier", android.util.Log.DEBUG)) {
                        val ocrMs = SystemClock.elapsedRealtime() - inspectionStartedAt
                        val safeText = normalizedText.take(140)
                        android.util.Log.d(
                            "AviatorTextVerifier",
                            "ocrMs=$ocrMs source=${frameWidth}x${frameHeight} " +
                                "cropPx=$left,$top,$right,$bottom input=${enlarged?.width}x${enlarged?.height} " +
                                "scale=${String.format(Locale.US, "%.3f", scale)} " +
                                "multiplierLines=$multiplierLines chartLines=$chartMultiplierLines " +
                                "white=$whiteChartMultiplier red=$redChartMultiplier " +
                                "verifiedForMs=${(verifiedUntil - System.currentTimeMillis()).coerceAtLeast(0L)} " +
                                "endForMs=${(endedUntil - System.currentTimeMillis()).coerceAtLeast(0L)} " +
                                "lines=\"${lineDiagnostics.take(240)}\" text=\"$safeText\" status=$lastResult"
                        )
                    }
                }
                .addOnFailureListener { failure ->
                    if (generationAtStart != inspectionGeneration) return@addOnFailureListener
                    // A transient ML Kit failure must not cancel a recently
                    // confirmed round. The verification lease expires naturally.
                    if (System.currentTimeMillis() > verifiedUntil) {
                        consecutiveMatches = 0
                        lastWhiteMatchAt = 0L
                        verifiedUntil = 0L
                    }
                    lastResult = "Chart multiplier OCR unavailable; retaining recent confirmation briefly"
                    if (android.util.Log.isLoggable("AviatorTextVerifier", android.util.Log.DEBUG)) {
                        android.util.Log.w(
                            "AviatorTextVerifier",
                            "OCR failed after " +
                                (SystemClock.elapsedRealtime() - inspectionStartedAt) + "ms: " +
                                (failure.message ?: failure.javaClass.simpleName)
                        )
                    }
                }
                .addOnCompleteListener {
                    try { enlarged?.recycle() } catch (_: Throwable) {}
                    try { crop?.recycle() } catch (_: Throwable) {}
                    busy = false
                }
        } catch (_: Throwable) {
            try { enlarged?.recycle() } catch (_: Throwable) {}
            try { crop?.recycle() } catch (_: Throwable) {}
            busy = false
            if (System.currentTimeMillis() > verifiedUntil) {
                consecutiveMatches = 0
                lastWhiteMatchAt = 0L
                verifiedUntil = 0L
            }
            lastResult = "Chart multiplier OCR unavailable; retaining recent confirmation briefly"
        }
    }

    /**
     * Returns 1 for a predominantly white live multiplier, -1 for a red result
     * multiplier, and 0 when the line cannot be classified confidently.
     */
    private fun classifyMultiplierInk(bitmap: Bitmap, bounds: Rect): Int {
        val left = bounds.left.coerceIn(0, bitmap.width - 1)
        val top = bounds.top.coerceIn(0, bitmap.height - 1)
        val right = bounds.right.coerceIn(left + 1, bitmap.width)
        val bottom = bounds.bottom.coerceIn(top + 1, bitmap.height)
        val step = max(1, max(right - left, bottom - top) / 100)
        var white = 0
        var red = 0
        for (y in top until bottom step step) {
            for (x in left until right step step) {
                val color = bitmap.getPixel(x, y)
                val r = (color shr 16) and 255
                val g = (color shr 8) and 255
                val b = color and 255
                val high = max(r, max(g, b))
                val low = minOf(r, minOf(g, b))
                if (low > 165 && high - low < 85) white++
                if (r > 155 && r > g * 1.28 && r > b * 1.25 && r - g > 45) red++
            }
        }
        return when {
            white >= 8 && white > red * 1.35 -> 1
            red >= 8 && red > white * 1.35 -> -1
            else -> 0
        }
    }

    fun isVerified(now: Long = System.currentTimeMillis()): Boolean =
        consecutiveMatches >= 1 && now <= verifiedUntil

    fun isEndConfirmed(now: Long = System.currentTimeMillis()): Boolean = now <= endedUntil

    fun status(): String = lastResult

    /**
     * Clear a previous replay/round epoch. Any OCR task already in flight may
     * finish, but its captured generation will no longer be allowed to publish
     * stale multiplier or FLEW AWAY evidence into the new epoch.
     */
    fun reset() {
        inspectionGeneration++
        verifiedUntil = 0L
        consecutiveMatches = 0
        lastWhiteMatchAt = 0L
        lastResultAt = 0L
        lastResult = "Waiting for live chart multiplier"
        endedUntil = 0L
    }

    fun close() {
        try { recognizer.close() } catch (_: Throwable) {}
    }
}