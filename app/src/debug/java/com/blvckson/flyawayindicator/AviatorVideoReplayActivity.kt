package com.blvckson.flyawayindicator

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.Surface
import android.view.TextureView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.abs

/**
 * Debug-only real-recording replay harness.
 *
 * The selected recording is rendered on the device display while the existing
 * MediaProjection service observes it through its normal ImageReader/OCR/vision
 * pipeline. The user marks each visible FLEW AWAY frame; RED events are timestamped
 * against the playback timeline using the service's captured-frame monotonic time.
 * No production prediction thresholds or scoring code are changed here.
 */
class AviatorVideoReplayActivity : Activity() {
    companion object {
        private const val PICK_VIDEO = 7101
        private const val CREATE_REPORT = 7102
        private const val RED_STATUS = "PRE-FLY-AWAY DETECTED"

        const val EXTRA_TEST_VIDEO_PATH = "real_video_test_path"
        const val EXTRA_TEST_REPORT_PATH = "real_video_test_report_path"
        const val EXTRA_TEST_FLYAWAY_POSITIONS_MS = "real_video_test_flyaway_positions_ms"
        const val ACTION_TEST_REPLAY_EVENT = "com.blvckson.flyawayindicator.REAL_VIDEO_REPLAY_EVENT"
        const val EXTRA_TEST_REPLAY_STATE = "real_video_replay_state"
        const val EXTRA_TEST_REPLAY_NAME = "real_video_replay_name"
        const val EXTRA_TEST_REPLAY_DETAIL = "real_video_replay_detail"
        const val EXTRA_TEST_REPLAY_DURATION_MS = "real_video_replay_duration_ms"
    }

    private data class PlaybackAnchor(val elapsedMs: Long, val videoMs: Long)
    private data class RoundResult(
        val index: Int,
        val endMs: Long,
        val redMs: Long?,
        val extraReds: Int
    )
    private data class VisualSample(
        val videoMs: Long,
        val roundElapsedMs: Long,
        val phase: String,
        val visualLive: Boolean,
        val planePresent: Boolean,
        val planeX: Double,
        val planeY: Double,
        val aircraftBehaviour: Double,
        val movement: Double,
        val trend: Double,
        val central: Double,
        val multiplierAppearance: Double,
        val multiplierValue: Double,
        val multiplierDelta: Double,
        val multiplierGrowthPerSecond: Double,
        val multiplierGrowthAcceleration: Double,
        val multiplierReanchored: Boolean,
        val graphRedCoverage: Double,
        val graphRedExtent: Double,
        val graphRedVerticalCenter: Double,
        val blueGlowCoverage: Double,
        val purpleGlowCoverage: Double,
        val brightCoverage: Double,
        val meanLuminance: Double,
        val luminanceSpread: Double,
        val edgeActivity: Double,
        val redCoverageDelta: Double,
        val redExtentDelta: Double,
        val glowCoverageDelta: Double,
        val luminanceDelta: Double,
        val edgeActivityDelta: Double,
        val uiVisualState: String,
        val diagnostic: String
    )

    private lateinit var video: ReplayTextureVideoView
    private lateinit var controls: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var summaryText: TextView
    private lateinit var seekBar: SeekBar
    private val handler = Handler(Looper.getMainLooper())
    private val playbackAnchors = ArrayDeque<PlaybackAnchor>()
    private val redPositions = mutableListOf<Long>()
    private val endPositions = mutableListOf<Long>()
    private val visualSamples = mutableListOf<VisualSample>()
    private var lastVisualVideoMs = Long.MIN_VALUE
    private var videoReady = false
    private var videoStarted = false
    private var redLatched = false
    private var seeking = false
    private var registered = false
    private var recordingName = "aviator-recording.mp4"
    private var pendingCsv = ""
    private var automatedReportPath: String? = null
    private var automatedVisibleFrameReadyAtMs = Long.MAX_VALUE
    private var automatedVisibleFrameReported = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val state = intent?.getStringExtra(ScreenMonitorService.EXTRA_STATUS).orEmpty()
            if (state == RED_STATUS) {
                if (!redLatched && videoStarted) {
                    val eventElapsed = intent?.getLongExtra(
                        ScreenMonitorService.EXTRA_EVENT_ELAPSED_MS, 0L
                    ) ?: 0L
                    val videoPosition = positionAtElapsed(
                        if (eventElapsed > 0L) eventElapsed else SystemClock.elapsedRealtime()
                    )
                    if (videoPosition >= 0L &&
                        (redPositions.isEmpty() ||
                            videoPosition - redPositions.last() >= 180L)
                    ) {
                        redPositions.add(videoPosition)
                        updateSummary("Captured RED at ${formatTime(videoPosition)}")
                    }
                }
                redLatched = true
            } else {
                redLatched = false
            }
        }
    }

    private val debugFrameReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!videoStarted || !videoReady || !video.isPlaying) return
            val source = intent ?: return
            val capturedAt = source.getLongExtra("debugFrameElapsedMs", 0L)
            if (capturedAt <= 0L) return
            val videoPosition = positionAtElapsed(capturedAt)
            if (videoPosition < 0L) return
            if (lastVisualVideoMs != Long.MIN_VALUE &&
                abs(videoPosition - lastVisualVideoMs) < 150L
            ) return
            lastVisualVideoMs = videoPosition
            visualSamples.add(
                VisualSample(
                    videoMs = videoPosition,
                    roundElapsedMs = source.getLongExtra("roundElapsedMs", 0L),
                    phase = source.getStringExtra("phase").orEmpty(),
                    visualLive = source.getBooleanExtra("visualLive", false),
                    planePresent = source.getBooleanExtra("planePresent", false),
                    planeX = source.getFloatExtra("planeXNorm", Float.NaN).toDouble(),
                    planeY = source.getFloatExtra("planeYNorm", Float.NaN).toDouble(),
                    aircraftBehaviour = source.getDoubleExtra("aircraftBehaviour", 0.0),
                    movement = source.getDoubleExtra("movement", 0.0),
                    trend = source.getDoubleExtra("trend", 0.0),
                    central = source.getDoubleExtra("central", 0.0),
                    multiplierAppearance = source.getDoubleExtra("multiplierSignal", 0.0),
                    multiplierValue = source.getDoubleExtra("multiplierValue", Double.NaN),
                    multiplierDelta = source.getDoubleExtra("multiplierDelta", 0.0),
                    multiplierGrowthPerSecond = source.getDoubleExtra("multiplierGrowthPerSecond", 0.0),
                    multiplierGrowthAcceleration = source.getDoubleExtra("multiplierGrowthAcceleration", 0.0),
                    multiplierReanchored = source.getBooleanExtra("multiplierReanchored", false),
                    graphRedCoverage = source.getDoubleExtra("graphRedCoverage", 0.0),
                    graphRedExtent = source.getDoubleExtra("graphRedExtent", 0.0),
                    graphRedVerticalCenter = source.getDoubleExtra("graphRedVerticalCenter", 0.0),
                    blueGlowCoverage = source.getDoubleExtra("blueGlowCoverage", 0.0),
                    purpleGlowCoverage = source.getDoubleExtra("purpleGlowCoverage", 0.0),
                    brightCoverage = source.getDoubleExtra("brightCoverage", 0.0),
                    meanLuminance = source.getDoubleExtra("meanLuminance", 0.0),
                    luminanceSpread = source.getDoubleExtra("luminanceSpread", 0.0),
                    edgeActivity = source.getDoubleExtra("edgeActivity", 0.0),
                    redCoverageDelta = source.getDoubleExtra("redCoverageDelta", 0.0),
                    redExtentDelta = source.getDoubleExtra("redExtentDelta", 0.0),
                    glowCoverageDelta = source.getDoubleExtra("glowCoverageDelta", 0.0),
                    luminanceDelta = source.getDoubleExtra("luminanceDelta", 0.0),
                    edgeActivityDelta = source.getDoubleExtra("edgeActivityDelta", 0.0),
                    uiVisualState = source.getStringExtra("uiVisualState").orEmpty(),
                    diagnostic = listOf(
                        "textVerified=${source.getBooleanExtra("textVerified", false)}",
                        "gameControls=${source.getBooleanExtra("gameControlsPresent", false)}",
                        "cashOut=${source.getBooleanExtra("cashOutPresent", false)}",
                        "multiplierPresent=${source.getBooleanExtra("multiplierPresent", false)}",
                        "aviatorLabel=${source.getBooleanExtra("aviatorLabelPresent", false)}",
                        "endConfirmed=${source.getBooleanExtra("endConfirmed", false)}",
                        "detectorLive=${source.getBooleanExtra("detectorLive", false)}",
                        "visualLive=${source.getBooleanExtra("visualLive", false)}",
                        "liveCandidate=${source.getBooleanExtra("liveCandidate", false)}",
                        "liveStableHits=${source.getIntExtra("liveStableHits", 0)}",
                        "liveMissHits=${source.getIntExtra("liveMissHits", 0)}",
                        "liveConfidence=${source.getDoubleExtra("liveConfidence", 0.0)}",
                        "identityConfirmed=${source.getBooleanExtra("identityConfirmed", false)}",
                        "ocrLiveCandidate=${source.getBooleanExtra("ocrLiveCandidate", false)}",
                        "visualMultiplierCandidate=${source.getBooleanExtra("visualMultiplierCandidate", false)}",
                        "visualMultiplierConfirmed=${source.getBooleanExtra("visualMultiplierConfirmed", false)}",
                        "movingAircraftLiveCandidate=${source.getBooleanExtra("movingAircraftLiveCandidate", false)}",
                        "roundArmSource=${source.getStringExtra("roundArmSource").orEmpty()}",
                        "planeScore=${source.getDoubleExtra("planeScore", 0.0)}",
                        "sceneScore=${source.getDoubleExtra("sceneScore", 0.0)}",
                        "multiplierVisualScore=${source.getDoubleExtra("multiplierVisualScore", 0.0)}",
                        "multiplierSamples=${source.getIntExtra("multiplierSamples", 0)}",
                        "roundActive=${source.getBooleanExtra("roundActive", false)}",
                        "monitoringActive=${source.getBooleanExtra("monitoringActive", false)}",
                        "monitoringActivationCount=${source.getIntExtra("monitoringActivationCount", 0)}",
                        "roundStartNotificationCount=${source.getIntExtra("roundStartNotificationCount", 0)}",
                        "roundEndNotificationCount=${source.getIntExtra("roundEndNotificationCount", 0)}",
                        "roundStartGeneration=${source.getLongExtra("roundStartGeneration", 0L)}",
                        "roundEndGeneration=${source.getLongExtra("roundEndGeneration", 0L)}",
                        "indicatorFrames=${source.getIntExtra("indicatorFrames", 0)}",
                        "baselineSamples=${source.getIntExtra("baselineSamples", 0)}",
                        "flightProgress=${source.getDoubleExtra("flightProgress", 0.0)}",
                        "baselineScore=${source.getDoubleExtra("baselineScore", 0.0)}",
                        "candidate=${source.getDoubleExtra("candidate", 0.0)}",
                        "independentSignals=${source.getIntExtra("independentSignals", 0)}",
                        "rawPreEvidence=${source.getBooleanExtra("preEvidence", false)}",
                        "warningLatched=${source.getBooleanExtra("warningLatched", false)}",
                        "strongVisualSurge=${source.getBooleanExtra("strongVisualSurge", false)}",
                        "lateFlightMultiSignal=${source.getBooleanExtra("lateFlightMultiSignal", false)}",
                        "strongShortRoundSignal=${source.getBooleanExtra("strongShortRoundSignal", false)}",
                        "fastShortRoundSignal=${source.getBooleanExtra("fastShortRoundSignal", false)}",
                        "immediateFastShortRoundSignal=${source.getBooleanExtra("immediateFastShortRoundSignal", false)}",
                        "terminalMotionSurge=${source.getBooleanExtra("terminalMotionSurge", false)}",
                        "lateFlightRegion=${source.getBooleanExtra("lateFlightRegion", false)}",
                        "upRightEvidence=${source.getBooleanExtra("upRightEvidence", false)}",
                        "baselineReady=${source.getBooleanExtra("baselineReady", false)}",
                        "aboveRoundBaseline=${source.getBooleanExtra("aboveRoundBaseline", false)}",
                        "evidenceCount=${source.getIntExtra("evidenceCount", 0)}",
                        "pairedEvidence=${source.getBooleanExtra("pairedEvidence", false)}",
                        "gateRoundElapsedMs=${source.getLongExtra("gateRoundElapsedMs", 0L)}",
                        "preHold=${source.getIntExtra("preHold", 0)}",
                        "reacquisitionSkip=${source.getBooleanExtra("reacquisitionSkip", false)}",
                        "warningScoringActive=${source.getBooleanExtra("warningScoringActive", false)}",
                        "warningPathReady=${source.getBooleanExtra("warningPathReady", false)}",
                        "ultraShortPathReady=${source.getBooleanExtra("ultraShortPathReady", false)}",
                        "fastShortPathReady=${source.getBooleanExtra("fastShortPathReady", false)}",
                        "normalPathReady=${source.getBooleanExtra("normalPathReady", false)}",
                        "longPathReady=${source.getBooleanExtra("longPathReady", false)}",
                        "trendCheck=${source.getBooleanExtra("trendCheck", false)}",
                        "trendHistorySamples=${source.getIntExtra("trendHistorySamples", 0)}",
                        "trendHistorySpanMs=${source.getLongExtra("trendHistorySpanMs", 0L)}",
                        "baselineRiseCheck=${source.getBooleanExtra("baselineRiseCheck", false)}",
                        "candidateScoreCheck=${source.getBooleanExtra("candidateScoreCheck", false)}",
                        "smoothedScoreCheck=${source.getBooleanExtra("smoothedScoreCheck", false)}",
                        "corroborationCheck=${source.getBooleanExtra("corroborationCheck", false)}",
                        "sustainedCheck=${source.getBooleanExtra("sustainedCheck", false)}",
                        "requiredConfirmations=${source.getIntExtra("requiredConfirmations", 0)}",
                        "smoothedPreScore=${source.getDoubleExtra("smoothedPreScore", 0.0)}",
                        "baselineRise=${source.getDoubleExtra("baselineRise", 0.0)}",
                        "captureFrames=${source.getLongExtra("captureFrames", 0L)}",
                        "processedFrames=${source.getLongExtra("processedFrames", 0L)}",
                        "queueReplacements=${source.getLongExtra("queueReplacements", 0L)}",
                        "captureFrameErrors=${source.getLongExtra("captureFrameErrors", 0L)}",
                        "processingFrameErrors=${source.getLongExtra("processingFrameErrors", 0L)}",
                        "frameProcessingMs=${source.getLongExtra("frameProcessingMs", 0L)}",
                        "frameQueueDelayMs=${source.getLongExtra("frameQueueDelayMs", 0L)}"
                    ).joinToString(";")
                )
            )
            if (visualSamples.size % 20 == 0) {
                updateSummary("Captured ${visualSamples.size} visual samples.")
            }
        }
    }

    private val playbackTicker = object : Runnable {
        override fun run() {
            if (!videoReady) return
            if (video.isPlaying) {
                val now = SystemClock.elapsedRealtime()
                playbackAnchors.addLast(PlaybackAnchor(now, video.currentPosition.toLong()))
                while (playbackAnchors.size > 1 &&
                    playbackAnchors.peekFirst().elapsedMs < now - 10_000L
                ) {
                    playbackAnchors.removeFirst()
                }
                updateSeekBar()
                handler.postDelayed(this, 50L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
        buildInterface()
        hideIndicatorOverlayForCleanReplay()
        statusText.text =
            "Start the monitor first. Select a recording, then play it at normal speed."

        // Instrumentation-only entry point: the video is still rendered in this
        // Activity and observed by the normal MediaProjection/ImageReader pipeline.
        val automatedVideoPath = intent?.getStringExtra(EXTRA_TEST_VIDEO_PATH)
        if (!automatedVideoPath.isNullOrBlank()) {
            val testVideo = java.io.File(automatedVideoPath)
            automatedReportPath = intent.getStringExtra(EXTRA_TEST_REPORT_PATH)
            // The status/control panel contains words such as FLEW AWAY. Hide it
            // before the capture service can mistake test UI for game evidence.
            if (!automatedReportPath.isNullOrBlank()) {
                controls.visibility = View.GONE
                statusText.text = ""
                summaryText.text = ""
            }
            recordingName = testVideo.name
            redPositions.clear()
            visualSamples.clear()
            endPositions.clear()
            intent.getLongArrayExtra(EXTRA_TEST_FLYAWAY_POSITIONS_MS)
                ?.forEach { endPositions.add(it.coerceAtLeast(0L)) }
            // MediaPlayer.onPrepared only means the decoder is ready; it does not
            // mean a video frame has reached the TextureView. Wait for a real
            // rendered frame near the independently annotated round-end region.
            automatedVisibleFrameReadyAtMs =
                ((endPositions.minOrNull() ?: 1_500L) - 800L).coerceAtLeast(500L)
            automatedVisibleFrameReported = false
            lastVisualVideoMs = Long.MIN_VALUE
            playbackAnchors.clear()
            if (testVideo.isFile && testVideo.length() > 0L) {
                if (automatedReportPath.isNullOrBlank()) {
                    statusText.text = "Loading real recording ${testVideo.name}…"
                }
                video.setVideoPath(testVideo.absolutePath)
            } else {
                val message = "Real-video fixture is missing or empty: ${testVideo.absolutePath}"
                statusText.text = message
                publishAutomatedReplayEvent("ERROR", message)
            }
        }
    }

    private fun buildInterface() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        video = ReplayTextureVideoView(this)
        video.setOnClickListener { toggleControls() }
        root.addView(
            video,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(7), dp(8), dp(7))
            setBackgroundColor(Color.argb(225, 12, 18, 28))
            isClickable = true
        }

        statusText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(dp(3), dp(2), dp(3), dp(4))
        }
        summaryText = TextView(this).apply {
            setTextColor(Color.rgb(170, 220, 255))
            textSize = 11f
            setPadding(dp(3), dp(2), dp(3), dp(4))
        }
        seekBar = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && videoReady && video.duration > 0) {
                        video.seekTo((video.duration.toLong() * progress / 1000L).toInt())
                    }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) { seeking = true }
                override fun onStopTrackingTouch(bar: SeekBar?) { seeking = false }
            })
        }

        controls.addView(statusText)
        controls.addView(summaryText)
        controls.addView(seekBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(34)
        ))
        controls.addView(buttonRow(
            makeButton("OPEN VIDEO") { openVideoPicker() },
            makeButton("PLAY / PAUSE") { togglePlayback() }
        ))
        controls.addView(buttonRow(
            makeButton("MARK FLY-AWAY") { markFlyAway() },
            makeButton("EXPORT CSV") { exportReport() }
        ))
        root.addView(
            controls,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )
        setContentView(root)

        video.setOnPreparedListener { player: MediaPlayer ->
            player.isLooping = false
            player.setVolume(1f, 1f)
            videoReady = true
            videoStarted = false
            redLatched = false
            playbackAnchors.clear()
            val automated = !automatedReportPath.isNullOrBlank()
            if (automated) {
                // Android 8.1 shows an immersive-mode hint when this Activity first
                // takes over the screen. Keep playback paused with all test controls
                // hidden until the hint has disappeared, so OCR sees only game frames.
                controls.visibility = View.GONE
                statusText.text = ""
                summaryText.text = ""
                handler.postDelayed({
                    if (isFinishing || isDestroyed || !videoReady) return@postDelayed
                    playbackAnchors.clear()
                    videoStarted = true
                    video.start()
                    handler.removeCallbacks(playbackTicker)
                    handler.post(playbackTicker)
                    publishAutomatedReplayEvent("STARTED", "durationMs=${video.duration}", video.duration.toLong())
                }, 3_500L)
            } else {
                videoStarted = true
                video.start()
                statusText.text =
                    "$recordingName · normal-speed replay · pause on FLEW AWAY, then mark it."
                updateSummary(null)
                handler.removeCallbacks(playbackTicker)
                handler.post(playbackTicker)
                scheduleHideControls()
            }
        }
        video.setOnCompletionListener {
            handler.removeCallbacks(playbackTicker)
            statusText.text = "Playback finished. Export the timing report."
            val reportPath = automatedReportPath
            if (!reportPath.isNullOrBlank()) {
                try {
                    val report = java.io.File(reportPath)
                    report.parentFile?.mkdirs()
                    report.writeText(buildCsv())
                    publishAutomatedReplayEvent(
                        "COMPLETED",
                        "report=${report.absolutePath}; redEvents=${redPositions.size}; " +
                            "flyawayMarkers=${endPositions.size}; visualSamples=${visualSamples.size}",
                        video.duration.toLong()
                    )
                } catch (failure: Throwable) {
                    publishAutomatedReplayEvent(
                        "ERROR",
                        "Could not write automated replay report: ${failure.javaClass.simpleName}: ${failure.message}"
                    )
                }
            } else {
                publishAutomatedReplayEvent("COMPLETED", "Playback finished without an automated report path.")
            }
            showControls()
        }
        video.setOnErrorListener { _, what, extra ->
            val message = "Video playback error ($what/$extra). Try another MP4."
            statusText.text = message
            publishAutomatedReplayEvent("ERROR", message)
            showControls()
            true
        }
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            setOnClickListener {
                action()
                if (video.isPlaying) scheduleHideControls()
            }
        }

    private fun buttonRow(left: Button, right: Button): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(left, LinearLayout.LayoutParams(0, dp(46), 1f))
            addView(right, LinearLayout.LayoutParams(0, dp(46), 1f))
        }

    private fun openVideoPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        startActivityForResult(intent, PICK_VIDEO)
    }

    private fun togglePlayback() {
        if (!videoReady) {
            statusText.text = "Select an MP4 recording first."
            showControls()
            return
        }
        if (video.isPlaying) {
            video.pause()
            handler.removeCallbacks(playbackTicker)
            statusText.text = "Paused at ${formatTime(video.currentPosition.toLong())}."
            showControls()
        } else {
            video.start()
            handler.removeCallbacks(playbackTicker)
            handler.post(playbackTicker)
            statusText.text = "Playing at normal speed."
            scheduleHideControls()
        }
    }

    private fun markFlyAway() {
        if (!videoReady) {
            statusText.text = "Select and play a recording first."
            return
        }
        val position = video.currentPosition.toLong()
        if (endPositions.isNotEmpty() &&
            kotlin.math.abs(position - endPositions.last()) < 180L
        ) {
            statusText.text = "That fly-away frame is already marked."
            return
        }
        endPositions.add(position)
        statusText.text = "Marked fly-away at ${formatTime(position)}."
        updateSummary(null)
        showControls()
    }

    private fun positionAtElapsed(targetElapsedMs: Long): Long {
        val samples = playbackAnchors.toList()
        val before = samples.lastOrNull { it.elapsedMs <= targetElapsedMs }
        val after = samples.firstOrNull { it.elapsedMs >= targetElapsedMs }
        if (before != null && after != null) {
            val span = after.elapsedMs - before.elapsedMs
            if (span <= 0L) return before.videoMs
            val fraction = (targetElapsedMs - before.elapsedMs).toDouble() / span
            return (before.videoMs +
                ((after.videoMs - before.videoMs) * fraction).toLong()).coerceAtLeast(0L)
        }
        val now = SystemClock.elapsedRealtime()
        if (before != null && video.isPlaying) {
            return (before.videoMs + (targetElapsedMs - before.elapsedMs)).coerceAtLeast(0L)
        }
        if (after != null && video.isPlaying) {
            return (after.videoMs - (after.elapsedMs - targetElapsedMs)).coerceAtLeast(0L)
        }
        if (videoReady && video.isPlaying) {
            return (video.currentPosition.toLong() - (now - targetElapsedMs)).coerceAtLeast(0L)
        }
        return if (videoReady) video.currentPosition.toLong() else -1L
    }

    private fun updateSeekBar() {
        if (!videoReady || seeking || video.duration <= 0) return
        seekBar.progress = (
            video.currentPosition.toLong() * 1000L / video.duration.toLong()
            ).toInt().coerceIn(0, 1000)
    }

    private fun calculateResults(): List<RoundResult> {
        val reds = redPositions.sorted()
        val ends = endPositions.sorted()
        val used = mutableSetOf<Int>()
        var previousEnd = -1L
        return ends.mapIndexed { index, end ->
            val candidates = reds.withIndex().filter {
                it.index !in used && it.value > previousEnd && it.value <= end
            }
            val selected = candidates.firstOrNull()
            if (selected != null) used.add(selected.index)
            previousEnd = end
            RoundResult(
                index = index + 1,
                endMs = end,
                redMs = selected?.value,
                extraReds = (candidates.size - if (selected == null) 0 else 1).coerceAtLeast(0)
            )
        }
    }

    private fun updateSummary(message: String?) {
        if (message != null) statusText.text = message
        val results = calculateResults()
        val covered = results.count { it.redMs != null }
        val missed = results.size - covered
        val extras = results.sumOf { it.extraReds }
        val leads = results.mapNotNull { row ->
            row.redMs?.let { row.endMs - it }
        }
        val medianLead = if (leads.isEmpty()) null else leads.sorted()[leads.size / 2]
        summaryText.text = String.format(
            Locale.US,
            "Ends marked: %d · RED before end: %d · missed: %d · extra RED: %d · visual samples: %d%s",
            results.size, covered, missed, extras, visualSamples.size,
            medianLead?.let { " · median lead: ${it}ms" } ?: ""
        )
    }

    private fun exportReport() {
        if (endPositions.isEmpty() && redPositions.isEmpty() && visualSamples.isEmpty()) {
            statusText.text = "No RED events, fly-away marks or visual samples to export yet."
            showControls()
            return
        }
        pendingCsv = buildCsv()
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/csv"
            putExtra(Intent.EXTRA_TITLE, "aviator-replay-timing.csv")
        }
        startActivityForResult(intent, CREATE_REPORT)
    }

    private fun buildCsv(): String {
        val out = StringBuilder()
        out.append("recording,round,flyaway_ms,red_ms,warning_lead_ms,result,extra_reds\n")
        for (row in calculateResults()) {
            val lead = row.redMs?.let { row.endMs - it }
            out.append(csv(recordingName)).append(',')
                .append(row.index).append(',')
                .append(row.endMs).append(',')
                .append(row.redMs ?: "").append(',')
                .append(lead ?: "").append(',')
                .append(if (row.redMs == null) "MISSED" else "RED_BEFORE_END").append(',')
                .append(row.extraReds).append('\n')
        }
        out.append("\nraw_event,event,position_ms\n")
        redPositions.sorted().forEachIndexed { index, value ->
            out.append(index + 1).append(",RED,").append(value).append('\n')
        }
        endPositions.sorted().forEachIndexed { index, value ->
            out.append(index + 1).append(",FLYAWAY,").append(value).append('\n')
        }
        out.append("\nvisual_sample,recording,video_ms,round_elapsed_ms,phase,visual_live," +
            "plane_present,plane_x_norm,plane_y_norm,aircraft_behaviour,movement,trend,central," +
            "multiplier_appearance,multiplier_value,multiplier_delta,multiplier_growth_per_sec," +
            "multiplier_growth_acceleration,multiplier_reanchored,graph_red_coverage,graph_red_extent," +
            "graph_red_vertical_center," +
            "blue_glow_coverage,purple_glow_coverage,bright_coverage,mean_luminance," +
            "luminance_spread,edge_activity,red_coverage_delta,red_extent_delta," +
            "glow_coverage_delta,luminance_delta,edge_activity_delta,ui_visual_state,diagnostic\n")
        visualSamples.sortedBy { it.videoMs }.forEach { sample ->
            out.append("SAMPLE,").append(csv(recordingName)).append(',')
                .append(sample.videoMs).append(',').append(sample.roundElapsedMs).append(',')
                .append(csv(sample.phase)).append(',').append(sample.visualLive).append(',')
                .append(sample.planePresent).append(',')
                .append(if (sample.planeX.isFinite()) decimal(sample.planeX) else "").append(',')
                .append(if (sample.planeY.isFinite()) decimal(sample.planeY) else "").append(',')
                .append(decimal(sample.aircraftBehaviour)).append(',')
                .append(decimal(sample.movement)).append(',')
                .append(decimal(sample.trend)).append(',')
                .append(decimal(sample.central)).append(',')
                .append(decimal(sample.multiplierAppearance)).append(',')
                .append(if (sample.multiplierValue.isFinite()) decimal(sample.multiplierValue) else "").append(',')
                .append(decimal(sample.multiplierDelta)).append(',')
                .append(decimal(sample.multiplierGrowthPerSecond)).append(',')
                .append(decimal(sample.multiplierGrowthAcceleration)).append(',')
                .append(sample.multiplierReanchored).append(',')
                .append(decimal(sample.graphRedCoverage)).append(',')
                .append(decimal(sample.graphRedExtent)).append(',')
                .append(decimal(sample.graphRedVerticalCenter)).append(',')
                .append(decimal(sample.blueGlowCoverage)).append(',')
                .append(decimal(sample.purpleGlowCoverage)).append(',')
                .append(decimal(sample.brightCoverage)).append(',')
                .append(decimal(sample.meanLuminance)).append(',')
                .append(decimal(sample.luminanceSpread)).append(',')
                .append(decimal(sample.edgeActivity)).append(',')
                .append(decimal(sample.redCoverageDelta)).append(',')
                .append(decimal(sample.redExtentDelta)).append(',')
                .append(decimal(sample.glowCoverageDelta)).append(',')
                .append(decimal(sample.luminanceDelta)).append(',')
                .append(decimal(sample.edgeActivityDelta)).append(',')
                .append(csv(sample.uiVisualState)).append(',')
                .append(csv(sample.diagnostic)).append('\n')
        }
        return out.toString()
    }

    private fun csv(value: String): String =
        "\"" + value.replace("\"", "\"\"") + "\""

    private fun decimal(value: Double): String =
        String.format(Locale.US, "%.5f", value)

    private fun showControls() {
        controls.visibility = View.VISIBLE
        handler.removeCallbacks(hideControls)
    }

    private fun hideControls() {
        if (videoReady && video.isPlaying) controls.visibility = View.GONE
    }

    private fun toggleControls() {
        if (controls.visibility == View.VISIBLE) hideControls() else {
            showControls()
            scheduleHideControls()
        }
    }

    private val hideControls = Runnable { hideControls() }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControls)
        handler.postDelayed(hideControls, 3_000L)
    }

    private fun hideIndicatorOverlayForCleanReplay() {
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        startService(
            Intent(this, ScreenMonitorService::class.java)
                .setAction(ScreenMonitorService.ACTION_DEBUG_HIDE_OVERLAY)
        )
    }

    private fun restoreIndicatorOverlay() {
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        startService(
            Intent(this, ScreenMonitorService::class.java)
                .setAction(ScreenMonitorService.ACTION_SHOW_OVERLAY)
        )
    }

    internal fun onAutomatedReplayTextureFrameRendered(positionMs: Long) {
        if (automatedReportPath.isNullOrBlank() ||
            automatedVisibleFrameReported ||
            !videoStarted ||
            positionMs < automatedVisibleFrameReadyAtMs
        ) return
        automatedVisibleFrameReported = true
        publishAutomatedReplayEvent(
            "FRAME_READY",
            "Decoded TextureView frame rendered at ${positionMs}ms; target=${automatedVisibleFrameReadyAtMs}ms",
            positionMs
        )
    }

    private fun publishAutomatedReplayEvent(
        state: String,
        detail: String,
        durationMs: Long = 0L
    ) {
        sendBroadcast(
            Intent(ACTION_TEST_REPLAY_EVENT)
                .setPackage(packageName)
                .putExtra(EXTRA_TEST_REPLAY_STATE, state)
                .putExtra(EXTRA_TEST_REPLAY_NAME, recordingName)
                .putExtra(EXTRA_TEST_REPLAY_DETAIL, detail)
                .putExtra(EXTRA_TEST_REPLAY_DURATION_MS, durationMs)
        )
    }

    private fun formatTime(milliseconds: Long): String {
        val total = milliseconds.coerceAtLeast(0L)
        val minutes = total / 60_000L
        val seconds = (total % 60_000L) / 1_000L
        val millis = total % 1_000L
        return String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onResume() {
        super.onResume()
        if (!registered) {
            registerReceiver(statusReceiver, IntentFilter(ScreenMonitorService.ACTION_STATUS))
            registerReceiver(debugFrameReceiver, IntentFilter(ScreenMonitorService.ACTION_DEBUG_FRAME))
            registered = true
        }
        hideIndicatorOverlayForCleanReplay()
    }

    override fun onPause() {
        if (registered) {
            try { unregisterReceiver(statusReceiver) } catch (_: Exception) {}
            try { unregisterReceiver(debugFrameReceiver) } catch (_: Exception) {}
            registered = false
        }
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(playbackTicker)
        handler.removeCallbacks(hideControls)
        restoreIndicatorOverlay()
        video.release()
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        when (requestCode) {
            PICK_VIDEO -> {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {}
                recordingName = queryDisplayName(uri) ?: "aviator-recording.mp4"
                videoReady = false
                videoStarted = false
                redLatched = false
                redPositions.clear()
                endPositions.clear()
                visualSamples.clear()
                lastVisualVideoMs = Long.MIN_VALUE
                playbackAnchors.clear()
                updateSummary(null)
                statusText.text = "Loading $recordingName…"
                video.setVideoURI(uri)
            }
            CREATE_REPORT -> {
                try {
                    contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(pendingCsv)
                    }
                    statusText.text = "Timing and visual-observation report exported."
                } catch (failure: Exception) {
                    statusText.text = "Could not export report: ${failure.javaClass.simpleName}"
                }
                showControls()
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) cursor.getString(column) else null
            } else null
        } catch (_: Exception) {
            null
        } finally {
            cursor?.close()
        }
    }
}


/**
 * Test-only player backed by TextureView rather than VideoView/SurfaceView.
 * TextureView participates in normal app composition, so MediaProjection can
 * observe the same real recorded frames that are visible in the replay activity.
 */
private class ReplayTextureVideoView(context: Context) : TextureView(context),
    TextureView.SurfaceTextureListener {

    private var sourcePath: String? = null
    private var sourceUri: Uri? = null
    private var mediaPlayer: MediaPlayer? = null
    private var outputSurface: Surface? = null
    private var preparedListener: MediaPlayer.OnPreparedListener? = null
    private var completionListener: MediaPlayer.OnCompletionListener? = null
    private var errorListener: MediaPlayer.OnErrorListener? = null

    val isPlaying: Boolean
        get() = try { mediaPlayer?.isPlaying == true } catch (_: IllegalStateException) { false }

    val currentPosition: Int
        get() = try { mediaPlayer?.currentPosition ?: 0 } catch (_: IllegalStateException) { 0 }

    val duration: Int
        get() = try { mediaPlayer?.duration ?: 0 } catch (_: IllegalStateException) { 0 }

    init {
        surfaceTextureListener = this
        keepScreenOn = true
        // Aspect-fit transforms can leave letterbox areas; preserve the Activity's
        // black background rather than forcing opaque texture coverage.
        isOpaque = false
    }

    fun setOnPreparedListener(listener: MediaPlayer.OnPreparedListener) {
        preparedListener = listener
    }

    fun setOnCompletionListener(listener: MediaPlayer.OnCompletionListener) {
        completionListener = listener
    }

    fun setOnErrorListener(listener: MediaPlayer.OnErrorListener) {
        errorListener = listener
    }

    fun setVideoPath(path: String) {
        releasePlayer()
        sourcePath = path
        sourceUri = null
        prepareWhenSurfaceReady()
    }

    fun setVideoURI(uri: Uri) {
        releasePlayer()
        sourcePath = null
        sourceUri = uri
        prepareWhenSurfaceReady()
    }

    fun start() {
        try { mediaPlayer?.start() } catch (_: IllegalStateException) {}
    }

    fun pause() {
        try { if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause() } catch (_: IllegalStateException) {}
    }

    fun seekTo(positionMs: Int) {
        try { mediaPlayer?.seekTo(positionMs.coerceAtLeast(0)) } catch (_: IllegalStateException) {}
    }

    fun release() {
        sourcePath = null
        sourceUri = null
        releasePlayer()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        prepareWhenSurfaceReady()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        fitVideoToView()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        releasePlayer()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        val player = mediaPlayer ?: return
        val positionMs = try {
            player.currentPosition.toLong()
        } catch (_: IllegalStateException) {
            return
        }
        (context as? AviatorVideoReplayActivity)
            ?.onAutomatedReplayTextureFrameRendered(positionMs)
    }

    private fun prepareWhenSurfaceReady() {
        if (!isAvailable || mediaPlayer != null) return
        if (sourcePath.isNullOrBlank() && sourceUri == null) return
        val texture = surfaceTexture ?: return

        val player = MediaPlayer()
        mediaPlayer = player
        try {
            val surface = Surface(texture)
            outputSurface = surface
            player.setSurface(surface)
            player.setOnPreparedListener { prepared ->
                fitVideoToView()
                preparedListener?.onPrepared(prepared)
            }
            player.setOnCompletionListener { completed ->
                completionListener?.onCompletion(completed)
            }
            player.setOnErrorListener { failed, what, extra ->
                errorListener?.onError(failed, what, extra) ?: false
            }
            val path = sourcePath
            if (!path.isNullOrBlank()) {
                player.setDataSource(path)
            } else {
                player.setDataSource(context, sourceUri!!)
            }
            player.prepareAsync()
        } catch (failure: Exception) {
            releasePlayer()
            val handled = errorListener?.onError(
                player, MediaPlayer.MEDIA_ERROR_UNKNOWN, 0
            ) ?: false
            if (!handled) {
                android.util.Log.e("REAL_AVIATOR_PLAYER", "TextureView player setup failed", failure)
            }
        }
    }

    private fun fitVideoToView() {
        val player = mediaPlayer ?: return
        val videoWidth = player.videoWidth
        val videoHeight = player.videoHeight
        val viewWidth = width
        val viewHeight = height
        if (videoWidth <= 0 || videoHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return

        // TextureView's transform is in view-local coordinates, not raw video
        // pixel coordinates. The old setRectToRect(videoPixels, viewPixels)
        // applied the full screen scale again (roughly 15x on the API-27
        // emulator), zooming/cropping the replay. The texture already fills the
        // view, so correct only the aspect-ratio distortion and center the frame.
        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
        val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val matrix = Matrix()
        when {
            viewAspect > videoAspect -> {
                matrix.setScale(videoAspect / viewAspect, 1f, viewWidth / 2f, viewHeight / 2f)
            }
            viewAspect < videoAspect -> {
                matrix.setScale(1f, viewAspect / videoAspect, viewWidth / 2f, viewHeight / 2f)
            }
        }
        setTransform(matrix)
    }

    private fun releasePlayer() {
        val player = mediaPlayer
        mediaPlayer = null
        try { player?.setOnPreparedListener(null) } catch (_: Throwable) {}
        try { player?.setOnCompletionListener(null) } catch (_: Throwable) {}
        try { player?.setOnErrorListener(null) } catch (_: Throwable) {}
        try { player?.release() } catch (_: Throwable) {}
        try { outputSurface?.release() } catch (_: Throwable) {}
        outputSurface = null
    }
}
