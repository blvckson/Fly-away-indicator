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
            "Overlay permission missing for ${target.packageName}; sdk=${Build.VERSION.SDK_INT}",
            Settings.canDrawOverlays(target)
        )

        val fixtures = loadFixtures(instrumentation.context, target)
        android.util.Log.i(
            "REAL_AVIATOR_FIXTURE_SET",
            "roundFixtures=${fixtures.size}; full55=${fixtures.size == 55}"
        )
        assertTrue("No real Aviator fixtures were loaded.", fixtures.isNotEmpty())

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
            "recording,layout,source_start_ms,clip_duration_ms,flyaway_markers,red_events,missed_markers,extra_red_events,visual_samples,raw_report\n"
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
                // Reject truncated fixture clips before playback. Android 8.1 otherwise
                // reports only opaque MEDIA_ERROR_UNKNOWN for an unreadable MP4.
                assertTrue(
                    "$assetName fixture is incomplete (${inputFile.length()} bytes). " +
                        "Replace the bundled real_aviator MP4 files with the full-round Android 8.1 fixtures.",
                    inputFile.length() >= 3_000L
                )
                val metadata = android.media.MediaMetadataRetriever()
                val clipDurationMs = try {
                    metadata.setDataSource(inputFile.absolutePath)
                    metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                } finally {
                    metadata.release()
                }
                val markerInClipMs = fixture.markersMs.maxOrNull() ?: 0L
                assertTrue(
                    "$assetName is incomplete: duration=${clipDurationMs}ms, " +
                        "marker=${markerInClipMs}ms; expected at least 1.2s after FLEW AWAY.",
                    clipDurationMs >= markerInClipMs + 1_200L && clipDurationMs <= 120_000L
                )
                android.util.Log.i(
                    "REAL_AVIATOR_FIXTURE",
                    "name=$assetName bytes=${inputFile.length()} durationMs=$clipDurationMs"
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
                // Save a true emulator screenshot while the real recording is visible.
                // This distinguishes a player-rendering failure from a MediaProjection
                // capture failure when the detector telemetry contains dark frames.
                SystemClock.sleep(1_000L)
                val screenshotFile = File(
                    reportsDir,
                    assetName.removeSuffix(".mp4") + "-visible-screen.png"
                )
                if (device.takeScreenshot(screenshotFile)) {
                    val visibleScreen = BitmapFactory.decodeFile(screenshotFile.absolutePath)
                    if (visibleScreen != null) {
                        val screenMean = meanLuminance(visibleScreen)
                        val screenSpread = luminanceSpread(visibleScreen)
                        android.util.Log.i(
                            "REAL_AVIATOR_SCREENSHOT",
                            "name=$assetName width=${visibleScreen.width} height=${visibleScreen.height} " +
                                "meanLuminance=$screenMean luminanceSpread=$screenSpread file=${screenshotFile.absolutePath}"
                        )
                        assertTrue(
                            "$assetName screenshot is nearly uniform; the test video is not visibly rendered.",
                            screenSpread >= 0.035
                        )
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
                val rawRedCount = reportLines.count { it.matches(Regex("\\d+,RED,\\d+")) }
                val sampleLines = reportLines.filter { it.startsWith("SAMPLE,") }
                val sampleCount = sampleLines.size
                val missedCount = resultRows.count { it.contains(",MISSED,") }
                val extraCount = resultRows.sumOf { row -> row.substringAfterLast(',').toIntOrNull() ?: 0 }
                val identitySamples = sampleLines.count { it.contains("identityConfirmed=true") }
                val liveRoundSamples = sampleLines.count { it.contains("roundActive=true") }
                val scoringSamples = sampleLines.count { it.contains("warningScoringActive=true") }

                assertTrue(
                    "$assetName report does not contain the annotated number of round ends. rows=$resultRows",
                    resultRows.size == fixture.markersMs.size
                )

                                summary.append("\"$assetName\",")
                    .append(fixture.layout).append(',')
                    .append(fixture.sourceStartMs).append(',')
                    .append(clipDuration).append(',')
                    .append(fixture.markersMs.size).append(',')
                    .append(rawRedCount).append(',')
                    .append(missedCount).append(',')
                    .append(extraCount).append(',')
                    .append(sampleCount).append(',')
                    .append("\"").append(reportFile.absolutePath.replace("\"", "\"\"")).append("\"\n")

                android.util.Log.i(
                    "REAL_AVIATOR_VIDEO_RESULT",
                    "name=$assetName layout=${fixture.layout} durationMs=$clipDuration " +
                        "flyawayMarkers=${fixture.markersMs.size} redEvents=$rawRedCount " +
                        "missed=$missedCount extra=$extraCount visualSamples=$sampleCount"
                )

                val warningLeads = resultRows.mapNotNull { it.split(',').getOrNull(4)?.toLongOrNull() }
                val outOfWindowLeads = warningLeads.filter {
                    it !in fixture.minimumWarningLeadMs..fixture.maximumWarningLeadMs
                }
                if (missedCount != 0 || rawRedCount != fixture.markersMs.size || extraCount != 0 ||
                    warningLeads.size != fixture.markersMs.size || outOfWindowLeads.isNotEmpty()
                ) {
                    accuracyFailures.add(
                        "$assetName: markers=${fixture.markersMs.size}, RED=$rawRedCount, " +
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
                "REAL AVIATOR WARNING ACCURACY FAILED — each annotated round needs exactly " +
                    "one RED before its FLEW AWAY marker and no extra RED events: " +
                    accuracyFailures.joinToString("; "),
                accuracyFailures.isEmpty()
            )
        } finally {
            try { target.unregisterReceiver(replayReceiver) } catch (_: Throwable) {}
            target.stopService(Intent(target, ScreenMonitorService::class.java))
            mainScenario?.close()
        }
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

    /**
     * Loads the complete 55-round pack when it is present. The current three-clip
     * smoke set remains as a fallback, and must never be reported as a 55-round pass.
     */
    private fun loadFixtures(context: Context, target: Context): List<Fixture> {
        val assets = context.assets.list("real_aviator").orEmpty().toSet()
        val packName = "pr32-55-round-fixtures.zip"
        if (packName !in assets) {
            return listOf(
                // Short smoke-test excerpt: source begins at +20s; marker is +29.5s
                // in the source, therefore 9.5s into this 15s bundled clip.
                Fixture("real_aviator/massive100x.mp4", 20_000L, longArrayOf(9_500L), "portrait-mobile"),
                Fixture("real_aviator/strategy.mp4", 220_000L, longArrayOf(34_000L), "portrait-mobile"),
                Fixture("real_aviator/bigwin.mp4", 48_000L, longArrayOf(24_500L), "landscape-browser")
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
        val loaded = ArrayList<Fixture>(manifest.length())
        for (index in 0 until manifest.length()) {
            val row = manifest.getJSONObject(index)
            val clipFile = File(bundleRoot, row.getString("clip"))
            assertTrue("Missing round clip in 55-round pack: ${clipFile.name}", clipFile.isFile)
            val label = "${row.getString("video_id")}-R${row.getInt("round")} " +
                "${row.getString("outcome_x")}x ${row.getString("multiplier_category")}"
            loaded.add(
                Fixture(
                    asset = clipFile.absolutePath,
                    sourceStartMs = (row.getDouble("source_start_s") * 1_000.0).toLong(),
                    markersMs = longArrayOf(row.getLong("marker_ms")),
                    layout = label
                )
            )
        }
        return loaded
    }

    private fun copyAsset(context: Context, asset: String, destinationDir: File): File {
        val directFile = File(asset)
        if (directFile.isAbsolute && directFile.isFile) return directFile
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
