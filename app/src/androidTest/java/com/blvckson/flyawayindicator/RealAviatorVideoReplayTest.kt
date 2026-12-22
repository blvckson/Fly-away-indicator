package com.blvckson.flyawayindicator

import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.os.Build
import android.provider.Settings
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs actual user-supplied Aviator recordings through the real Android display-capture
 * path: VideoView -> displayed emulator frame -> MediaProjection/ImageReader ->
 * ScreenMonitorService -> existing OCR/visual detector.
 *
 * This test measures the current detector without changing its thresholds.
 * Fly-away markers are manually observed annotations, not generated outcomes.
 */
@RunWith(AndroidJUnit4::class)
class RealAviatorVideoReplayTest {

    private data class Fixture(
        val asset: String,
        val sourceStartMs: Long,
        val markersMs: LongArray,
        val layout: String,
        val minimumWarningLeadMs: Long = 350L,
        val maximumWarningLeadMs: Long = 2_000L
    )

    private data class ReplayEvent(
        val state: String,
        val name: String,
        val detail: String,
        val durationMs: Long
    )

    @Test
    fun uploadedRealAviatorVideosRunThroughTheLiveMonitorAndExportTimingTelemetry() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)

        // The runner grants SYSTEM_ALERT_WINDOW once before launching both test classes
        // in the same instrumentation session. Do not re-run appops here: test-process
        // shell identity differs across Android 8.1 emulator images.
        assertTrue(
            "Overlay permission missing for ${target.packageName}; sdk=${Build.VERSION.SDK_INT}, " +
                "settingsCanDraw=${Settings.canDrawOverlays(target)}, " +
                "appOpMode=${OverlayPermissionChecker.appOpMode(target)}",
            OverlayPermissionChecker.canDraw(target)
        )

        val fixtures = listOf(
            // Existing compact diagnostic excerpts. Their lengths differ; the
            // marker offsets are local to each clip and are validated independently.
            Fixture("real_aviator/massive100x.mp4", 68_000L, longArrayOf(5_200L), "portrait-mobile"),
            Fixture("real_aviator/strategy.mp4", 246_000L, longArrayOf(8_000L), "portrait-mobile"),
            Fixture("real_aviator/bigwin.mp4", 81_000L, longArrayOf(3_600L), "landscape-browser")
        )

        val bundledAssets = instrumentation.context.assets.list("real_aviator").orEmpty().toSet()
        val requiredAssets = setOf("massive100x.mp4", "strategy.mp4", "bigwin.mp4")
        assertTrue(
            "Full-round real gameplay clips are missing from app/src/androidTest/assets/real_aviator/. " +
                "Required=$requiredAssets, bundled=$bundledAssets",
            bundledAssets.containsAll(requiredAssets)
        )

        val events = CopyOnWriteArrayList<ReplayEvent>()
        val replayReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != AviatorVideoReplayActivity.ACTION_TEST_REPLAY_EVENT) return
                events.add(
                    ReplayEvent(
                        state = intent.getStringExtra(AviatorVideoReplayActivity.EXTRA_TEST_REPLAY_STATE).orEmpty(),
                        name = intent.getStringExtra(AviatorVideoReplayActivity.EXTRA_TEST_REPLAY_NAME).orEmpty(),
                        detail = intent.getStringExtra(AviatorVideoReplayActivity.EXTRA_TEST_REPLAY_DETAIL).orEmpty(),
                        durationMs = intent.getLongExtra(AviatorVideoReplayActivity.EXTRA_TEST_REPLAY_DURATION_MS, 0L)
                    )
                )
            }
        }
        target.registerReceiver(replayReceiver, IntentFilter(AviatorVideoReplayActivity.ACTION_TEST_REPLAY_EVENT))

        var mainScenario: ActivityScenario<MainActivity>? = null
        val reportsDir = File(target.filesDir, "test-reports/real-aviator").apply { mkdirs() }
        val summaryFile = File(reportsDir, "emulator-real-video-results.csv")
        val summary = StringBuilder(
            "recording,layout,source_start_ms,clip_duration_ms,flyaway_markers,accuracy_eligible,red_events,missed_markers,extra_red_events,visual_samples,raw_report\n"
        )

        // Playback/telemetry alone is not a successful warning test: every
        // annotated FLEW AWAY marker must have exactly one preceding RED.
        val accuracyFailures = mutableListOf<String>()

        try {
            mainScenario = ActivityScenario.launch(MainActivity::class.java)
            mainScenario.onActivity { activity ->
                activity.findViewById<android.widget.Button>(R.id.start).performClick()
            }

            val consentButton: UiObject2? =
                device.wait(Until.findObject(By.res("android", "button1")), 15_000L)
                    ?: device.wait(Until.findObject(By.textContains("Start now")), 5_000L)
                    ?: device.wait(Until.findObject(By.textContains("START NOW")), 5_000L)
            assertNotNull("Android MediaProjection consent dialog did not appear.", consentButton)
            consentButton!!.click()

            val activityManager = target.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            assertTrue(
                "ScreenMonitorService did not remain running after consent.",
                waitUntil(20_000L) {
                    @Suppress("DEPRECATION")
                    activityManager.getRunningServices(100).any {
                        it.service.className == ScreenMonitorService::class.java.name
                    }
                }
            )

            target.startService(
                Intent(target, ScreenMonitorService::class.java)
                    .setAction(ScreenMonitorService.ACTION_DEBUG_HIDE_OVERLAY)
            )
            SystemClock.sleep(800L)

            for (fixture in fixtures) {
                val assetName = fixture.asset.substringAfterLast('/')
                val inputFile = copyAsset(instrumentation.context, fixture.asset, File(target.cacheDir, "real-aviator"))
                // Reject clearly truncated fixtures before playback. Clip length is
                // intentionally not fixed: separate recordings/rounds have different
                // durations, and every annotated end is checked against its own clip.
                assertTrue(
                    "$assetName fixture is incomplete (${inputFile.length()} bytes). " +
                        "Replace the bundled real_aviator MP4 files with the full-round Android 8.1 fixtures.",
                    inputFile.length() >= 3_000L
                )
                val metadata = android.media.MediaMetadataRetriever()
                val metadataValues = try {
                    metadata.setDataSource(inputFile.absolutePath)
                    Triple(
                        metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L,
                        metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                            ?.toIntOrNull() ?: 0,
                        metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                            ?.toIntOrNull() ?: 0
                    )
                } finally {
                    metadata.release()
                }
                val clipDurationMs = metadataValues.first
                val sourceWidth = metadataValues.second
                val sourceHeight = metadataValues.third
                // The bundled 96–160 px / 2 fps excerpts are useful for playback and
                // capture-path diagnostics only. Accuracy gates are enabled only for
                // genuine source-resolution recordings.
                val accuracyEligible = maxOf(sourceWidth, sourceHeight) >= 720 &&
                    minOf(sourceWidth, sourceHeight) >= 400
                if (accuracyEligible) {
                    assertTrue(
                        "$assetName is full-resolution but has fewer than two manually annotated rounds. " +
                            "Add every FLEW AWAY position to markersMs; one marker per video is not an all-round test.",
                        fixture.markersMs.size >= 2
                    )
                }
                assertTrue(
                    "$assetName round-end markers must be strictly increasing: ${fixture.markersMs.contentToString()}",
                    fixture.markersMs.toList().zipWithNext().all { it.first < it.second }
                )
                assertTrue(
                    "$assetName has an invalid or unreadable MP4 duration (${clipDurationMs}ms).",
                    clipDurationMs > 0L
                )
                assertTrue(
                    "$assetName has a fly-away marker outside its own clip. " +
                        "duration=${clipDurationMs}ms markers=${fixture.markersMs.contentToString()}",
                    fixture.markersMs.all { it in 0L until clipDurationMs }
                )
                android.util.Log.i(
                    "REAL_AVIATOR_FIXTURE",
                    "name=$assetName bytes=${inputFile.length()} size=${sourceWidth}x${sourceHeight} " +
                        "durationMs=$clipDurationMs accuracyEligible=$accuracyEligible " +
                        "markersMs=${fixture.markersMs.contentToString()}"
                )
                val reportFile = File(reportsDir, assetName.removeSuffix(".mp4") + "-timing.csv")
                reportFile.delete()

                val eventStartIndex = events.size
                val replayIntent = Intent(target, AviatorVideoReplayActivity::class.java)
                    .putExtra(AviatorVideoReplayActivity.EXTRA_TEST_VIDEO_PATH, inputFile.absolutePath)
                    .putExtra(AviatorVideoReplayActivity.EXTRA_TEST_REPORT_PATH, reportFile.absolutePath)
                    .putExtra(AviatorVideoReplayActivity.EXTRA_TEST_FLYAWAY_POSITIONS_MS, fixture.markersMs)

                mainScenario!!.onActivity { activity -> activity.startActivity(replayIntent) }

                val started = waitForEvent(events, eventStartIndex, assetName, "STARTED", 20_000L)
                assertNotNull("$assetName did not start video playback: ${events.takeLast(8)}", started)

                val firstFrame = waitForEvent(
                    events, eventStartIndex, assetName, "FIRST_FRAME_RENDERED", 10_000L
                )
                assertNotNull(
                    "$assetName MediaPlayer started but TextureView never rendered a decoded frame.",
                    firstFrame
                )

                val clipDuration = started!!.durationMs
                // Capture only the central video region. The previous whole-screen
                // variance check could pass from replay buttons while the TextureView
                // itself remained black or incorrectly zoomed.
                SystemClock.sleep(300L)
                val screenshotFile = File(
                    reportsDir,
                    assetName.removeSuffix(".mp4") + "-visible-screen.png"
                )
                if (device.takeScreenshot(screenshotFile)) {
                    val visibleScreen = BitmapFactory.decodeFile(screenshotFile.absolutePath)
                    if (visibleScreen != null) {
                        val screenMean = meanLuminance(visibleScreen)
                        val videoRegion = centralVideoRegion(visibleScreen)
                        val videoRegionSpread = luminanceSpread(videoRegion)
                        android.util.Log.i(
                            "REAL_AVIATOR_SCREENSHOT",
                            "name=$assetName width=${visibleScreen.width} height=${visibleScreen.height} " +
                                "meanLuminance=$screenMean videoRegionSpread=$videoRegionSpread " +
                                "file=${screenshotFile.absolutePath}"
                        )
                        assertTrue(
                            "$assetName central video area is blank or uniformly cropped; " +
                                "TextureView did not display the source recording. spread=$videoRegionSpread",
                            videoRegionSpread >= 0.035
                        )
                        videoRegion.recycle()
                        // A tiny JPEG thumbnail in Logcat lets CI artifacts preserve
                        // what Android actually displayed without pulling app-private
                        // screenshots from the emulator after instrumentation teardown.
                        val thumbnail = Bitmap.createScaledBitmap(visibleScreen, 72, 128, true)
                        val thumbnailBytes = ByteArrayOutputStream()
                        thumbnail.compress(Bitmap.CompressFormat.JPEG, 45, thumbnailBytes)
                        android.util.Log.i(
                            "REAL_AVIATOR_SCREEN_THUMB",
                            "name=$assetName base64=" +
                                Base64.encodeToString(thumbnailBytes.toByteArray(), Base64.NO_WRAP)
                        )
                        thumbnail.recycle()
                        visibleScreen.recycle()
                    } else {
                        android.util.Log.w("REAL_AVIATOR_SCREENSHOT", "Screenshot file could not be decoded for $assetName")
                    }
                } else {
                    android.util.Log.w("REAL_AVIATOR_SCREENSHOT", "No screenshot saved for $assetName")
                }

                val completed = waitForEvent(events, eventStartIndex, assetName, "COMPLETED", clipDuration + 45_000L)
                val error = events.drop(eventStartIndex).firstOrNull {
                    it.name == assetName && it.state == "ERROR"
                }
                assertNotNull(
                    "$assetName failed to complete; error=$error events=${events.takeLast(12)}",
                    completed
                )
                assertTrue("$assetName did not produce a report file: $reportFile", reportFile.isFile && reportFile.length() > 100L)

                val reportLines = reportFile.readText().lines()
                // Preserve the full per-frame detector telemetry in the CI artifact.
                // App-private files are not readable after AndroidJUnitRunner tears down
                // the target package, so export the report while this process is alive.
                reportLines.forEachIndexed { lineIndex, line ->
                    android.util.Log.i(
                        "REAL_AVIATOR_TELEMETRY",
                        "$assetName|$lineIndex|$line"
                    )
                }
                val resultRows = reportLines.filter { it.startsWith("\"$assetName\"") }
                val redPositions = reportLines
                    .filter { it.matches(Regex("\\d+,RED,\\d+")) }
                    .mapNotNull { it.substringAfterLast(',').toLongOrNull() }
                    .sorted()
                val rawRedCount = redPositions.size
                val sampleLines = reportLines.filter { it.startsWith("SAMPLE,") }
                val sampleCount = sampleLines.size
                val roundAudit = auditAnnotatedRounds(
                    fixture.markersMs.toList(),
                    redPositions,
                    fixture.minimumWarningLeadMs,
                    fixture.maximumWarningLeadMs
                )
                val missedCount = roundAudit.count { it.warningLeadMs == null }
                val trailingRedCount = fixture.markersMs.lastOrNull()?.let { lastEnd ->
                    redPositions.count { it > lastEnd }
                } ?: redPositions.size
                val extraCount = roundAudit.sumOf { it.extraRedEvents } + trailingRedCount
                val warningLeads = roundAudit.mapNotNull { it.warningLeadMs }
                val identitySamples = sampleLines.count { it.contains("identityConfirmed=true") }
                val liveRoundSamples = sampleLines.count { it.contains("roundActive=true") }
                val scoringSamples = sampleLines.count { it.contains("warningScoringActive=true") }

                assertTrue("$assetName was not observed by ScreenMonitorService; visual samples=$sampleCount", sampleCount >= 6)
                if (accuracyEligible) {
                    assertTrue(
                        "$assetName did not pass live identity/round/scoring gates: " +
                            "identity=$identitySamples roundActive=$liveRoundSamples scoring=$scoringSamples",
                        identitySamples >= 3 && liveRoundSamples >= 3 && scoringSamples >= 3
                    )
                } else {
                    android.util.Log.i(
                        "REAL_AVIATOR_ACCURACY_SKIPPED",
                        "$assetName is diagnostic-only (${sourceWidth}x${sourceHeight}); " +
                            "playback/capture checked, but no warning-accuracy claim is made."
                    )
                }
                assertTrue(
                    "$assetName report does not contain the annotated number of round ends. rows=$resultRows",
                    resultRows.size == fixture.markersMs.size
                )

                summary.append("\"$assetName\",")
                    .append(fixture.layout).append(',')
                    .append(fixture.sourceStartMs).append(',')
                    .append(clipDuration).append(',')
                    .append(fixture.markersMs.size).append(',')
                    .append(accuracyEligible).append(',')
                    .append(rawRedCount).append(',')
                    .append(if (accuracyEligible) missedCount else "NA").append(',')
                    .append(if (accuracyEligible) extraCount else "NA").append(',')
                    .append(sampleCount).append(',')
                    .append("\"").append(reportFile.absolutePath.replace("\"", "\"\"")).append("\"\n")

                android.util.Log.i(
                    "REAL_AVIATOR_VIDEO_RESULT",
                    "name=$assetName layout=${fixture.layout} durationMs=$clipDuration " +
                        "accuracyEligible=$accuracyEligible annotatedRounds=${fixture.markersMs.size} " +
                        "redEvents=$rawRedCount missed=${if (accuracyEligible) missedCount else "NA"} " +
                        "extra=${if (accuracyEligible) extraCount else "NA"} visualSamples=$sampleCount"
                )

                val outOfWindowLeads = warningLeads.filter {
                    it !in fixture.minimumWarningLeadMs..fixture.maximumWarningLeadMs
                }
                if (accuracyEligible) {
                    val activityMisses = resultRows.count { it.contains(",MISSED,") }
                    val activityRoundExtras = resultRows.sumOf {
                        it.substringAfterLast(',').toIntOrNull() ?: 0
                    }
                    assertTrue(
                        "$assetName replay CSV and independent per-round oracle disagree: " +
                            "CSV misses=$activityMisses oracle misses=$missedCount; " +
                            "CSV extras=$activityRoundExtras oracle round extras=${roundAudit.sumOf { it.extraRedEvents }}",
                        activityMisses == missedCount &&
                            activityRoundExtras == roundAudit.sumOf { it.extraRedEvents }
                    )
                }
                if (accuracyEligible && (
                    missedCount != 0 || rawRedCount != fixture.markersMs.size || extraCount != 0 ||
                        warningLeads.size != fixture.markersMs.size || outOfWindowLeads.isNotEmpty()
                    )
                ) {
                    accuracyFailures.add(
                        "$assetName: annotatedRounds=${fixture.markersMs.size}, RED=$rawRedCount, " +
                            "missed=$missedCount, extra=$extraCount, leadsMs=$warningLeads, " +
                            "requiredLeadMs=${fixture.minimumWarningLeadMs}..${fixture.maximumWarningLeadMs}"
                    )
                }

                device.pressBack()
                SystemClock.sleep(600L)
                target.startService(
                    Intent(target, ScreenMonitorService::class.java)
                        .setAction(ScreenMonitorService.ACTION_DEBUG_HIDE_OVERLAY)
                )
                SystemClock.sleep(600L)
            }

            summaryFile.writeText(summary.toString())
            summary.toString().lineSequence().forEach { line ->
                android.util.Log.i("REAL_AVIATOR_SUMMARY", line)
            }
            assertTrue("No real-video replay summary was written.", summaryFile.length() > 100L)
            assertTrue(
                "REAL AVIATOR WARNING ACCURACY FAILED — every annotated round needs exactly " +
                    "one RED inside its own lead window, with no missed or extra RED events: " +
                    accuracyFailures.joinToString("; "),
                accuracyFailures.isEmpty()
            )
        } finally {
            try { target.unregisterReceiver(replayReceiver) } catch (_: Throwable) {}
            target.stopService(Intent(target, ScreenMonitorService::class.java))
            mainScenario?.close()
        }
    }

    @Test
    fun roundAuditScoresEachRoundIndependentlyAndDetectsMissesAndDuplicates() {
        val markers = listOf(10_000L, 30_000L, 42_000L)
        val correct = auditAnnotatedRounds(
            markers, listOf(8_500L, 28_500L, 40_500L), 350L, 2_000L
        )
        assertTrue(correct.size == 3)
        assertTrue(correct.all { it.warningLeadMs == 1_500L && it.extraRedEvents == 0 })

        val faulty = auditAnnotatedRounds(
            markers, listOf(8_500L, 8_700L, 28_500L, 39_500L), 350L, 2_000L
        )
        assertTrue(faulty.count { it.warningLeadMs == null } == 1)
        assertTrue(faulty.sumOf { it.extraRedEvents } == 2)
        assertTrue(faulty[0].warningLeadMs == 1_500L)
        assertTrue(faulty[1].warningLeadMs == 1_500L)
    }

    private data class RoundAudit(
        val warningLeadMs: Long?,
        val extraRedEvents: Int
    )

    /**
     * Test oracle only: it consumes RED timestamps emitted by the production service.
     * It never feeds annotations into the detector or changes production decisions.
     * Each round is the interval after the previous annotated fly-away through this
     * annotated fly-away. Only one RED in the configured lead window is accepted.
     */
    private fun auditAnnotatedRounds(
        markersMs: List<Long>,
        redPositionsMs: List<Long>,
        minimumLeadMs: Long,
        maximumLeadMs: Long
    ): List<RoundAudit> {
        val redEvents = redPositionsMs.sorted()
        var previousEndMs = -1L
        return markersMs.sorted().map { endMs ->
            val roundEvents = redEvents.filter {
                it > previousEndMs && it <= endMs
            }
            val validEvents = roundEvents.filter { eventMs ->
                val leadMs = endMs - eventMs
                leadMs in minimumLeadMs..maximumLeadMs
            }
            val accepted = validEvents.firstOrNull()
            val result = RoundAudit(
                warningLeadMs = accepted?.let { endMs - it },
                extraRedEvents = (roundEvents.size - if (accepted == null) 0 else 1)
                    .coerceAtLeast(0)
            )
            previousEndMs = endMs
            result
        }
    }

    private fun centralVideoRegion(bitmap: Bitmap): Bitmap {
        val left = (bitmap.width * 0.05f).toInt().coerceIn(0, bitmap.width - 1)
        val top = (bitmap.height * 0.12f).toInt().coerceIn(0, bitmap.height - 1)
        val regionWidth = (bitmap.width * 0.90f).toInt().coerceAtLeast(1)
            .coerceAtMost(bitmap.width - left)
        val regionHeight = (bitmap.height * 0.64f).toInt().coerceAtLeast(1)
            .coerceAtMost(bitmap.height - top)
        return Bitmap.createBitmap(bitmap, left, top, regionWidth, regionHeight)
    }

    private fun luminanceSamples(bitmap: Bitmap): List<Double> {
        val stepX = (bitmap.width / 64).coerceAtLeast(1)
        val stepY = (bitmap.height / 64).coerceAtLeast(1)
        val values = ArrayList<Double>()
        for (y in 0 until bitmap.height step stepY) {
            for (x in 0 until bitmap.width step stepX) {
                val pixel = bitmap.getPixel(x, y)
                val red = (pixel shr 16) and 0xFF
                val green = (pixel shr 8) and 0xFF
                val blue = pixel and 0xFF
                values.add((0.2126 * red + 0.7152 * green + 0.0722 * blue) / 255.0)
            }
        }
        return values
    }

    private fun meanLuminance(bitmap: Bitmap): Double =
        luminanceSamples(bitmap).average().takeIf { it.isFinite() } ?: 0.0

    private fun luminanceSpread(bitmap: Bitmap): Double {
        val values = luminanceSamples(bitmap)
        if (values.size < 2) return 0.0
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        return kotlin.math.sqrt(variance)
    }

    private fun copyAsset(context: Context, asset: String, destinationDir: File): File {
        destinationDir.mkdirs()
        val destination = File(destinationDir, asset.substringAfterLast('/'))
        context.assets.open(asset).use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
        assertTrue("Test video asset was empty or missing: $asset", destination.isFile && destination.length() > 1_000L)
        return destination
    }
    private fun waitForEvent(
        events: List<ReplayEvent>,
        startIndex: Int,
        name: String,
        state: String,
        timeoutMs: Long
    ): ReplayEvent? {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            val event = events.drop(startIndex).lastOrNull { it.name == name && it.state == state }
            if (event != null) return event
            SystemClock.sleep(100L)
        }
        return events.drop(startIndex).lastOrNull { it.name == name && it.state == state }
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(200L)
        }
        return condition()
    }
}
