package com.blvckson.flyawayindicator

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import kotlin.math.PI
import kotlin.math.sin

/**
 * Test-only screen source. MediaProjection captures this activity exactly as it
 * captures another app. It draws a controlled Aviator-like scene so the real
 * ML Kit OCR, LiveScreenDetector and ScreenMonitorService pipeline can be exercised
 * without changing production monitoring code.
 *
 * This is synthetic test input, not a substitute for labelled real-game recordings.
 */
class AviatorReplayActivity : Activity() {
    companion object {
        const val ACTION_SHOW_CALIBRATION = "com.blvckson.flyawayindicator.TEST_REPLAY_CALIBRATION"
        const val ACTION_BEGIN_ROUND = "com.blvckson.flyawayindicator.TEST_REPLAY_BEGIN"
        const val ACTION_SHOW_NEUTRAL = "com.blvckson.flyawayindicator.TEST_REPLAY_NEUTRAL"
        const val ACTION_FINISH = "com.blvckson.flyawayindicator.TEST_REPLAY_FINISH"
        const val ACTION_LIFECYCLE = "com.blvckson.flyawayindicator.TEST_REPLAY_LIFECYCLE"
        const val ACTION_ROUND_STARTED = "com.blvckson.flyawayindicator.TEST_REPLAY_ROUND_STARTED"
        const val EXTRA_DURATION_MS = "duration_ms"
        const val EXTRA_SIGNAL_AT_MS = "signal_at_ms"
        const val EXTRA_ROUND_STARTED_AT_MS = "round_started_at_ms"
    }

    private lateinit var replayView: AviatorReplayView
    private val commandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_SHOW_CALIBRATION -> replayView.showCalibrationScene()
                ACTION_BEGIN_ROUND -> {
                    val startedAt = replayView.beginReplayRound(
                        intent.getLongExtra(EXTRA_DURATION_MS, 0L),
                        intent.getLongExtra(EXTRA_SIGNAL_AT_MS, Long.MAX_VALUE)
                    )
                    sendBroadcast(
                        Intent(ACTION_ROUND_STARTED)
                            .setPackage(packageName)
                            .putExtra(EXTRA_ROUND_STARTED_AT_MS, startedAt)
                    )
                }
                ACTION_SHOW_NEUTRAL -> replayView.showNeutralScene()
                ACTION_FINISH -> finish()
            }
        }
    }

    /** Direct controls used by instrumentation; avoids broadcast timing races. */
    fun showCalibrationForTest() = replayView.showCalibrationScene()

    fun beginRoundForTest(durationMs: Long, signalAtMs: Long): Long {
        replayView.beginReplayRound(durationMs, signalAtMs)
        return SystemClock.elapsedRealtime()
    }

    fun showNeutralForTest() = replayView.showNeutralScene()

    fun debugStateForTest(): String = replayView.debugState()

    private fun reportLifecycle(stage: String) {
        try {
            sendBroadcast(
                Intent(ACTION_LIFECYCLE)
                    .setPackage(packageName)
                    .putExtra("stage", stage)
                    .putExtra(
                        "replayState",
                        if (::replayView.isInitialized) replayView.debugState() else "not-initialized"
                    )
            )
        } catch (_: Throwable) {}
    }

    override fun onResume() {
        super.onResume()
        reportLifecycle("RESUMED")
    }

    override fun onPause() {
        reportLifecycle("PAUSED")
        super.onPause()
    }

    override fun onStop() {
        reportLifecycle("STOPPED")
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        replayView = AviatorReplayView(this)
        setContentView(replayView)
        val filter = IntentFilter().apply {
            addAction(ACTION_SHOW_CALIBRATION)
            addAction(ACTION_BEGIN_ROUND)
            addAction(ACTION_SHOW_NEUTRAL)
            addAction(ACTION_FINISH)
        }
        registerReceiver(commandReceiver, filter)
    }

    override fun onDestroy() {
        reportLifecycle("DESTROYED")
        try { unregisterReceiver(commandReceiver) } catch (_: Throwable) {}
        super.onDestroy()
    }
}

private class AviatorReplayView(context: android.content.Context) : View(context) {
    private enum class Stage { NEUTRAL, CALIBRATION, FLIGHT, END }

    @Volatile private var stage = Stage.NEUTRAL
    @Volatile private var calibrationStartedAt = SystemClock.elapsedRealtime()
    @Volatile private var roundStartedAt = 0L
    @Volatile private var roundDurationMs = 0L
    @Volatile private var signalAtMs = Long.MAX_VALUE

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    private val planePath = Path()

    fun showNeutralScene() {
        stage = Stage.NEUTRAL
        postInvalidate()
    }

    fun debugState(): String {
        val elapsed = if (roundStartedAt > 0L)
            (SystemClock.elapsedRealtime() - roundStartedAt).coerceAtLeast(0L) else 0L
        val progress = if (roundDurationMs > 0L)
            (elapsed.toDouble() / roundDurationMs).coerceIn(0.0, 1.0) else 0.0
        return "stage=$stage size=${width}x${height} elapsedMs=$elapsed " +
            "durationMs=$roundDurationMs progress=$progress signalAtMs=$signalAtMs"
    }

    fun showCalibrationScene() {
        calibrationStartedAt = SystemClock.elapsedRealtime()
        stage = Stage.CALIBRATION
        postInvalidate()
    }

    fun beginReplayRound(durationMs: Long, signalAtMs: Long): Long {
        require(durationMs > signalAtMs && signalAtMs >= 0L)
        roundDurationMs = durationMs
        this.signalAtMs = signalAtMs
        roundStartedAt = SystemClock.elapsedRealtime()
        stage = Stage.FLIGHT
        postInvalidate()
        return roundStartedAt
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val now = SystemClock.elapsedRealtime()

        if (stage == Stage.NEUTRAL) {
            canvas.drawColor(Color.rgb(12, 16, 25))
            // Keep invalidating the neutral frame while the test leaves the game.
            // MediaProjection/ImageReader only drives processFrame() when the
            // captured display produces frames; without this cadence the six-second
            // absence lease cannot be observed on an otherwise static screen.
            postInvalidateDelayed(70L)
            return
        }

        val elapsed = when (stage) {
            Stage.FLIGHT, Stage.END -> (now - roundStartedAt).coerceAtLeast(0L)
            else -> (now - calibrationStartedAt).coerceAtLeast(0L)
        }
        val ended = stage == Stage.END || (stage == Stage.FLIGHT && elapsed >= roundDurationMs)
        if (stage == Stage.FLIGHT && elapsed >= roundDurationMs) stage = Stage.END

        val progress = if (stage == Stage.CALIBRATION) 0f else
            (elapsed.toFloat() / roundDurationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        // Give the test-only ultra-short cue a sharp, observable rise. It starts
        // after the monitor has had time to confirm the live round, not during
        // the opening/OCR-acquisition interval.
        val rampWindowMs = if (roundDurationMs <= 2_500L) 200f else 900f
        val ramp = if (stage == Stage.FLIGHT && elapsed >= signalAtMs) {
            ((elapsed - signalAtMs).toFloat() / rampWindowMs).coerceIn(0f, 1f)
        } else 0f
        // A controlled, clearly measurable pre-warning event starts at signalAtMs.
        // The faster rise and repeated panel pulse provide sustained trend/central
        // evidence, rather than requiring a late, barely-visible change to accumulate.
        // This only strengthens the debug replay input; production scoring is untouched.
        val pulse = if (ramp >= 0.45f) {
            (sin((elapsed / 230.0) * 2.0 * PI) * 80.0).toFloat()
        } else 0f
        val intensity = (210f * ramp * ramp + pulse).coerceIn(0f, 220f)

        canvas.drawColor(Color.rgb(9, 14, 24))

        // Flight area and its background deliberately stay below the red-mask
        // threshold, leaving the compact aircraft as the only red component.
        fill.color = Color.rgb(
            (24f + intensity).toInt().coerceIn(0, 255),
            (31f + intensity).toInt().coerceIn(0, 255),
            (48f + intensity).toInt().coerceIn(0, 255)
        )
        val panel = RectF(w * 0.17f, h * 0.14f, w * 0.83f, h * 0.52f)
        canvas.drawRoundRect(panel, 22f, 22f, fill)

        // Stable scene details make the synthetic screen visually structured;
        // the animated brightness/pulse changes are confined to the real flight area.
        stroke.color = Color.argb(125, 210, 225, 240)
        stroke.strokeWidth = 4f
        for (i in 1..4) {
            val y = h * (0.18f + i * 0.065f)
            canvas.drawLine(w * 0.20f, y, w * 0.80f, y, stroke)
        }
        for (i in 1..5) {
            val x = w * (0.20f + i * 0.10f)
            canvas.drawLine(x, h * 0.16f, x, h * 0.50f, stroke)
        }
        stroke.color = Color.argb(220, 220, 235, 250)
        stroke.strokeWidth = 7f
        val wave = Path()
        for (i in 0..30) {
            val x = w * (0.21f + i / 30f * 0.58f)
            val y = h * 0.40f - (h * 0.025f) *
                sin(i / 30f * 2.5 * PI).toFloat() -
                h * 0.010f * ramp * sin(i / 30f * 8.0 * PI).toFloat()
            if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
        }
        canvas.drawPath(wave, stroke)

        // Model the persistent, high-contrast multiplier landmark in the live
        // game area. It must remain visible before a late pre-fly signal too:
        // very-long rounds cannot rely on the aircraft having travelled into
        // the detector's central sampling band during their first few seconds.
        // This is debug replay artwork only; production detector gates stay intact.
        stroke.color = Color.argb(235, 125, 220, 250)
        stroke.strokeWidth = 8f
        val multiplierBadge = RectF(w * 0.32f, h * 0.205f, w * 0.68f, h * 0.345f)
        canvas.drawRoundRect(multiplierBadge, 28f, 28f, stroke)

        text.textSize = h * 0.043f
        text.color = Color.WHITE
        canvas.drawText("AVIATOR", w * 0.50f, h * 0.155f, text)

        // The controlled replay cue must exercise the same independent
        // multiplier-appearance channel required by production scoring. A persistent
        // cyan ink transition is OCR-readable but cannot be mistaken for the red
        // aircraft component. The larger font-height shift makes the cue robust to
        // OCR bounding-box quantisation on Android 8.1 and low capture cadence.
        val multiplierCueActive = stage == Stage.FLIGHT && elapsed >= signalAtMs
        val multiplierColor = if (multiplierCueActive) {
            Color.rgb(70, 205, 255)
        } else {
            Color.WHITE
        }
        text.color = multiplierColor
        val multiplierCueGrowth = if (multiplierCueActive) 0.055f * ramp else 0f
        text.textSize = h * (0.075f + 0.020f * ramp + multiplierCueGrowth)
        canvas.drawText("1.00x", w * 0.50f, h * (0.285f - 0.012f * ramp), text)

        text.color = Color.WHITE
        text.textSize = h * 0.034f
        // Keep the test-only BET/AUTO result controls fully inside the production
        // OCR crop, rather than on the lower edge where Android 8.1 can clip them.
        canvas.drawText("BET", w * 0.31f, h * 0.71f, text)
        canvas.drawText("AUTO", w * 0.50f, h * 0.71f, text)
        // Match the real control-state change: live flight exposes CASH OUT,
        // while the inter-round/calibration and result scenes expose BET/AUTO only.
        // This is debug replay artwork; production OCR and detector rules are unchanged.
        if (stage == Stage.FLIGHT && !ended) {
            fill.color = Color.rgb(222, 119, 24)
            val cashOutButton = RectF(w * 0.22f, h * 0.595f, w * 0.78f, h * 0.665f)
            canvas.drawRoundRect(cashOutButton, 18f, 18f, fill)
            text.color = Color.WHITE
            text.textSize = h * 0.035f
            canvas.drawText("CASH OUT", w * 0.50f, h * 0.642f, text)
        }

        if (!ended && stage != Stage.CALIBRATION) {
            // Keep the synthetic aircraft clear of the top-left floating overlay area.
            // A larger, clean red component makes this controlled test target robust
            // across emulator resolutions while preserving a smooth round trajectory.
            // Give the replay aircraft enough measured travel by each injected
            // pre-warning time to exercise the production flightProgress gate.
            // This is test-only motion; no production thresholds are relaxed.
            // Keep the synthetic aircraft inside the detector's flight region for
            // the full round. The previous steep upward path pushed it against the
            // top crop during very-short flights, so visualLive dropped before the
            // warning hold could collect its confirming frame.
            // The controlled warning cue deliberately spans two independent
            // evidence groups: the animated scene pulse above and a brief, sustained
            // aircraft-trajectory disturbance here. The production scorer requires
            // independent corroboration; a background-only pulse must not pass it.
            val cueElapsedMs = (elapsed - signalAtMs).coerceAtLeast(0L)
            val aircraftCueActive = stage == Stage.FLIGHT && cueElapsedMs in 1L..840L
            // Alternate two compact, clearly distinct aircraft aspect ratios during
            // the controlled cue. One initial shape change can be absorbed into the
            // live detector's opening baseline if capture starts late; alternating
            // shapes create repeated, independently measurable continuity changes
            // while keeping the red aircraft component inside detector bounds.
            val aircraftCueState = if (aircraftCueActive) (cueElapsedMs / 280L) % 2L else -1L
            val aircraftWidthScale = when (aircraftCueState) {
                0L -> 1.35f
                1L -> 0.75f
                else -> 1.0f
            }
            val aircraftHeightScale = when (aircraftCueState) {
                0L -> 0.70f
                1L -> 1.30f
                else -> 1.0f
            }
            val planeX = w * (0.51f + 0.30f * progress + 0.02f * ramp).coerceAtMost(0.83f)
            val planeY = h * (0.66f - 0.42f * progress - 0.05f * ramp).coerceAtLeast(0.20f)
            drawAircraft(
                canvas, planeX, planeY, w * 0.090f,
                aircraftWidthScale, aircraftHeightScale
            )
        } else if (ended) {
            // Give the real OCR pipeline a clean, separated result label. The old
            // oversized no-space word overlapped the multiplier badge and was not
            // consistently recognised on Android 8.1, preventing round-end release.
            fill.color = Color.rgb(235, 241, 248)
            val resultBanner = RectF(w * 0.22f, h * 0.375f, w * 0.78f, h * 0.505f)
            canvas.drawRoundRect(resultBanner, 18f, 18f, fill)
            text.color = Color.rgb(8, 18, 32)
            text.textSize = h * 0.055f
            canvas.drawText("FLEW AWAY", w * 0.50f, h * 0.462f, text)
            // The real game keeps its between-round state visible after the
            // fly-away result. Include that stable marker so the Android 8.1
            // replay can exercise the production fallback when OCR misses
            // the explicit FLEW AWAY label on an individual frame.
            text.color = Color.rgb(8, 18, 32)
            text.textSize = h * 0.027f
            canvas.drawText("WAITING FOR NEXT ROUND", w * 0.50f, h * 0.565f, text)
        }

        // The real monitor captures the screen on its ImageReader callback. Keep
        // a steady replay cadence instead of relying on the emulator's refresh rate.
        postInvalidateDelayed(70L)
    }

    private fun drawAircraft(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        widthScale: Float = 1.0f,
        heightScale: Float = 1.0f
    ) {
        val sx = size * widthScale
        val sy = size * heightScale
        planePath.reset()
        planePath.moveTo(cx - sx * 0.50f, cy)
        planePath.lineTo(cx - sx * 0.13f, cy - sy * 0.13f)
        planePath.lineTo(cx + sx * 0.10f, cy - sy * 0.13f)
        planePath.lineTo(cx + sx * 0.26f, cy - sy * 0.34f)
        planePath.lineTo(cx + sx * 0.39f, cy - sy * 0.34f)
        planePath.lineTo(cx + sx * 0.30f, cy)
        planePath.lineTo(cx + sx * 0.39f, cy + sy * 0.34f)
        planePath.lineTo(cx + sx * 0.26f, cy + sy * 0.34f)
        planePath.lineTo(cx + sx * 0.10f, cy + sy * 0.13f)
        planePath.lineTo(cx - sx * 0.13f, cy + sy * 0.13f)
        planePath.close()
        fill.color = Color.rgb(255, 45, 35)
        canvas.drawPath(planePath, fill)
    }
}
