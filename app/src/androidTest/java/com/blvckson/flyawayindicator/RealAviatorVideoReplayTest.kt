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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs actual user-supplied Aviator recordings through the real Android display-capture
 * path: TextureView/MediaPlayer -> displayed emulator frame -> MediaProjection/ImageReader ->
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
        val maximumWarningLeadMs: Long = 2_000L,
        val videoId: String = "SMOKE",
        val roundNumber: Int = 1,
        val markerUncertaintyMs: Long = 1_000L,
        val markerSource: String = "manual annotation (approx. ±1s)",
        val diagnosticOnly: Boolean = false,
        val requireLiveIdentification: Boolean = false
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
            "Overlay permission missing for ${target.packageName}; sdk=${Build.VERSION.SDK_INT}",
            Settings.canDrawOverlays(target)
        )

        val requireFull55 = InstrumentationRegistry.getArguments()
            .getString("realAviator.requireFull55") == "true"
        val fixtures = loadFixtures(instrumentation.context, target, requireFull55)
        android.util.Log.i(
            "REAL_AVIATOR_FIXTURE_SET",
            "roundFixtures=${fixtures.size}; full55=${fixtures.size == 55}; " +
                "requiredFull55=$requireFull55"
        )
        assertTrue("No real Aviator fixtures were loaded.", fixtures.isNotEmpty())
        if (requireFull55) {
            assertEquals(
                "Full 55-round acceptance was requested, but the fixture count is incomplete.",
                55,
                fixtures.size
            )
        }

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
            "run_mode,video_id,round,recording,layout,source_start_ms,clip_duration_ms,flyaway_markers," +
                "marker_uncertainty_ms,marker_source,timing_certifiable,apparent_in_window,red_events,missed_markers," +
                "extra_red_events,visual_samples,identity_samples,live_round_samples,scoring_samples," +
                "capture_frames,processed_frames,capture_frame_errors,raw_report\n"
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
                val assetName = fixture.asset.substringAfterLast('/').removeSuffix(".parts").removeSuffix(".b64")
                val inputFile = copyAsset(instrumentation.context, fixture.asset, File(target.cacheDir, "real-aviator"))
                // Reject truncated fixture clips before playback. Android 8.1 otherwise
                // reports only opaque MEDIA_ERROR_UNKNOWN for an unreadable MP4.
                assertTrue(
                    "$assetName fixture is incomplete (${inputFile.length()} bytes). " +
                        "Replace the bundled real_aviator MP4 files with the full-round Android 8.1 fixtures.",
                    inputFile.length() >= 3_000L
                )
                val metadata = android.media.MediaMetadataRetriever()
                val markerInClipMs = fixture.markersMs.maxOrNull() ?: 0L
                var sourceWidth = 0
                var sourceHeight = 0
                var sourceFrameMean = 0.0
                var sourceFrameSpread = 0.0
                val clipDurationMs = try {
                    metadata.setDataSource(inputFile.absolutePath)
                    val duration = metadata.extractMetadata(
                        android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
                    )?.toLongOrNull() ?: 0L
                    sourceWidth = metadata.extractMetadata(
                        android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
                    )?.toIntOrNull() ?: 0
                    sourceHeight = metadata.extractMetadata(
                        android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
                    )?.toIntOrNull() ?: 0
                    val minimumFixtureBytes = if (fixture.diagnosticOnly) 3_000L else 20_000L
                    val minimumDimensionPx = if (fixture.diagnosticOnly) 64 else 320
                    assertTrue(
                        "$assetName is too small to be replayed " +
                            "(${inputFile.length()} bytes; required at least ${minimumFixtureBytes}).",
                        inputFile.length() >= minimumFixtureBytes
                    )
                    assertTrue(
                        "$assetName has an unsupported or missing video size: ${sourceWidth}x${sourceHeight}.",
                        sourceWidth >= minimumDimensionPx && sourceHeight >= minimumDimensionPx
                    )
                    val probeAtMs = (markerInClipMs - 800L).coerceAtLeast(0L)
                    val sourceProbe = metadata.getFrameAtTime(
                        probeAtMs * 1_000L,
                        android.media.MediaMetadataRetriever.OPTION_CLOSEST
                    )
                    assertNotNull(
                        "$assetName could not decode a source frame ${probeAtMs}ms before FLEW AWAY.",
                        sourceProbe
                    )
                    val decodedProbe = sourceProbe
                        ?: throw AssertionError("$assetName returned a null decoded source frame.")
                    sourceFrameMean = meanLuminance(decodedProbe)
                    sourceFrameSpread = luminanceSpread(decodedProbe)
                    decodedProbe.recycle()
                    val minimumFrameMean = if (fixture.diagnosticOnly) 0.01 else 0.035
                    val minimumFrameSpread = if (fixture.diagnosticOnly) 0.008 else 0.025
                    assertTrue(
                        "$assetName source frame is visually blank/corrupt near the round end " +
                            "(mean=$sourceFrameMean, spread=$sourceFrameSpread).",
                        sourceFrameMean >= minimumFrameMean &&
                            sourceFrameSpread >= minimumFrameSpread
                    )
                    duration
                } finally {
                    metadata.release()
                }
                assertTrue(
                    "$assetName is incomplete: duration=${clipDurationMs}ms, " +
                        "marker=${markerInClipMs}ms; expected at least 1.2s after FLEW AWAY.",
                    clipDurationMs >= markerInClipMs + 1_200L && clipDurationMs <= 120_000L
                )
                android.util.Log.i(
                    "REAL_AVIATOR_FIXTURE",
                    "name=$assetName videoId=${fixture.videoId} round=${fixture.roundNumber} " +
                        "bytes=${inputFile.length()} size=${sourceWidth}x${sourceHeight} " +
                        "durationMs=$clipDurationMs sourceFrameMean=$sourceFrameMean " +
                        "sourceFrameSpread=$sourceFrameSpread"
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

                val clipDuration = started!!.durationMs
                // STARTED is emitted by MediaPlayer.onPrepared. It is not proof
                // that a decoded frame has reached the display. Wait until the
                // TextureView reports a rendered frame at the same terminal-near
                // timestamp used by the source-frame decode validation.
                val displayProbeAtMs = (markerInClipMs - 800L).coerceAtLeast(500L)
                val displayedFrame = waitForEvent(
                    events,
                    eventStartIndex,
                    assetName,
                    "FRAME_READY",
                    minOf(clipDuration + 5_000L, displayProbeAtMs + 12_000L)
                )
                assertNotNull(
                    "$assetName playback prepared but never rendered a decoded TextureView frame " +
                        "at/after ${displayProbeAtMs}ms. A prepared MediaPlayer is not visible-video evidence.",
                    displayedFrame
                )
                SystemClock.sleep(250L)
                // Save a true emulator screenshot after the target video frame is rendered.
                // This distinguishes player rendering from MediaProjection capture.
                val screenshotFile = File(
                    reportsDir,
                    assetName.removeSuffix(".mp4") + "-visible-screen.png"
                )
                assertTrue(
                    "$assetName Android emulator screenshot was not captured.",
                    device.takeScreenshot(screenshotFile)
                )
                val visibleScreen = BitmapFactory.decodeFile(screenshotFile.absolutePath)
                    ?: throw AssertionError("$assetName emulator screenshot could not be decoded.")
                try {
                    val screenMean = meanLuminance(visibleScreen)
                    val screenSpread = luminanceSpread(visibleScreen)
                    val viewportTop = if (sourceWidth > sourceHeight) 0.32 else 0.08
                    val viewportBottom = if (sourceWidth > sourceHeight) 0.68 else 0.72
                    val topPx = (visibleScreen.height * viewportTop).toInt()
                        .coerceIn(0, visibleScreen.height - 1)
                    val bottomPx = (visibleScreen.height * viewportBottom).toInt()
                        .coerceIn(topPx + 1, visibleScreen.height)
                    val gameViewport = Bitmap.createBitmap(
                        visibleScreen,
                        0,
                        topPx,
                        visibleScreen.width,
                        bottomPx - topPx
                    )
                    val gameMean = meanLuminance(gameViewport)
                    val gameSpread = luminanceSpread(gameViewport)
                    gameViewport.recycle()
                    android.util.Log.i(
                        "REAL_AVIATOR_SCREENSHOT",
                        "name=$assetName width=${visibleScreen.width} height=${visibleScreen.height} " +
                            "screenMean=$screenMean screenSpread=$screenSpread " +
                            "gameViewportMean=$gameMean gameViewportSpread=$gameSpread " +
                            "file=${screenshotFile.absolutePath}"
                    )
                    // Use the same visible-gameplay requirement for smoke and full
                    // fixtures. A permissive smoke threshold allowed a nearly black
                    // TextureView surface to pass as a successful real-video replay.
                    val minimumViewportMean = 0.035
                    val minimumViewportSpread = 0.025
                    // Always preserve the visible-screen thumbnail before asserting,
                    // so a future blank-frame regression remains diagnosable in CI.
                    val thumbnail = Bitmap.createScaledBitmap(visibleScreen, 72, 128, true)
                    val thumbnailBytes = ByteArrayOutputStream()
                    thumbnail.compress(Bitmap.CompressFormat.JPEG, 45, thumbnailBytes)
                    android.util.Log.i(
                        "REAL_AVIATOR_SCREEN_THUMB",
                        "name=$assetName base64=" +
                            Base64.encodeToString(thumbnailBytes.toByteArray(), Base64.NO_WRAP)
                    )
                    thumbnail.recycle()
                    assertTrue(
                        "$assetName game viewport is blank after a decoded frame was rendered; " +
                            "playback controls alone must not satisfy the visible-video check " +
                            "(positionMs=${displayedFrame!!.durationMs}, mean=$gameMean, spread=$gameSpread).",
                        gameMean >= minimumViewportMean &&
                            gameSpread >= minimumViewportSpread
                    )
                } finally {
                    visibleScreen.recycle()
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
                val rawRedCount = reportLines.count { it.matches(Regex("\\d+,RED,\\d+")) }
                val sampleLines = reportLines.filter { it.startsWith("SAMPLE,") }
                val sampleCount = sampleLines.size
                val missedCount = resultRows.count { it.contains(",MISSED,") }
                val extraCount = resultRows.sumOf { row -> row.substringAfterLast(',').toIntOrNull() ?: 0 }
                val identitySamples = sampleLines.count { it.contains("identityConfirmed=true") }
                val liveRoundSamples = sampleLines.count { it.contains("roundActive=true") }
                val scoringSamples = sampleLines.count { it.contains("warningScoringActive=true") }
                val captureFrames = sampleLines.mapNotNull { Regex("""(?:^|[;,])captureFrames=(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() }.maxOrNull() ?: 0L
                val processedFrames = sampleLines.mapNotNull { Regex("""(?:^|[;,])processedFrames=(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() }.maxOrNull() ?: 0L
                val captureFrameErrors = sampleLines.mapNotNull { Regex("""(?:^|[;,])captureFrameErrors=(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() }.maxOrNull() ?: 0L

                assertTrue("$assetName produced no MediaProjection/ImageReader frames.", captureFrames > 0L)
                assertTrue("$assetName produced no processed detector frames.", processedFrames > 0L)
                if (fixture.requireLiveIdentification) {
                    assertTrue(
                        "$assetName replay produced no verified OCR chart-multiplier samples; " +
                            "the smoke harness must demonstrate real game identification.",
                        identitySamples > 0
                    )
                    assertTrue(
                        "$assetName replay never armed the live round/scoring path; " +
                            "identity=$identitySamples live=$liveRoundSamples scoring=$scoringSamples.",
                        liveRoundSamples > 0 && scoringSamples > 0
                    )
                }
                assertTrue(
                    "$assetName report does not contain the annotated number of round ends. rows=$resultRows",
                    resultRows.size == fixture.markersMs.size
                )

                val warningLeads = resultRows.mapNotNull { it.split(',').getOrNull(4)?.toLongOrNull() }
                val timingCertifiable =
                    fixture.markerUncertaintyMs * 2L <=
                        (fixture.maximumWarningLeadMs - fixture.minimumWarningLeadMs)
                val guaranteedMinimumLeadMs =
                    fixture.minimumWarningLeadMs + fixture.markerUncertaintyMs
                val guaranteedMaximumLeadMs =
                    fixture.maximumWarningLeadMs - fixture.markerUncertaintyMs
                val guaranteedWindowDescription = if (timingCertifiable) {
                    "$guaranteedMinimumLeadMs..$guaranteedMaximumLeadMs"
                } else {
                    "not-certifiable-from-marker-uncertainty"
                }
                val apparentInWindowCount = warningLeads.count {
                    it in fixture.minimumWarningLeadMs..fixture.maximumWarningLeadMs
                }

                summary.append(if (fixture.diagnosticOnly) "SMOKE_DIAGNOSTIC" else "FULL55_ACCEPTANCE").append(',')
                    .append(fixture.videoId).append(',')
                    .append(fixture.roundNumber).append(',')
                    .append("\"$assetName\",")
                    .append(csv(fixture.layout)).append(',')
                    .append(fixture.sourceStartMs).append(',')
                    .append(clipDuration).append(',')
                    .append(fixture.markersMs.size).append(',')
                    .append(fixture.markerUncertaintyMs).append(',')
                    .append(csv(fixture.markerSource)).append(',')
                    .append(timingCertifiable).append(',')
                    .append(apparentInWindowCount).append(',')
                    .append(rawRedCount).append(',')
                    .append(missedCount).append(',')
                    .append(extraCount).append(',')
                    .append(sampleCount).append(',')
                    .append(identitySamples).append(',')
                    .append(liveRoundSamples).append(',')
                    .append(scoringSamples).append(',')
                    .append(captureFrames).append(',')
                    .append(processedFrames).append(',')
                    .append(captureFrameErrors).append(',')
                    .append("\"").append(reportFile.absolutePath.replace("\"", "\"\"")).append("\"\n")

                val outOfWindowLeads = if (timingCertifiable) {
                    warningLeads.filter { it !in guaranteedMinimumLeadMs..guaranteedMaximumLeadMs }
                } else {
                    emptyList()
                }
                android.util.Log.i(
                    "REAL_AVIATOR_VIDEO_RESULT",
                    "runMode=${if (fixture.diagnosticOnly) "SMOKE_DIAGNOSTIC" else "FULL55_ACCEPTANCE"} " +
                        "videoId=${fixture.videoId} round=${fixture.roundNumber} name=$assetName " +
                        "layout=${fixture.layout} durationMs=$clipDuration " +
                        "markers=${fixture.markersMs.size} RED=$rawRedCount missed=$missedCount " +
                        "extra=$extraCount leadsMs=$warningLeads markerUncertaintyMs=${fixture.markerUncertaintyMs} " +
                        "timingCertifiable=$timingCertifiable visualSamples=$sampleCount"
                )

                if (!fixture.diagnosticOnly &&
                    (missedCount != 0 || rawRedCount != fixture.markersMs.size || extraCount != 0 ||
                        warningLeads.size != fixture.markersMs.size ||
                        (timingCertifiable && outOfWindowLeads.isNotEmpty()) || !timingCertifiable)
                ) {
                    accuracyFailures.add(
                        "$assetName: markers=${fixture.markersMs.size}, RED=$rawRedCount, " +
                            "missed=$missedCount, extra=$extraCount, leadsMs=$warningLeads, " +
                            "markerUncertaintyMs=${fixture.markerUncertaintyMs}, " +
                            "timingCertifiable=$timingCertifiable, " +
                            "guaranteedLeadWindowMs=$guaranteedWindowDescription"
                    )
                } else if (fixture.diagnosticOnly) {
                    android.util.Log.w(
                        "REAL_AVIATOR_SMOKE_ONLY",
                        "Diagnostic replay only; it is not 55-round acceptance. " +
                            "RED=$rawRedCount markers=${fixture.markersMs.size} " +
                            "leadsMs=$warningLeads timingCertifiable=$timingCertifiable"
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
                "REAL AVIATOR WARNING ACCURACY FAILED — each annotated round needs exactly " +
                    "one RED before its FLEW AWAY marker and no extra RED events: " +
                    accuracyFailures.joinToString("; "),
                accuracyFailures.isEmpty()
            )
        } catch (failure: Throwable) {
            // Export partial state even when playback/rendering or the detector
            // assertion fails. An absent summary must never hide a failed replay.
            val failureRow = "RUN_STATUS,FAILED,replayEvents=${events.size}," +
                "reason=${failure.javaClass.simpleName}\n"
            val partialSummary = summary.toString() + failureRow
            summaryFile.writeText(partialSummary)
            partialSummary.lineSequence().forEach { line ->
                android.util.Log.i("REAL_AVIATOR_SUMMARY", line)
            }
            android.util.Log.e(
                "REAL_AVIATOR_FAILURE",
                "Replay stopped with ${failure.javaClass.simpleName}: ${failure.message}",
                failure
            )
            throw failure
        } finally {
            try { target.unregisterReceiver(replayReceiver) } catch (_: Throwable) {}
            target.stopService(Intent(target, ScreenMonitorService::class.java))
            mainScenario?.close()
        }
    }

    private fun csv(value: String): String =
        "\""+value.replace("\"", "\"\"")+"\""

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

    /**
     * Loads the complete 55-round pack when it is present. Without that optional pack,
     * runs only the already-bundled 15-second real-video smoke excerpt. A smoke run is
     * explicitly diagnostic and can never be reported as 55-round acceptance.
     */
    private fun loadFixtures(
        context: Context,
        target: Context,
        requireFull55: Boolean
    ): List<Fixture> {
        val assets = context.assets.list("real_aviator").orEmpty().toSet()
        val packName = "pr32-55-round-fixtures.zip"
        if (packName !in assets) {
            assertTrue(
                "FULL_55_FIXTURE_PACK_MISSING: CI acceptance requires " +
                    "app/src/androidTest/assets/real_aviator/$packName. " +
                    "A one-clip smoke run must not be counted as the 55-round result.",
                !requireFull55
            )
            // Only one of the legacy smoke clips is a verified playable excerpt.
            // The other two legacy files are truncated at 15 seconds while their
            // old markers point beyond the clip. Keep this honest single-round smoke
            // fallback; the full 55-round pack is required for full validation.
            // A diagnostic panel spanning very short, short, longer portrait and
            // long landscape rounds from the original user-provided recordings.
            // These smoke clips measure detector behavior but never substitute for
            // the strict, independently validated 55-round acceptance archive.
            return listOf(
                Fixture(
                    "real_aviator/B_R01_12p75x_smoke.mp4.parts",
                    0L,
                    longArrayOf(9_800L),
                    "portrait-real-gameplay-144x256",
                    videoId = "B",
                    roundNumber = 1,
                    markerUncertaintyMs = 100L,
                    markerSource = "template-matched FLEW AWAY title at 5fps (±100ms); diagnostic",
                    diagnosticOnly = true,
                    requireLiveIdentification = true
                ),
                Fixture(
                    "real_aviator/C_R01_1p13x_smoke.mp4.parts",
                    0L,
                    longArrayOf(3_000L),
                    "portrait-very-short-round-C",
                    videoId = "C",
                    roundNumber = 1,
                    markerUncertaintyMs = 100L,
                    markerSource = "independently re-located FLEW AWAY title at 5fps (±100ms); diagnostic",
                    diagnosticOnly = true
                ),
                Fixture(
                    "real_aviator/B_R03_1p28x_smoke.mp4.parts",
                    0L,
                    longArrayOf(12_000L),
                    "portrait-short-round-B",
                    videoId = "B",
                    roundNumber = 3,
                    markerUncertaintyMs = 100L,
                    markerSource = "independently re-located FLEW AWAY title at 5fps (±100ms); diagnostic",
                    diagnosticOnly = true
                ),
                Fixture(
                    "real_aviator/C_R02_9p84x_smoke.mp4.parts",
                    0L,
                    longArrayOf(35_000L),
                    "portrait-longer-round-C",
                    videoId = "C",
                    roundNumber = 2,
                    markerUncertaintyMs = 100L,
                    markerSource = "independently re-located FLEW AWAY title at 5fps (±100ms); diagnostic",
                    diagnosticOnly = true
                ),
                Fixture(
                    "real_aviator/A_R07_28p98x_smoke.mp4.parts",
                    0L,
                    longArrayOf(52_000L),
                    "landscape-long-round-A",
                    videoId = "A",
                    roundNumber = 7,
                    markerUncertaintyMs = 100L,
                    markerSource = "independently re-located FLEW AWAY title at 5fps (±100ms); diagnostic",
                    diagnosticOnly = true
                )
            )
        }

        val cacheRoot = File(target.cacheDir, "pr32-55-round-fixtures")
        val bundleRoot = File(cacheRoot, "pr32_55_round_fixtures")
        val manifestFile = File(bundleRoot, "manifest.json")
        if (!manifestFile.isFile) {
            cacheRoot.deleteRecursively()
            cacheRoot.mkdirs()
            java.util.zip.ZipInputStream(context.assets.open("real_aviator/$packName")).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val output = File(cacheRoot, entry.name)
                    val canonicalRoot = cacheRoot.canonicalFile.path + File.separator
                    require(output.canonicalPath.startsWith(canonicalRoot)) {
                        "Unsafe path in 55-round fixture ZIP: ${entry.name}"
                    }
                    if (entry.isDirectory) {
                        output.mkdirs()
                    } else {
                        output.parentFile?.mkdirs()
                        output.outputStream().use { stream -> zip.copyTo(stream) }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        assertTrue("55-round pack is missing manifest.json.", manifestFile.isFile)
        val manifest = org.json.JSONArray(manifestFile.readText())
        if (requireFull55) {
            assertEquals(
                "The full fixture manifest must contain exactly 55 completed rounds.",
                55,
                manifest.length()
            )
        }
        val loaded = ArrayList<Fixture>(manifest.length())
        val perVideoCounts = linkedMapOf<String, Int>()
        val seenRounds = mutableSetOf<String>()
        val seenClips = mutableSetOf<String>()
        for (index in 0 until manifest.length()) {
            val row = manifest.getJSONObject(index)
            val videoId = row.getString("video_id")
            val roundNumber = row.getInt("round")
            val roundKey = "$videoId:$roundNumber"
            assertTrue("Duplicate round annotation in fixture manifest: $roundKey", seenRounds.add(roundKey))
            perVideoCounts[videoId] = (perVideoCounts[videoId] ?: 0) + 1
            val relativeClip = row.getString("clip")
            assertTrue(
                "Unexpected or unsafe clip path for $roundKey: $relativeClip",
                relativeClip.startsWith("rounds/") &&
                    !File(relativeClip).isAbsolute &&
                    File(relativeClip).path.split(File.separatorChar).none { it == ".." }
            )
            assertTrue("Duplicate clip reference in fixture manifest: $relativeClip", seenClips.add(relativeClip))
            val clipFile = File(bundleRoot, relativeClip)
            val bundleRootPrefix = bundleRoot.canonicalFile.path + File.separator
            assertTrue(
                "Fixture path escapes the extracted archive root: $relativeClip",
                clipFile.canonicalPath.startsWith(bundleRootPrefix)
            )
            assertTrue("Missing round clip in 55-round pack: ${clipFile.name}", clipFile.isFile)
            assertTrue(
                "Round fixture ${clipFile.name} is truncated (${clipFile.length()} bytes); " +
                    "each replay clip must preserve the actual recorded chart frames.",
                clipFile.length() >= 20_000L
            )
            val label = "$videoId-R$roundNumber " +
                "${row.getString("outcome_x")}x ${row.getString("multiplier_category")}"
            loaded.add(
                Fixture(
                    asset = clipFile.absolutePath,
                    sourceStartMs = (row.getDouble("source_start_s") * 1_000.0).toLong(),
                    markersMs = longArrayOf(row.getLong("marker_ms")),
                    layout = label,
                    videoId = videoId,
                    roundNumber = roundNumber,
                    markerUncertaintyMs = row.optLong("marker_uncertainty_ms", 1_000L)
                        .coerceAtLeast(0L),
                    markerSource = row.optString(
                        "marker_source",
                        "manual annotation (approx. ±1s)"
                    )
                )
            )
        }
        if (requireFull55) {
            assertEquals(
                "The full fixture pack must contain A=10, B=4 and C=41 completed rounds.",
                linkedMapOf("A" to 10, "B" to 4, "C" to 41),
                perVideoCounts
            )
        }
        assertEquals("A fixture was lost while building the replay list.", manifest.length(), loaded.size)
        if (requireFull55) {
            assertEquals("The full manifest must reference 55 unique MP4 files.", 55, seenClips.size)
        }
        return loaded
    }

    private fun copyAsset(context: Context, asset: String, destinationDir: File): File {
        val directFile = File(asset)
        if (directFile.isAbsolute && directFile.isFile) return directFile
        destinationDir.mkdirs()
        val assetName = asset.substringAfterLast('/')
        val isSplitBase64Asset = asset.endsWith(".parts")
        val isBase64Asset = isSplitBase64Asset || assetName.endsWith(".b64")
        val destinationName = assetName.removeSuffix(".parts").removeSuffix(".b64")
        val destination = File(destinationDir, destinationName)
        if (isSplitBase64Asset) {
            // Keep each checked-in text part small enough for the repository contents
            // API while decoding back to one real H.264 MP4 before Android playback.
            val partNames = context.assets.list(asset).orEmpty()
                .filter { it.startsWith("part") && it.endsWith(".txt") }
                .sorted()
            require(partNames.isNotEmpty()) { "No Base64 parts found for split video asset: $asset" }
            val encoded = partNames.joinToString("") { partName ->
                context.assets.open("$asset/$partName").use { input ->
                    String(input.readBytes(), Charsets.US_ASCII)
                }
            }
            val decoded = Base64.decode(encoded, Base64.DEFAULT)
            destination.outputStream().use { output -> output.write(decoded) }
        } else {
            context.assets.open(asset).use { input ->
                if (isBase64Asset) {
                    val encoded = String(input.readBytes(), Charsets.US_ASCII)
                    val decoded = Base64.decode(encoded, Base64.DEFAULT)
                    destination.outputStream().use { output -> output.write(decoded) }
                } else {
                    destination.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
        assertTrue("Test video was empty or missing after asset extraction: $asset", destination.isFile && destination.length() > 1_000L)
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
