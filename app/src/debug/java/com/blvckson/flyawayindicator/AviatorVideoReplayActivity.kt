package com.blvckson.flyawayindicator

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.graphics.Color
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
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.VideoView
import java.io.BufferedOutputStream
import java.io.File
import java.util.zip.ZipInputStream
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
        private const val PICK_VIDEO_PACK = 7103
        private const val MAX_VIDEO_PACK_BYTES = 250L * 1024L * 1024L
        private const val RED_STATUS = "PRE-FLY-AWAY DETECTED"
    }

    private data class PlaybackAnchor(val elapsedMs: Long, val videoMs: Long)
    private data class ClipInput(val uri: Uri, val displayName: String)
    private data class ClipReport(
        val clipIndex: Int,
        val recordingName: String,
        val redPositions: List<Long>,
        val endPositions: List<Long>,
        val visualSamples: List<VisualSample>
    )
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
        val uiVisualState: String
    )

    private lateinit var video: VideoView
    private lateinit var controls: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var summaryText: TextView
    private lateinit var seekBar: SeekBar
    private val handler = Handler(Looper.getMainLooper())
    private val playbackAnchors = ArrayDeque<PlaybackAnchor>()
    private val redPositions = mutableListOf<Long>()
    private val endPositions = mutableListOf<Long>()
    private val visualSamples = mutableListOf<VisualSample>()
    private val clipQueue = mutableListOf<ClipInput>()
    private val clipPreferences by lazy {
        getSharedPreferences("real_aviator_video_emulator", MODE_PRIVATE)
    }
    private val completedReports = mutableListOf<ClipReport>()
    private var currentClipIndex = -1
    private var lastVisualVideoMs = Long.MIN_VALUE
    private var videoReady = false
    private var videoStarted = false
    private var redLatched = false
    private var seeking = false
    private var registered = false
    private var recordingName = "aviator-recording.mp4"
    private var pendingCsv = ""

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val state = intent?.getStringExtra(ScreenMonitorService.EXTRA_STATUS).orEmpty()
            if (state == RED_STATUS) {
                if (!seeking && !redLatched && videoStarted) {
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
            if (!videoStarted || !videoReady || !video.isPlaying || seeking) return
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
                    uiVisualState = source.getStringExtra("uiVisualState").orEmpty()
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
            "Real-recording emulator. Import the supplied video pack once; it will be saved for later replays."
        restoreSavedClipQueue()
    }

    private fun buildInterface() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        video = VideoView(this)
        video.setBackgroundColor(Color.BLACK)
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
                override fun onStartTrackingTouch(bar: SeekBar?) {
                    seeking = true
                    handler.removeCallbacks(playbackTicker)
                    playbackAnchors.clear()
                    lastVisualVideoMs = Long.MIN_VALUE
                }
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    seeking = false
                    playbackAnchors.clear()
                    lastVisualVideoMs = Long.MIN_VALUE
                    // Re-anchor after the platform seek completes so warning and
                    // visual-sample timestamps stay aligned with the source video.
                    if (videoReady && video.isPlaying) handler.postDelayed(playbackTicker, 120L)
                }
            })
        }

        controls.addView(statusText)
        controls.addView(summaryText)
        controls.addView(seekBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(34)
        ))
        controls.addView(buttonRow(
            makeButton("IMPORT REAL VIDEO PACK") { openVideoPackPicker() },
            makeButton("REPLAY ALL") { restartAllClips() }
        ))
        controls.addView(buttonRow(
            makeButton("PLAY / PAUSE") { togglePlayback() },
            makeButton("MARK FLY-AWAY") { markFlyAway() }
        ))
        controls.addView(buttonRow(
            makeButton("EXPORT CSV") { exportReport() },
            makeButton("SELECT VIDEOS") { openVideoPicker() }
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
            videoStarted = true
            redLatched = false
            playbackAnchors.clear()
            video.start()
            statusText.text =
                "Recording ${currentClipIndex + 1}/${clipQueue.size}: $recordingName · normal speed · pause on FLEW AWAY, then mark it."
            updateSummary(null)
            handler.removeCallbacks(playbackTicker)
            handler.post(playbackTicker)
            scheduleHideControls()
        }
        video.setOnCompletionListener {
            handler.removeCallbacks(playbackTicker)
            saveCurrentClipReport()
            if (currentClipIndex in 0 until clipQueue.lastIndex) {
                statusText.text = "Finished $recordingName. Loading the next real recording…"
                playClip(currentClipIndex + 1)
            } else {
                videoReady = false
                videoStarted = false
                redLatched = false
                statusText.text = "All ${clipQueue.size} selected real recordings have been replayed. Export the combined timing report."
                updateSummary(null)
                showControls()
            }
        }
        video.setOnErrorListener { _, what, extra ->
            statusText.text = "Video playback error ($what/$extra). Try another MP4."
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

    private fun playClip(index: Int) {
        if (index !in clipQueue.indices) return
        currentClipIndex = index
        val clip = clipQueue[index]
        recordingName = clip.displayName
        videoReady = false
        videoStarted = false
        redLatched = false
        redPositions.clear()
        endPositions.clear()
        visualSamples.clear()
        lastVisualVideoMs = Long.MIN_VALUE
        playbackAnchors.clear()
        handler.removeCallbacks(playbackTicker)
        statusText.text = "Loading real recording ${index + 1}/${clipQueue.size}: $recordingName…"
        updateSummary(null)
        video.setVideoURI(clip.uri)
    }

    private fun snapshotCurrentClip(): ClipReport = ClipReport(
        clipIndex = currentClipIndex,
        recordingName = recordingName,
        redPositions = redPositions.toList(),
        endPositions = endPositions.toList(),
        visualSamples = visualSamples.toList()
    )

    private fun saveCurrentClipReport() {
        if (currentClipIndex !in clipQueue.indices) return
        completedReports.removeAll { it.clipIndex == currentClipIndex }
        completedReports.add(snapshotCurrentClip())
    }

    private fun reportsForExport(): List<ClipReport> {
        val reports = completedReports.toMutableList()
        if (videoStarted && currentClipIndex in clipQueue.indices) {
            reports.removeAll { it.clipIndex == currentClipIndex }
            reports.add(snapshotCurrentClip())
        }
        return reports.sortedBy { it.clipIndex }
    }

    private fun openVideoPackPicker() {
        if (videoReady && video.isPlaying) video.pause()
        handler.removeCallbacks(playbackTicker)
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(intent, PICK_VIDEO_PACK)
    }

    private fun restoreSavedClipQueue() {
        val count = clipPreferences.getInt("clip_count", 0)
        if (count <= 0) return
        val restored = mutableListOf<ClipInput>()
        for (index in 0 until count) {
            val uriText = clipPreferences.getString("clip_uri_$index", null) ?: continue
            val name = clipPreferences.getString("clip_name_$index", "aviator-recording.mp4")
                ?: "aviator-recording.mp4"
            val uri = runCatching { Uri.parse(uriText) }.getOrNull() ?: continue
            val available = when (uri.scheme) {
                "file" -> runCatching { File(uri.path.orEmpty()).let { it.isFile && it.length() > 0L } }
                    .getOrDefault(false)
                else -> runCatching { contentResolver.openInputStream(uri)?.use { true } ?: false }
                    .getOrDefault(false)
            }
            if (available) restored.add(ClipInput(uri, name))
        }
        if (restored.isEmpty()) {
            statusText.text = "Saved video files are no longer available. Import the real-video pack again."
            return
        }
        clipQueue.clear()
        clipQueue.addAll(restored)
        currentClipIndex = 0
        statusText.text = "Restored ${restored.size} saved real recordings. Starting the video emulator…"
        handler.post { playClip(0) }
    }

    private fun saveClipQueue() {
        val previousCount = clipPreferences.getInt("clip_count", 0)
        val editor = clipPreferences.edit().putInt("clip_count", clipQueue.size)
        clipQueue.forEachIndexed { index, clip ->
            editor.putString("clip_uri_$index", clip.uri.toString())
            editor.putString("clip_name_$index", clip.displayName)
        }
        for (index in clipQueue.size until previousCount) {
            editor.remove("clip_uri_$index")
            editor.remove("clip_name_$index")
        }
        editor.apply()
    }

    private fun importVideoPack(uri: Uri) {
        statusText.text = "Importing the three original Aviator recordings…"
        Thread {
            val result = runCatching {
                val targetDirectory = File(filesDir, "real_aviator_videos").apply {
                    if (!exists() && !mkdirs()) error("Could not create the local video folder.")
                }
                targetDirectory.listFiles()?.forEach { file -> if (file.isFile) file.delete() }
                val imported = mutableListOf<ClipInput>()
                var totalBytes = 0L
                contentResolver.openInputStream(uri)?.use { input ->
                    ZipInputStream(input.buffered()).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory && entry.name.lowercase(Locale.US).endsWith(".mp4")) {
                                val originalName = entry.name.substringAfterLast('/')
                                    .replace(Regex("[^A-Za-z0-9._ -]"), "_")
                                    .ifBlank { "aviator-recording-${imported.size + 1}.mp4" }
                                val destination = File(targetDirectory, "${imported.size + 1}_$originalName")
                                var entryBytes = 0L
                                BufferedOutputStream(destination.outputStream()).use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        val read = zip.read(buffer)
                                        if (read < 0) break
                                        entryBytes += read
                                        totalBytes += read
                                        require(totalBytes <= MAX_VIDEO_PACK_BYTES) {
                                            "Video pack exceeds the 250 MB safety limit."
                                        }
                                        output.write(buffer, 0, read)
                                    }
                                }
                                if (entryBytes > 0L) {
                                    imported.add(ClipInput(Uri.fromFile(destination), originalName))
                                } else destination.delete()
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                } ?: error("Could not read the selected ZIP file.")
                require(imported.isNotEmpty()) { "No MP4 recordings were found inside the selected ZIP." }
                imported
            }
            runOnUiThread {
                result.onSuccess { imported ->
                    clipQueue.clear()
                    clipQueue.addAll(imported)
                    completedReports.clear()
                    saveClipQueue()
                    statusText.text = "Imported and saved ${imported.size} original recordings. Playing them in sequence."
                    playClip(0)
                }.onFailure { failure ->
                    statusText.text = "Video pack import failed: ${failure.message ?: failure.javaClass.simpleName}"
                    showControls()
                }
            }
        }.start()
    }

    private fun openVideoPicker() {
        if (videoReady && video.isPlaying) video.pause()
        handler.removeCallbacks(playbackTicker)
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        startActivityForResult(intent, PICK_VIDEO)
    }

    private fun restartAllClips() {
        if (clipQueue.isEmpty()) {
            openVideoPackPicker()
            return
        }
        completedReports.clear()
        playClip(0)
    }

    private fun togglePlayback() {
        if (!videoReady) {
            if (clipQueue.isNotEmpty()) {
                restartAllClips()
            } else {
                statusText.text = "Import the real Aviator video pack first."
                showControls()
            }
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

    private fun calculateResults(
        reds: List<Long> = redPositions,
        ends: List<Long> = endPositions
    ): List<RoundResult> {
        val sortedReds = reds.sorted()
        val sortedEnds = ends.sorted()
        val used = mutableSetOf<Int>()
        var previousEnd = -1L
        return sortedEnds.mapIndexed { index, end ->
            val candidates = sortedReds.withIndex().filter {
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
        val reports = reportsForExport()
        val rows = reports.flatMap { calculateResults(it.redPositions, it.endPositions) }
        val covered = rows.count { it.redMs != null }
        val missed = rows.size - covered
        val extras = rows.sumOf { it.extraReds }
        val leads = rows.mapNotNull { row -> row.redMs?.let { row.endMs - it } }
        val medianLead = if (leads.isEmpty()) null else leads.sorted()[leads.size / 2]
        val sampleCount = reports.sumOf { it.visualSamples.size }
        val clipProgress = if (clipQueue.isEmpty()) "" else " · clips ${reports.size}/${clipQueue.size}"
        summaryText.text = String.format(
            Locale.US,
            "Ends marked: %d · RED before end: %d · missed: %d · extra RED: %d · visual samples: %d%s%s",
            rows.size, covered, missed, extras, sampleCount,
            medianLead?.let { " · median lead: ${it}ms" } ?: "",
            clipProgress
        )
    }

    private fun exportReport() {
        if (videoReady && video.isPlaying) video.pause()
        handler.removeCallbacks(playbackTicker)
        val reports = reportsForExport()
        val hasData = reports.any {
            it.redPositions.isNotEmpty() || it.endPositions.isNotEmpty() || it.visualSamples.isNotEmpty()
        }
        if (!hasData) {
            statusText.text = "No RED events, fly-away marks or visual samples to export yet."
            showControls()
            return
        }
        pendingCsv = buildCsv()
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/csv"
            putExtra(Intent.EXTRA_TITLE, "aviator-real-video-replay-timing.csv")
        }
        startActivityForResult(intent, CREATE_REPORT)
    }

    private fun buildCsv(): String {
        val reports = reportsForExport()
        val out = StringBuilder()
        out.append("recording,round,flyaway_ms,red_ms,warning_lead_ms,result,extra_reds\n")
        for (report in reports) {
            for (row in calculateResults(report.redPositions, report.endPositions)) {
                val lead = row.redMs?.let { row.endMs - it }
                out.append(csv(report.recordingName)).append(',')
                    .append(row.index).append(',')
                    .append(row.endMs).append(',')
                    .append(row.redMs ?: "").append(',')
                    .append(lead ?: "").append(',')
                    .append(if (row.redMs == null) "MISSED" else "RED_BEFORE_END").append(',')
                    .append(row.extraReds).append('\n')
            }
        }
        out.append("\nraw_event,recording,event,position_ms\n")
        for (report in reports) {
            report.redPositions.sorted().forEachIndexed { index, value ->
                out.append(index + 1).append(',').append(csv(report.recordingName))
                    .append(",RED,").append(value).append('\n')
            }
            report.endPositions.sorted().forEachIndexed { index, value ->
                out.append(index + 1).append(',').append(csv(report.recordingName))
                    .append(",FLYAWAY,").append(value).append('\n')
            }
        }
        out.append("\nvisual_sample,recording,video_ms,round_elapsed_ms,phase,visual_live," +
            "plane_present,plane_x_norm,plane_y_norm,aircraft_behaviour,movement,trend,central," +
            "multiplier_appearance,multiplier_value,multiplier_delta,multiplier_growth_per_sec," +
            "multiplier_growth_acceleration,multiplier_reanchored,graph_red_coverage,graph_red_extent," +
            "graph_red_vertical_center,blue_glow_coverage,purple_glow_coverage,bright_coverage,mean_luminance," +
            "luminance_spread,edge_activity,red_coverage_delta,red_extent_delta," +
            "glow_coverage_delta,luminance_delta,edge_activity_delta,ui_visual_state\n")
        for (report in reports) {
            report.visualSamples.sortedBy { it.videoMs }.forEach { sample ->
                out.append("SAMPLE,").append(csv(report.recordingName)).append(',')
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
                    .append(csv(sample.uiVisualState)).append('\n')
            }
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
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            PICK_VIDEO_PACK -> {
                importVideoPack(data.data ?: return)
            }
            PICK_VIDEO -> {
                val selectedUris = mutableListOf<Uri>()
                val selection = data.clipData
                if (selection != null) {
                    for (index in 0 until selection.itemCount) {
                        selectedUris.add(selection.getItemAt(index).uri)
                    }
                } else {
                    data.data?.let { selectedUris.add(it) }
                }
                val uniqueUris = selectedUris.distinctBy { it.toString() }
                if (uniqueUris.isEmpty()) {
                    statusText.text = "No video recordings were selected."
                    showControls()
                    return
                }
                val newQueue = uniqueUris.map { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: SecurityException) {}
                    ClipInput(uri, queryDisplayName(uri) ?: "aviator-recording.mp4")
                }
                clipQueue.clear()
                clipQueue.addAll(newQueue)
                completedReports.clear()
                saveClipQueue()
                currentClipIndex = 0
                playClip(0)
            }
            CREATE_REPORT -> {
                val uri = data.data ?: return
                try {
                    contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(pendingCsv)
                    }
                    statusText.text = "Combined real-video timing and visual-observation report exported."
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
