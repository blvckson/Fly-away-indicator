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
import java.util.ArrayDeque
import java.util.Locale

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
    }

    private data class PlaybackAnchor(val elapsedMs: Long, val videoMs: Long)
    private data class RoundResult(
        val index: Int,
        val endMs: Long,
        val redMs: Long?,
        val extraReds: Int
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
            player.setVolume(0f, 0f)
            videoReady = true
            videoStarted = true
            redLatched = false
            playbackAnchors.clear()
            video.start()
            statusText.text =
                "$recordingName · normal-speed replay · pause on FLEW AWAY, then mark it."
            updateSummary(null)
            handler.removeCallbacks(playbackTicker)
            handler.post(playbackTicker)
            scheduleHideControls()
        }
        video.setOnCompletionListener {
            handler.removeCallbacks(playbackTicker)
            statusText.text = "Playback finished. Export the timing report."
            showControls()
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
            "Ends marked: %d · RED before end: %d · missed: %d · extra RED: %d%s",
            results.size, covered, missed, extras,
            medianLead?.let { " · median lead: ${it}ms" } ?: ""
        )
    }

    private fun exportReport() {
        if (endPositions.isEmpty() && redPositions.isEmpty()) {
            statusText.text = "No RED events or fly-away marks to export yet."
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
        return out.toString()
    }

    private fun csv(value: String): String =
        "\"" + value.replace("\"", "\"\"") + "\""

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
            registered = true
        }
        hideIndicatorOverlayForCleanReplay()
    }

    override fun onPause() {
        if (registered) {
            try { unregisterReceiver(statusReceiver) } catch (_: Exception) {}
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
                    statusText.text = "Timing report exported."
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
