package com.blvckson.flyawayindicator

import android.app.*
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import android.widget.ImageView
import android.widget.LinearLayout
import java.util.ArrayDeque
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

class ScreenMonitorService : Service() {
    companion object {
        const val ACTION_STATUS="com.blvckson.flyawayindicator.STATUS"
        const val EXTRA_STATUS="status"
        const val EXTRA_STATEMENT="statement"
        const val EXTRA_ROUNDS="rounds"
        const val EXTRA_RED="red"
        const val EXTRA_EVENT_ELAPSED_MS="event_elapsed_ms"
        const val ACTION_SHOW_OVERLAY="com.blvckson.flyawayindicator.SHOW_OVERLAY"
        const val ACTION_DEBUG_HIDE_OVERLAY="com.blvckson.flyawayindicator.DEBUG_HIDE_OVERLAY"
        const val ACTION_DEBUG_RESET_ROUND="com.blvckson.flyawayindicator.DEBUG_RESET_ROUND"
        const val ACTION_DEBUG_FRAME="com.blvckson.flyawayindicator.DEBUG_FRAME"
        const val ACTION_DEBUG_OVERLAY_HIDDEN="com.blvckson.flyawayindicator.DEBUG_OVERLAY_HIDDEN"
    }

    private var projection: MediaProjection?=null
    private var reader:ImageReader?=null
    private var recorder:RoundVideoRecorder?=null
    private val detector=LiveScreenDetector()
    private val textVerifier=AviatorTextVerifier()
    private val liveMultiplierGlyphDetector=LiveMultiplierGlyphDetector()
    private val videoAnalyser=VideoRoundAnalyser()
    private lateinit var analysisThread:HandlerThread
    private lateinit var analysisHandler:Handler
    private var nextRound=1
    private val redReader=RedMultiplierReader()
    private lateinit var store:RoundRecordStore
    private val thread=HandlerThread("FlyAwayCapture",Process.THREAD_PRIORITY_DISPLAY)
    private lateinit var handler:Handler
    private lateinit var main:Handler
    private var overlay:TextView?=null
    private var preview:ImageView?=null
    private var overlayContainer:LinearLayout?=null
    private var previewBitmap:Bitmap?=null
    private var lastPreviewUpdate=0L
    private var previewWidth=220
    private var previewHeight=390
    private var wm:WindowManager?=null
    private val overlayEvents=ArrayDeque<String>()
    private var lastLoggedStatus=""
    private var lastPublishedStatus=""
    private var lastPublishedStatement=""
    private var lastPublishedPre=false
    private var overlayExpanded=true
    private var overlayTextSize=13f
    private var pinchStartDistance=0f
    private var pinchStartSize=13f
    private var touchDownX=0f
    private var touchDownY=0f
    private var touchStartX=0
    private var touchStartY=0
    private var touchMoved=false
    private val overlayPrefs by lazy { getSharedPreferences("overlay_display", MODE_PRIVATE) }
    private var round=0
    private var recording=false
    private var missing=0
    private var liveMisses=0
    private var liveConfirmHits=0
    private var roundFrames=0
    private var planeSeenInRound=false
    private var planeMissingSinceMs=0L
    private var lastFrame:Bitmap?=null
    // Detector change metrics use a fixed ~200 ms reference interval, independent of capture FPS.
    private var lastFrameAtMs=0L
    private var lastIndicatorChange=0.0
    private var lastIndicatorCentral=0.0
    private var lastPlaneX=Float.NaN
    private var lastPlaneY=Float.NaN
    private var lastMove=0.0
    private var preScore=0.0
    private var preHold=0
    private var endingMultiplier=""
    private var lastEndingCandidate=""
    @Volatile private var endingMultiplierHits=0
    private var stableEndingFrames=0
    @Volatile private var stableEndingSinceMs=0L
    private var lastRedRead=0L
    private val recentChanges=ArrayDeque<Double>()
    // The indicator remains independent from recording/saving. Its own early-round
    // baseline prevents ordinary take-off animation from immediately turning it red.
    // Store frame changes with monotonic timestamps so detector behaviour does not
    // change when the capture/replay frame rate changes.
    private val indicatorChanges=ArrayDeque<Pair<Long,Double>>()
    private val indicatorBaseline=ArrayDeque<Double>()
    // Session-level GREEN state is latched after the first live round. Per-round
    // scoring state below may reset; this flag never does until service teardown.
    private var indicatorMonitoringActive=false
    private var indicatorRoundActive=false
    private var indicatorRoundArmSource="none"
    private var indicatorLiveHits=0
    private var indicatorLiveSinceMs=0L
    private var indicatorNoLiveSinceMs=0L
    private var indicatorRoundStartedAtMs=0L
    private var indicatorBaselineStartedAtMs=0L
    private val indicatorPreEvidenceContinuity = PreFlyEvidenceContinuity()
    private var indicatorPreScore=0.0
    private var indicatorPreDetected=false
    private var indicatorFrames=0
    private var indicatorBaselineScore=0.0
    private var indicatorEndCooldownUntil=0L
    private var indicatorEndLatched=false
    private var indicatorRoundHadActivity=false
    private var lastPlaneDx=0f
    private var lastPlaneDy=0f
    private var lastPlaneObservedAtMs=0L
    // Actual ImageReader and frame-processing counters; indicatorFrames is a separate post-arm metric.
    private var captureFrames=0L
    private var processedFrames=0L
    private var framePipelineErrors=0L

    override fun onCreate(){
        super.onCreate()
        store=RoundRecordStore(this)
        nextRound=(store.all().maxOfOrNull{it.round}?:0)+1
        analysisThread=HandlerThread("FlyAwayRoundAnalysis",Process.THREAD_PRIORITY_BACKGROUND)
        analysisThread.start()
        analysisHandler=Handler(analysisThread.looper)
        thread.start()
        handler=Handler(thread.looper)
        main=Handler(Looper.getMainLooper())
        overlayTextSize=overlayPrefs.getFloat("text_size",13f).coerceIn(10f,24f)
        overlayExpanded=overlayPrefs.getBoolean("expanded",true)
        showOverlay()
    }

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        startForeground(7,notification())
        if(intent?.action==ACTION_SHOW_OVERLAY){
            if(overlayContainer==null) showOverlay()
            return START_STICKY
        }
        if(intent?.action==ACTION_DEBUG_HIDE_OVERLAY){
            main.post { hideDebugOverlay() }
            return START_STICKY
        }
        if(intent?.action==ACTION_DEBUG_RESET_ROUND){
            if((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)==0) return START_STICKY
            handler.post { resetForDebugReplayFixture() }
            return START_STICKY
        }
        val code=intent?.getIntExtra("resultCode",-1) ?: -1
        val data=intent?.getParcelableExtra<Intent>("data")
        if(data==null){
            if(projection!=null && reader==null) startCapture()
            return START_STICKY
        }
        if(projection==null){
            val pm=getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection=try { pm.getMediaProjection(code,data) } catch (_:Throwable) { null }
        }
        if(projection==null){
            publish("SCREEN CAPTURE PERMISSION REQUIRED",false,
                "Monitoring paused. Open Fly Away Indicator and press START MONITOR to grant screen-capture permission again.")
            return START_STICKY
        }
        startCapture()
        return START_STICKY
    }

    /**
     * Test-only fixture boundary reset. The emulator replays clips from separate
     * source recordings; carry-over state from the previous clip is not a real
     * round transition and must not contaminate the next fixture's measurements.
     * Production round detection continues to use its normal live end/reset cues.
     */
    private fun resetForDebugReplayFixture(){
        val nowMs=SystemClock.elapsedRealtime()
        detector.notifyRoundEnded()
        liveMultiplierGlyphDetector.reset()
        textVerifier.reset()
        recentChanges.clear()
        indicatorChanges.clear()
        indicatorBaseline.clear()
        indicatorRoundActive=false
        indicatorRoundArmSource="none"
        indicatorLiveHits=0
        indicatorLiveSinceMs=0L
        indicatorNoLiveSinceMs=0L
        indicatorRoundStartedAtMs=0L
        indicatorBaselineStartedAtMs=0L
        indicatorPreEvidenceContinuity.reset()
        indicatorPreScore=0.0
        indicatorPreDetected=false
        indicatorFrames=0
        indicatorBaselineScore=0.0
        indicatorEndCooldownUntil=nowMs
        indicatorEndLatched=false
        indicatorRoundHadActivity=false
        lastIndicatorChange=0.0
        lastIndicatorCentral=0.0
        lastMove=0.0
        lastPlaneX=Float.NaN
        lastPlaneY=Float.NaN
        lastPlaneDx=0f
        lastPlaneDy=0f
        lastPlaneObservedAtMs=0L
        preScore=0.0
        preHold=0
        missing=0
        liveMisses=0
        liveConfirmHits=0
        roundFrames=0
        planeSeenInRound=false
        planeMissingSinceMs=0L
        lastFrame?.recycle()
        lastFrame=null
        lastFrameAtMs=0L
        publish(
            if(indicatorMonitoringActive) "MONITORING — GREEN" else "WAITING FOR NEXT ROUND",
            false,
            if(indicatorMonitoringActive)
                "Independent emulator fixture boundary. Per-round state cleared; detector session remains active."
            else
                "Independent emulator fixture boundary. Waiting for the first live round."
        )
    }

    private fun startCapture(){
        if(reader!=null)return
        val m=resources.displayMetrics
        val w=m.widthPixels
        val h=m.heightPixels
        captureFrames=0L
        processedFrames=0L
        framePipelineErrors=0L
        reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,3)
        reader!!.setOnImageAvailableListener({ir->
            val image=ir.acquireLatestImage() ?: return@setOnImageAvailableListener
            captureFrames++
            try{
                val p=image.planes[0]
                val row=p.rowStride
                val stride=p.pixelStride
                val padded=w+(row-stride*w)/stride
                val raw=Bitmap.createBitmap(padded,h,Bitmap.Config.ARGB_8888)
                p.buffer.rewind()
                raw.copyPixelsFromBuffer(p.buffer)
                val frame=if(padded==w) raw else Bitmap.createBitmap(raw,0,0,w,h)
                if(frame!==raw)raw.recycle()
                updateLivePreview(frame)
                processFrame(frame,w,h,m.densityDpi)
                frame.recycle()
            }catch(_:Throwable){framePipelineErrors++}finally{image.close()}
        },handler)
        projection?.createVirtualDisplay("FlyAwayAnalysis",w,h,m.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader!!.surface,null,handler)
    }

    private fun processFrame(frame:Bitmap,w:Int,h:Int,density:Int){
        processedFrames++
        val frameProcessingStartedAtMs=SystemClock.elapsedRealtime()
        textVerifier.inspect(frame)
        val state=detector.inspect(frame)
        val frameNowMs=SystemClock.elapsedRealtime()
        val planePresent = !state.planeX.isNaN() && !state.planeY.isNaN()
        // A verified visual multiplier can arm a very short round between the normal
        // 120ms metric ticks. Detect the transition first and force one fresh metric
        // sample on that exact frame, so the arm-frame warning gate is not evaluated
        // against stale movement/trend data on a later capture.
        val glyphWasVerified=liveMultiplierGlyphDetector.isVerified(frameNowMs)
        val visualMultiplierGlyphVerified=
            liveMultiplierGlyphDetector.inspect(frame,planePresent,frameNowMs)
        val glyphJustVerified=visualMultiplierGlyphVerified && !glyphWasVerified
        // Compare fixed-time reference frames, not adjacent capture frames. This keeps
        // visual-change magnitude and detector evaluation cadence stable at different FPS.
        val indicatorMetricSample=lastFrame==null ||
            frameNowMs-lastFrameAtMs>=120L || glyphJustVerified
        if(indicatorMetricSample){
            val elapsedMs=if(lastFrameAtMs>0L)
                (frameNowMs-lastFrameAtMs).coerceAtLeast(1L).toDouble() else 200.0
            val changeScale=(200.0/elapsedMs).coerceIn(0.25,1.25)
            val referenceFrame=lastFrame
            lastIndicatorChange=referenceFrame?.let{frameDifference(it,frame)*changeScale} ?: 0.0
            lastIndicatorCentral=referenceFrame?.let{centralChange(it,frame)*changeScale} ?: 0.0
            if(referenceFrame!=null){
                recentChanges.addLast(lastIndicatorChange)
                while(recentChanges.size>24)recentChanges.removeFirst()
                indicatorChanges.addLast(frameNowMs to lastIndicatorChange)
                while(indicatorChanges.isNotEmpty() &&
                    (frameNowMs-indicatorChanges.peekFirst().first>2200L || indicatorChanges.size>240)){
                    indicatorChanges.removeFirst()
                }
            }
        }
        val change=lastIndicatorChange
        val central=lastIndicatorCentral
        if(planePresent) missing=0 else missing++

        // Track aircraft movement on the same fixed-time cadence as visual change.
        if(indicatorMetricSample && planePresent){
            if(!lastPlaneX.isNaN() && lastPlaneObservedAtMs>0L &&
                frameNowMs-lastPlaneObservedAtMs<=600L){
                lastPlaneDx=state.planeX-lastPlaneX
                lastPlaneDy=state.planeY-lastPlaneY
                val d=sqrt(lastPlaneDx*lastPlaneDx+lastPlaneDy*lastPlaneDy).toDouble()
                val deltaMs=(frameNowMs-lastPlaneObservedAtMs).coerceIn(1L,600L).toDouble()
                val referenceDistance=d*200.0/deltaMs
                lastMove=(lastMove*0.65+(referenceDistance/(w*0.08)).coerceIn(0.0,1.0)*0.35)
            }else{
                lastPlaneDx=0f
                lastPlaneDy=0f
            }
            lastPlaneX=state.planeX
            lastPlaneY=state.planeY
            lastPlaneObservedAtMs=frameNowMs
        }else if(lastPlaneObservedAtMs==0L || frameNowMs-lastPlaneObservedAtMs>600L){
            lastPlaneDx=0f
            lastPlaneDy=0f
        }

        // Start/end the colour detector independently from video recording.
        // Use elapsed time, not frame counts, for baselines, trend windows and warning
        // confirmation. Android capture frame rate varies by device and workload.
        val endConfirmed=textVerifier.isEndConfirmed()
        val nowMs=frameNowMs
        if(!endConfirmed) indicatorEndLatched=false
        if(endConfirmed){
            // This is a round notification, not a monitor shutdown. Keep the
            // detector session activated and clear only round-scoped tracking.
            if(!indicatorEndLatched) detector.notifyRoundEnded()
            liveMultiplierGlyphDetector.reset()
            indicatorRoundActive=false
            indicatorRoundArmSource="none"
            indicatorLiveHits=0
            indicatorLiveSinceMs=0L
            indicatorNoLiveSinceMs=0L
            indicatorRoundStartedAtMs=0L
            indicatorBaselineStartedAtMs=0L
            indicatorPreEvidenceContinuity.reset()
            indicatorPreScore=0.0
            indicatorPreDetected=false
            indicatorFrames=0
            indicatorBaselineScore=0.0
            indicatorRoundHadActivity=false
            indicatorBaseline.clear()
            indicatorChanges.clear()
            lastMove=0.0
            lastPlaneX=Float.NaN
            lastPlaneY=Float.NaN
            lastPlaneDx=0f
            lastPlaneDy=0f
            lastPlaneObservedAtMs=0L
            if(!indicatorEndLatched){
                indicatorEndCooldownUntil=nowMs+350L
                indicatorEndLatched=true
            }
            publish(
                if(indicatorMonitoringActive) "MONITORING — GREEN" else "WAITING FOR NEXT ROUND",
                false,
                if(indicatorMonitoringActive)
                    "Round end confirmed. Detector remains active and is ready for the next round."
                else
                    "Round end confirmed before monitoring was activated; waiting for the first live round."
            )
        }else{
            // Accept either a verified white multiplier in the chart or a
            // continuous moving-aircraft track. OCR gets a grace window for brief
            // misses; static red UI elements cannot arm a round by themselves.
            // AviatorTextVerifier has already required a white multiplier-shaped
            // text line in the active chart region. Do not gate that independent OCR
            // confirmation again on the red-plane/scene detector: those are the exact
            // signals that can be absent in very short rounds and in some layouts.
            val ocrLive=textVerifier.isVerified()
            // The visual glyph is only an identity fallback when the aircraft
            // has independently demonstrated a stable directional track.
            val visualMultiplierLive=IndicatorVisualMultiplierArmingPolicy.isCandidate(
                glyphVerified=visualMultiplierGlyphVerified,
                planeMotionScore=state.planeMotionScore,
                measuredMovement=lastMove,
                // Portrait rounds can be very short: keep the directional track
                // requirement, but accept the first stable 0.025 displacement
                // sample rather than waiting for a later 0.035 sample.
                minimumMovement=if(h>w) 0.025 else 0.035
            )
            val textLive=ocrLive || visualMultiplierLive
            // Restore the established aircraft-only fallback: the scene detector
            // must confirm a mature continuous track, not merely a red component.
            val chartAppearanceFloor=if(w>h) 0.008 else 0.07
            val movingAircraftLive=IndicatorMovingAircraftPolicy.isCandidate(
                detectorLive=state.isLive,
                sceneScore=state.sceneScore,
                planeScore=state.planeScore,
                multiplierVisualScore=state.multiplierVisualScore,
                planeMotionScore=state.planeMotionScore,
                chartAppearanceFloor=chartAppearanceFloor
            )
            val visualLive=textLive || movingAircraftLive

            if(visualLive){
                indicatorLiveHits=(indicatorLiveHits+1).coerceAtMost(8)
                indicatorNoLiveSinceMs=0L
                if(indicatorLiveSinceMs==0L) indicatorLiveSinceMs=nowMs

                val shouldArmRound=IndicatorRoundArmingPolicy.shouldArm(
                    verifiedChartMultiplier=textLive,
                    movingAircraftLive=movingAircraftLive,
                    stableMovingSamples=indicatorLiveHits,
                    movingCandidateSinceMs=indicatorLiveSinceMs,
                    nowMs=nowMs,
                    endConfirmed=endConfirmed,
                    endCooldownUntilMs=indicatorEndCooldownUntil
                )
                if(!indicatorRoundActive && shouldArmRound){
                    detector.notifyRoundStarted()
                    indicatorMonitoringActive=true
                    indicatorRoundArmSource=when {
                        ocrLive -> "ocr_chart_multiplier"
                        visualMultiplierLive -> "visual_multiplier_glyph"
                        else -> "tracked_aircraft"
                    }
                    // A new round receives a fresh, time-normalized baseline.
                    indicatorRoundActive=true
                    indicatorRoundStartedAtMs=nowMs
                    indicatorBaselineStartedAtMs=nowMs
                    indicatorLiveSinceMs=0L
                    indicatorNoLiveSinceMs=0L
                    indicatorPreEvidenceContinuity.reset()
                    indicatorPreScore=0.0
                    indicatorPreDetected=false
                    indicatorFrames=0
                    indicatorBaselineScore=0.0
                    indicatorRoundHadActivity=false
                    indicatorBaseline.clear()
                    // Keep the initial aircraft/visual trajectory that proved this
                    // was a live round. Resetting it at arming delays short-round
                    // evidence by another full tracking interval.
                    // Prior-round trajectory is cleared at the end notification.
                }
            }else{
                indicatorLiveHits=0
                indicatorLiveSinceMs=0L
                if(indicatorRoundActive){
                    // Only count a miss as a true screen exit when the plane is absent,
                    // the central scene has become static, and OCR no longer confirms
                    // the live game. Temporary plane-detection gaps do not end a round.
                    val definitelyGone=!planePresent &&
                        central<0.045 &&
                        state.sceneScore<0.10 &&
                        state.planeMotionScore<0.10 &&
                        !textVerifier.isVerified()
                    if(definitelyGone){
                        if(indicatorNoLiveSinceMs==0L) indicatorNoLiveSinceMs=nowMs
                    }else{
                        indicatorNoLiveSinceMs=0L
                    }
                }
            }
        }

        // Diagnostic flags report the current gate separately from the one-per-round
        // warning latch. These values are emitted only by debug builds.
        var diagnosticPreEvidence = false
        var diagnosticStrongVisualSurge = false
        var diagnosticLateFlightMultiSignal = false
        var diagnosticLateFlightTrendContinuation = false
        var diagnosticStrongShortRoundSignal = false
        var diagnosticFastShortRoundSignal = false
        var diagnosticImmediateFastShortRoundSignal = false
        var diagnosticTerminalMotionSurge = false
        var diagnosticLateFlightRegion = false
        var diagnosticUpRightEvidence = false
        var diagnosticBaselineReady = false
        var diagnosticAboveRoundBaseline = false
        var diagnosticEvidenceCount = 0
        var diagnosticPairedEvidence = false
        var diagnosticRoundElapsedMs = 0L

        if(indicatorRoundActive && indicatorMetricSample){
            indicatorFrames++
            val indicatorTrend=changeTrend(indicatorChanges,nowMs)
            val planeEvidence=state.planeScore>=0.08
            val trendEvidence=indicatorTrend>=0.54
            val visualEvidence=central>=0.08
            val movementEvidence=lastMove>=0.07
            val candidate=(indicatorTrend*0.36+central*0.24+
                state.planeScore.coerceIn(0.0,1.0)*0.18+
                lastMove.coerceIn(0.0,1.0)*0.22).coerceIn(0.0,1.0)

            // Collect a short, elapsed-time opening baseline. A full second delayed
            // warning eligibility in the shortest completed rounds.
            if(nowMs-indicatorBaselineStartedAtMs<=450L){
                indicatorBaseline.addLast(candidate)
                indicatorBaselineScore=IndicatorBaselinePolicy.median(indicatorBaseline)
            }
            val baselineReady=nowMs-indicatorBaselineStartedAtMs>=450L &&
                indicatorBaseline.isNotEmpty()
            val aboveRoundBaseline=baselineReady &&
                candidate>=max(0.18,indicatorBaselineScore*1.10) &&
                candidate-indicatorBaselineScore>=0.015
            indicatorPreScore=indicatorPreScore*0.55+candidate*0.45

            val evidenceCount=(if(trendEvidence)1 else 0)+(if(visualEvidence)1 else 0)+
                (if(planeEvidence)1 else 0)+(if(movementEvidence)1 else 0)
            val pairedEvidence=(trendEvidence && (visualEvidence || movementEvidence || planeEvidence)) ||
                (visualEvidence && movementEvidence) || (movementEvidence && planeEvidence)
            val baselineRise=candidate-indicatorBaselineScore
            val strongVisualSurge=indicatorTrend>=0.45 &&
                aboveRoundBaseline &&
                baselineRise>=0.055 &&
                candidate>=max(0.25,indicatorBaselineScore*1.40)
            diagnosticStrongVisualSurge = strongVisualSurge
            diagnosticBaselineReady = baselineReady
            diagnosticAboveRoundBaseline = aboveRoundBaseline

            // The trajectory endpoint is layout-aware. Portrait Aviator charts
            // place the aircraft inside a narrower upper-right flight region.
            val portraitLayout=h>w
            val lateFlightRegion=planePresent && (
                (state.planeX>=w*(if(portraitLayout) 0.82f else 0.90f) &&
                    state.planeY<=h*(if(portraitLayout) 0.42f else 0.38f)) ||
                (state.planeY<=h*(if(portraitLayout) 0.18f else 0.16f) &&
                    state.planeX>=w*0.55f)
            )
            diagnosticLateFlightRegion = lateFlightRegion
            // Direction is now part of the warning gate. Previously this signal was
            // calculated but never used, allowing stationary red shapes to qualify.
            val upRightEvidence=lastPlaneDx>=w*0.001f &&
                lastPlaneDy<=h*0.003f &&
                lastMove>=0.045 &&
                state.planeMotionScore>=0.35
            diagnosticUpRightEvidence = upRightEvidence
            val roundElapsedMs=nowMs-indicatorRoundStartedAtMs
            diagnosticRoundElapsedMs = roundElapsedMs
            val shortFlightRegion=planePresent &&
                state.planeX>=w*0.56f && state.planeY<=h*0.46f
            val strongShortRoundSignal=roundElapsedMs>=900L &&
                indicatorTrend>=0.78 &&
                candidate>=0.62 &&
                evidenceCount>=3 && pairedEvidence &&
                shortFlightRegion && central>=0.12 &&
                movementEvidence && upRightEvidence
            diagnosticStrongShortRoundSignal = strongShortRoundSignal
            val fastShortRoundSignal = PreFlyAwayEvidencePolicy.isFastShortRoundSignal(
                roundElapsedMs = roundElapsedMs,
                trend = indicatorTrend,
                candidate = candidate,
                central = central,
                measuredMovement = lastMove,
                planeMotionScore = state.planeMotionScore,
                planeEvidence = planeEvidence,
                evidenceCount = evidenceCount,
                pairedEvidence = pairedEvidence
            )
            diagnosticFastShortRoundSignal = fastShortRoundSignal
            val immediateFastShortRoundSignal =
                PreFlyAwayEvidencePolicy.isImmediateFastShortRoundSignal(
                    roundElapsedMs = roundElapsedMs,
                    isPortrait = h > w,
                    glyphVerified = visualMultiplierGlyphVerified,
                    planeXFraction = if (planePresent) state.planeX.toDouble() / w else Double.NaN,
                    planeYFraction = if (planePresent) state.planeY.toDouble() / h else Double.NaN,
                    trend = indicatorTrend,
                    candidate = candidate,
                    central = central,
                    measuredMovement = lastMove,
                    planeMotionScore = state.planeMotionScore,
                    planeEvidence = planeEvidence,
                    evidenceCount = evidenceCount,
                    pairedEvidence = pairedEvidence,
                    planeChartCorroboration = planeEvidence &&
                        visualEvidence && indicatorTrend >= 0.30
                )
            diagnosticImmediateFastShortRoundSignal = immediateFastShortRoundSignal

            val terminalMotionSurge=lateFlightRegion && upRightEvidence &&
                indicatorTrend>=0.45 &&
                indicatorPreScore>=0.24 &&
                evidenceCount>=2 && pairedEvidence
            diagnosticTerminalMotionSurge = terminalMotionSurge
            diagnosticEvidenceCount = evidenceCount
            diagnosticPairedEvidence = pairedEvidence

            // A second, direction-independent late-flight path is deliberately
            // stricter about independent evidence: the aircraft must already be in
            // the terminal chart region, trend and baseline must be rising, and
            // plane + central-scene + movement signals must all corroborate. This
            // handles the real-game curve where the aircraft descends slightly
            // while continuing around the upper-right arc; requiring positive
            // vertical motion there discarded otherwise strong pre-crash evidence.
            val lateFlightMultiSignal = PreFlyAwayEvidencePolicy.isLateFlightMultiSignal(
                lateFlightRegion = lateFlightRegion,
                aboveRoundBaseline = aboveRoundBaseline,
                roundElapsedMs = roundElapsedMs,
                trend = indicatorTrend,
                baselineRise = baselineRise,
                candidate = candidate,
                baselineScore = indicatorBaselineScore,
                smoothedPreScore = indicatorPreScore,
                planeEvidence = planeEvidence,
                visualEvidence = visualEvidence,
                movementEvidence = movementEvidence,
                evidenceCount = evidenceCount,
                pairedEvidence = pairedEvidence
            )
            diagnosticLateFlightMultiSignal = lateFlightMultiSignal
            val lateFlightTrendContinuation =
                PreFlyAwayEvidencePolicy.isLateFlightTrendContinuationSignal(
                    lateFlightRegion = lateFlightRegion,
                    roundElapsedMs = roundElapsedMs,
                    trend = indicatorTrend,
                    candidate = candidate,
                    baselineScore = indicatorBaselineScore,
                    baselineRise = baselineRise,
                    smoothedPreScore = indicatorPreScore,
                    planeEvidence = planeEvidence,
                    movementEvidence = movementEvidence,
                    evidenceCount = evidenceCount,
                    pairedEvidence = pairedEvidence
                )
            diagnosticLateFlightTrendContinuation = lateFlightTrendContinuation
            val preEvidence=(strongVisualSurge &&
                indicatorPreScore>=0.26 &&
                evidenceCount>=3 && pairedEvidence &&
                lateFlightRegion && upRightEvidence) ||
                lateFlightMultiSignal ||
                lateFlightTrendContinuation ||
                strongShortRoundSignal ||
                immediateFastShortRoundSignal || terminalMotionSurge
            diagnosticPreEvidence = preEvidence

            if(preEvidence){
                indicatorRoundHadActivity=true
            }
            // Preserve the warning-confirmation window across brief aircraft/OCR
            // dropouts. This does not weaken the evidence gate or allow one noisy
            // frame to warn: confirmation still needs multiple positives over time.
            if(immediateFastShortRoundSignal){
                // This single-frame exception is confined to a fully corroborated
                // 150–300ms short-flight signature. The one-warning-per-round latch
                // still prevents duplicates.
                indicatorPreDetected=true
            }else if(indicatorPreEvidenceContinuity.observe(
                    evidence=preEvidence,
                    nowMs=nowMs,
                    // Corroborated temporal paths retain the shorter 180ms hold.
                    // Ordinary evidence still requires the normal 350ms span.
                    strongSignal=strongShortRoundSignal || lateFlightMultiSignal ||
                        lateFlightTrendContinuation
                )){
                indicatorPreDetected=true
            }

            // Fallback only when there is sustained evidence that the game screen
            // has actually gone away. No frame-count reset can split one long round
            // or re-arm a second warning after a brief detector miss.
            if(indicatorNoLiveSinceMs>0L && nowMs-indicatorNoLiveSinceMs>=1600L){
                detector.notifyRoundEnded()
                indicatorRoundActive=false
                indicatorRoundArmSource="none"
                indicatorLiveHits=0
                indicatorLiveSinceMs=0L
                indicatorNoLiveSinceMs=0L
                indicatorRoundStartedAtMs=0L
                indicatorBaselineStartedAtMs=0L
                indicatorPreEvidenceContinuity.reset()
                liveMultiplierGlyphDetector.reset()
                indicatorPreScore=0.0
                indicatorPreDetected=false
                indicatorFrames=0
                indicatorBaselineScore=0.0
                indicatorRoundHadActivity=false
                indicatorBaseline.clear()
                indicatorChanges.clear()
                lastMove=0.0
                lastPlaneX=Float.NaN
                lastPlaneY=Float.NaN
                lastPlaneDx=0f
                lastPlaneDy=0f
                lastPlaneObservedAtMs=0L
                publish(
                    if(indicatorMonitoringActive) "MONITORING — GREEN" else "WAITING FOR NEXT ROUND",
                    false,
                    if(indicatorMonitoringActive)
                        "The live round ended or left view. Detector session remains active and will track the next round."
                    else
                        "The live game screen disappeared before monitoring activated."
                )
            }
        }

        // Round video recording, saving, and post-round analysis are intentionally
        // disabled: they consumed CPU/storage and interfered with the user's priority,
        // the live pre-fly-away colour indicator. Keep monitoring independent.
        liveConfirmHits=0

        if(recording){
            val frameNow=System.currentTimeMillis()
            if(planePresent){
                planeSeenInRound=true
                planeMissingSinceMs=0L
                liveMisses=0
            }else{
                liveMisses=(liveMisses+1).coerceAtMost(60)
                if(planeSeenInRound && planeMissingSinceMs==0L) planeMissingSinceMs=frameNow
            }
            if(System.currentTimeMillis()-lastRedRead>=80L){
                lastRedRead=System.currentTimeMillis()
                redReader.inspect(frame){v->
                    if(v.isNotBlank()){
                        endingMultiplier=v
                        if(v==lastEndingCandidate) {
                            endingMultiplierHits=(endingMultiplierHits+1).coerceAtMost(12)
                        } else {
                            lastEndingCandidate=v
                            endingMultiplierHits=1
                            stableEndingSinceMs=System.currentTimeMillis()
                        }
                    }
                }
            }
            if(endingMultiplierHits>=3) stableEndingFrames++ else stableEndingFrames=0
            if(indicatorPreDetected){
                publish("PRE-FLY-AWAY DETECTED",true,"Pre-fly-away visual/behavioural transition detected. Red indicator ON.")
            }else{
                publish("RECORDING ROUND $round",false,"Whole Aviator live screen is being recorded; visual and plane behaviour are being tracked.")
            }
            roundFrames++
            val now=System.currentTimeMillis()
            val redMultiplierFrozen = endingMultiplierHits >= 3 &&
                stableEndingSinceMs > 0L && now-stableEndingSinceMs >= 850L
            val explicitEnd = textVerifier.isEndConfirmed() && roundFrames >= 8
            val sustainedPlaneDisappearance = planeSeenInRound && !planePresent &&
                planeMissingSinceMs > 0L && now-planeMissingSinceMs >= 1800L &&
                (endingMultiplier.isNotBlank() || textVerifier.isEndConfirmed())
            if(roundFrames >= 20 && (redMultiplierFrozen || explicitEnd || sustainedPlaneDisappearance)) finishRound()
        }

        if(!recording && indicatorRoundActive){
            if(indicatorPreDetected){
                publish("PRE-FLY-AWAY DETECTED",true,
                    "Pre-fly-away visual/behavioural transition detected. Red indicator ON.")
            }else{
                publish("ROUND VISUAL MONITORING — GREEN",false,
                    "Tracking visual behaviour independently of round recording/saving.")
            }
        }

        if(indicatorMetricSample){
            lastFrame?.recycle()
            lastFrame=Bitmap.createBitmap(frame)
            lastFrameAtMs=frameNowMs

            // The debug replay activity records frame-level detector telemetry through
            // ACTION_DEBUG_FRAME. The receiver was already implemented, but the service
            // never emitted this event, leaving every replay report with zero samples.
            // Keep this instrumentation debug-only so production capture is unaffected.
            if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                val debugLandscapeLayout = w > h
                val debugChartFloor = if (debugLandscapeLayout) 0.008 else 0.07
                // Mirror the exact production arming predicate. Stale debug gates
                // previously reported the short-portrait path as inactive even when
                // the production detector had already armed the round.
                val debugTextLive = textVerifier.isVerified()
                val debugVisualMultiplierLive = IndicatorVisualMultiplierArmingPolicy.isCandidate(
                    glyphVerified=liveMultiplierGlyphDetector.isVerified(frameNowMs),
                    planeMotionScore=state.planeMotionScore,
                    measuredMovement=lastMove,
                    minimumMovement=if(h>w) 0.025 else 0.035
                )
                val debugMovingAircraftLive = IndicatorMovingAircraftPolicy.isCandidate(
                    detectorLive=state.isLive,
                    sceneScore=state.sceneScore,
                    planeScore=state.planeScore,
                    multiplierVisualScore=state.multiplierVisualScore,
                    planeMotionScore=state.planeMotionScore,
                    chartAppearanceFloor=debugChartFloor
                )
                val debugVisualLive = !endConfirmed && (debugTextLive || debugVisualMultiplierLive || debugMovingAircraftLive)
                val debugTrend = changeTrend(indicatorChanges, frameNowMs)
                val debugTrendHistory = indicatorChanges.filter { frameNowMs - it.first <= 2_200L }
                val debugTrendHistorySpanMs = if (debugTrendHistory.size >= 2) {
                    debugTrendHistory.last().first - debugTrendHistory.first().first
                } else {
                    0L
                }
                val debugCandidate = (debugTrend * 0.36 + central * 0.24 +
                    state.planeScore.coerceIn(0.0, 1.0) * 0.18 +
                    lastMove.coerceIn(0.0, 1.0) * 0.22).coerceIn(0.0, 1.0)
                val debugBaselineReady = indicatorBaselineStartedAtMs > 0L &&
                    frameNowMs - indicatorBaselineStartedAtMs >= 450L &&
                    indicatorBaseline.isNotEmpty()
                val debugElapsed = if (indicatorRoundActive && indicatorRoundStartedAtMs > 0L) {
                    frameNowMs - indicatorRoundStartedAtMs
                } else {
                    0L
                }
                val debugIndependentSignals =
                    (if (debugTrend >= 0.54) 1 else 0) +
                    (if (central >= 0.08) 1 else 0) +
                    (if (state.planeScore >= 0.08) 1 else 0) +
                    (if (lastMove >= 0.07) 1 else 0)
                val debugPhase = when {
                    endConfirmed -> "END"
                    indicatorPreDetected -> "PRE_FLY_AWAY"
                    indicatorRoundActive -> "LIVE_ROUND"
                    debugVisualLive -> "LIVE_CANDIDATE"
                    else -> "WAITING"
                }
                sendBroadcast(
                    Intent(ACTION_DEBUG_FRAME)
                        .setPackage(packageName)
                        .putExtra("debugFrameElapsedMs", frameNowMs)
                        .putExtra("roundElapsedMs", debugElapsed)
                        .putExtra("phase", debugPhase)
                        .putExtra("visualLive", debugVisualLive)
                        .putExtra("planePresent", planePresent)
                        .putExtra("planeXNorm", if (planePresent) state.planeX / w else Float.NaN)
                        .putExtra("planeYNorm", if (planePresent) state.planeY / h else Float.NaN)
                        .putExtra("aircraftBehaviour", state.planeMotionScore)
                        .putExtra("movement", lastMove)
                        .putExtra("trend", debugTrend)
                        .putExtra("central", central)
                        .putExtra("multiplierSignal", state.multiplierVisualScore)
                        .putExtra("endConfirmed", endConfirmed)
                        .putExtra("detectorLive", state.isLive)
                        .putExtra("visualLive", debugVisualLive)
                        .putExtra("liveCandidate", debugVisualLive)
                        .putExtra("liveStableHits", indicatorLiveHits)
                        .putExtra("liveMissHits", indicatorNoLiveSinceMs.takeIf { it > 0L }?.let {
                            ((frameNowMs - it) / 180L).toInt()
                        } ?: 0)
                        .putExtra("liveConfidence", state.sceneScore)
                        .putExtra("identityConfirmed", debugTextLive || debugVisualMultiplierLive)
                        .putExtra("ocrLiveCandidate", debugTextLive)
                        .putExtra("visualMultiplierCandidate", liveMultiplierGlyphDetector.lastRawCandidate)
                        .putExtra("visualMultiplierConfirmed", debugVisualMultiplierLive)
                        .putExtra("movingAircraftLiveCandidate", debugMovingAircraftLive)
                        .putExtra("roundArmSource", indicatorRoundArmSource)
                        .putExtra("planeScore", state.planeScore)
                        .putExtra("sceneScore", state.sceneScore)
                        .putExtra("multiplierVisualScore", state.multiplierVisualScore)
                        .putExtra("roundActive", indicatorRoundActive)
                        .putExtra("monitoringActive", indicatorMonitoringActive)
                        .putExtra("monitoringActivationCount", detector.activationCountForTest)
                        .putExtra("roundStartNotificationCount", detector.roundStartCountForTest)
                        .putExtra("roundEndNotificationCount", detector.roundEndCountForTest)
                        .putExtra("indicatorFrames", indicatorFrames)
                        .putExtra("baselineSamples", indicatorBaseline.size)
                        .putExtra("flightProgress", if (planePresent) state.planeX.toDouble() / w else 0.0)
                        .putExtra("baselineScore", indicatorBaselineScore)
                        .putExtra("candidate", debugCandidate)
                        .putExtra("independentSignals", debugIndependentSignals)
                        // The current raw gate and the latched RED state are separate.
                        .putExtra("preEvidence", diagnosticPreEvidence)
                        .putExtra("warningLatched", indicatorPreDetected)
                        .putExtra("strongVisualSurge", diagnosticStrongVisualSurge)
                        .putExtra("lateFlightMultiSignal", diagnosticLateFlightMultiSignal)
                        .putExtra("lateFlightTrendContinuation", diagnosticLateFlightTrendContinuation)
                        .putExtra("strongShortRoundSignal", diagnosticStrongShortRoundSignal)
                        .putExtra("fastShortRoundSignal", diagnosticFastShortRoundSignal)
                        .putExtra("immediateFastShortRoundSignal", diagnosticImmediateFastShortRoundSignal)
                        .putExtra("terminalMotionSurge", diagnosticTerminalMotionSurge)
                        .putExtra("lateFlightRegion", diagnosticLateFlightRegion)
                        .putExtra("upRightEvidence", diagnosticUpRightEvidence)
                        .putExtra("baselineReady", diagnosticBaselineReady)
                        .putExtra("aboveRoundBaseline", diagnosticAboveRoundBaseline)
                        .putExtra("evidenceCount", diagnosticEvidenceCount)
                        .putExtra("pairedEvidence", diagnosticPairedEvidence)
                        .putExtra("gateRoundElapsedMs", diagnosticRoundElapsedMs)
                        .putExtra("preHold", preHold)
                        .putExtra("warningScoringActive", indicatorRoundActive)
                        .putExtra("warningPathReady", indicatorRoundActive && debugBaselineReady)
                        .putExtra("trendCheck", debugTrend >= 0.54)
                        .putExtra("trendHistorySamples", debugTrendHistory.size)
                        .putExtra("trendHistorySpanMs", debugTrendHistorySpanMs)
                        .putExtra("baselineRiseCheck", debugBaselineReady &&
                            debugCandidate - indicatorBaselineScore >= 0.015)
                        .putExtra("candidateScoreCheck", debugCandidate >= 0.18)
                        .putExtra("smoothedScoreCheck", indicatorPreScore >= 0.24)
                        .putExtra("corroborationCheck", debugIndependentSignals >= 2)
                        .putExtra("sustainedCheck", indicatorPreDetected)
                        .putExtra("requiredConfirmations", 2)
                        .putExtra("smoothedPreScore", indicatorPreScore)
                        .putExtra("baselineRise", debugCandidate - indicatorBaselineScore)
                        .putExtra("captureFrames", captureFrames)
                        .putExtra("processedFrames", processedFrames)
                        .putExtra("captureFrameErrors", framePipelineErrors)
                        .putExtra("frameProcessingMs", (SystemClock.elapsedRealtime() - frameProcessingStartedAtMs).coerceAtLeast(0L))
                )
            }
        }
    }

    private fun startRound(w:Int,h:Int,density:Int){
        round=nextRound++
        roundFrames=0
        liveConfirmHits=0
        missing=0
        liveMisses=0
        preScore=0.0
        preHold=0
        endingMultiplier=""
        lastEndingCandidate=""
        endingMultiplierHits=0
        stableEndingFrames=0
        stableEndingSinceMs=0L
        lastRedRead=0L
        lastPlaneX=Float.NaN
        lastPlaneY=Float.NaN
        lastPlaneDx=0f
        lastPlaneDy=0f
        lastPlaneObservedAtMs=0L
        planeSeenInRound=false
        planeMissingSinceMs=0L
        recentChanges.clear()
        recorder=RoundVideoRecorder(projection!!,this)
        val file=recorder?.start(w,h,density)
        recording=file!=null
        if(recording)publish("RECORDING ROUND $round",false,"Aviator live screen detected — recording started automatically.")
        else publish("LIVE SCREEN DETECTED",false,"Aviator live screen detected, but video recorder could not start.")
    }

    private fun finishRound(){
        if(!recording)return
        val savedRound=round
        val savedEnding=endingMultiplier
        val file=try { recorder?.stop() } catch (_:Throwable) { null }
        recorder=null
        recording=false
        round=0
        missing=0
        liveMisses=0
        liveConfirmHits=0
        roundFrames=0
        preHold=0
        preScore=0.0
        lastPlaneX=Float.NaN
        lastPlaneY=Float.NaN
        planeSeenInRound=false
        planeMissingSinceMs=0L
        endingMultiplier=""
        lastEndingCandidate=""
        endingMultiplierHits=0
        stableEndingFrames=0
        stableEndingSinceMs=0L
        val savedPath=file?.absolutePath?:""
        publish("ROUND $savedRound END CONFIRMED — SAVING",false,
            "Round ended: FLEW AWAY / plane disappearance plus a stable red final multiplier. Next-round detection remains active.")
        val previous=store.all()
        try {
            store.add(RoundRecord(savedRound,savedEnding,savedPath,0.0,0.0,
                if(savedPath.isNotBlank()) "Round video finalized; visual analysis pending." else "Round detected, but video finalization failed."))
            publish("ROUND $savedRound SAVED — ANALYSIS PENDING",false,
                if(savedPath.isNotBlank()) "Round $savedRound video saved; analysis queued in the background."
                else "Round $savedRound was registered, but its video file could not be finalized.")
        } catch (e:Throwable) {
            publish("ROUND $savedRound SAVE ERROR",false,"Could not persist round $savedRound: ${e.javaClass.simpleName}")
            return
        }
        analysisHandler.post{
            val analysis=if(file!=null) videoAnalyser.analyse(file,previous)
            else VideoAnalysis(0.0,0.0,"","No video file was produced.")
            val finalMultiplier=if(savedEnding.isNotBlank())savedEnding else analysis.redEndMultiplier
            val statement="Difference earlier → pre-fly-away: %.0f%%. Pre-fly-away visual consistency against recorded rounds: %.0f%%. %s".format(analysis.difference,analysis.preSimilarity,analysis.statement)
            try {
                store.add(RoundRecord(savedRound,finalMultiplier,savedPath,analysis.difference,analysis.preSimilarity,statement,analysis.behaviourSignature))
                publish("ROUND $savedRound SAVED",false,statement)
            } catch (e:Throwable) {
                publish("ROUND $savedRound SAVED — ANALYSIS UPDATE FAILED",false,
                    "The saved-round entry was retained; analysis update failed: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun changeTrend(history:ArrayDeque<Pair<Long,Double>>,nowMs:Long):Double{
        if(history.size<4)return 0.0
        val a=history.filter{nowMs-it.first<=2200L}
        if(a.size<4)return 0.0
        val first=a.first().first
        val last=a.last().first
        if(last-first<500L)return 0.0
        val split=first+(last-first)/2L
        val early=a.filter{it.first<=split}.map{it.second}
        val late=a.filter{it.first>split}.map{it.second}
        if(early.isEmpty() || late.isEmpty())return 0.0
        val earlyMean=early.average()
        val lateMean=late.average()
        return ((lateMean-earlyMean)/max(0.012,earlyMean+0.012)+0.5).coerceIn(0.0,1.0)
    }

    private fun centralChange(a:Bitmap?,b:Bitmap):Double{
        if(a==null)return 0.0
        val x0=(b.width*0.20).toInt();val x1=(b.width*0.80).toInt()
        val y0=(b.height*0.08).toInt();val y1=(b.height*0.52).toInt()
        var total=0;var n=0
        for(y in y0 until y1 step 9)for(x in x0 until x1 step 9){
            val ca=a.getPixel(x,y);val cb=b.getPixel(x,y)
            total+=abs(((ca shr 16)and 255)-((cb shr 16)and 255))
            total+=abs(((ca shr 8)and 255)-((cb shr 8)and 255))
            total+=abs((ca and 255)-(cb and 255));n+=3
        }
        return (total.toDouble()/max(1,n*255)*7.0).coerceIn(0.0,1.0)
    }

    private fun frameDifference(a:Bitmap,b:Bitmap):Double{
        val sx=12;val sy=9
        var total=0;var n=0
        for(j in 0 until sy)for(i in 0 until sx){
            val x=i*(b.width-1)/(sx-1);val y=j*(b.height-1)/(sy-1)
            val ca=a.getPixel(x,y);val cb=b.getPixel(x,y)
            total+=abs(((ca shr 16)and 255)-((cb shr 16)and 255))
            total+=abs(((ca shr 8)and 255)-((cb shr 8)and 255))
            total+=abs((ca and 255)-(cb and 255));n+=3
        }
        return total.toDouble()/max(1,n*255)
    }

    private fun publish(status:String,pre:Boolean,statement:String){
        if(status==lastPublishedStatus && pre==lastPublishedPre && statement==lastPublishedStatement) return
        lastPublishedStatus=status
        lastPublishedPre=pre
        lastPublishedStatement=statement
        if(status!=lastLoggedStatus){
            val stamp=SimpleDateFormat("HH:mm:ss",Locale.US).format(Date())
            overlayEvents.addLast("$stamp  $status")
            while(overlayEvents.size>6) overlayEvents.removeFirst()
            lastLoggedStatus=status
        } else if(status.contains("SAVED") && statement.isNotBlank() &&
            (overlayEvents.isEmpty() || !overlayEvents.last().contains("analysis complete",true))) {
            val stamp=SimpleDateFormat("HH:mm:ss",Locale.US).format(Date())
            if(status=="ROUND $round SAVED") {
                overlayEvents.addLast("$stamp  Round analysis complete")
                while(overlayEvents.size>6) overlayEvents.removeFirst()
            }
        }
        main.post{
            overlay?.text=buildOverlayText(status,pre)
            overlay?.textSize=overlayTextSize
            overlay?.setTextColor(0xFFFFFFFF.toInt())
            overlay?.setBackgroundColor(
            when {
                pre -> 0xFFE53935.toInt()
                indicatorMonitoringActive || indicatorRoundActive || recording -> 0xFF2E7D32.toInt()
                else -> 0xE6202124.toInt()
            }
        )
        }
        sendBroadcast(Intent(ACTION_STATUS)
            .putExtra(EXTRA_STATUS,status)
            .putExtra(EXTRA_STATEMENT,statement)
            .putExtra(EXTRA_RED,pre)
            .putExtra(EXTRA_ROUNDS,store.all().size)
            .putExtra(EXTRA_EVENT_ELAPSED_MS,SystemClock.elapsedRealtime()))
    }

    private fun buildOverlayText(status:String,pre:Boolean):String {
        val marker=when {
            pre -> "● 🔴 "
            indicatorMonitoringActive || indicatorRoundActive || recording -> "● 🟢 "
            else -> "● "
        } + if(recording) "REC " else ""
        if(!overlayExpanded) return marker+status+"\nTap to expand · pinch to resize"
        val history=overlayEvents.toList().takeLast(5).joinToString("\n")
        val current=if(history.isBlank()) "Waiting for Aviator screen confirmation" else history
        val recordingLine=if(recording) "Recorder: ON · Round $round · Frames $roundFrames" else "Recorder: OFF"
        val multiplier=if(endingMultiplier.isBlank()) "Final multiplier: reading / not confirmed" else "Final multiplier: $endingMultiplier"
        val analysis=if(status.contains("ANALYSIS PENDING")) "Analysis: queued" else if(status.contains("analysis complete",true) || status.contains("SAVED",true)) "Analysis: processing / saved" else "Analysis: waiting for round end"
        return "$marker$status\n$recordingLine\n$multiplier\n$analysis\n— Recent activity (oldest → newest) —\n$current\nDrag to move · tap to collapse · pinch to resize"
    }

    private fun retirePreviewBitmap(bitmap: Bitmap?, delayMs: Long = 1_500L) {
        if (bitmap == null) return
        // ImageView/BitmapDrawable can still be referenced by a pending display
        // traversal after setImageBitmap(). Never recycle the previous frame in
        // the same UI turn; retire it only after several display frames.
        main.postDelayed({
            if (previewBitmap !== bitmap && !bitmap.isRecycled) {
                try { bitmap.recycle() } catch (_: Throwable) {}
            }
        }, delayMs)
    }

    private fun updateLivePreview(frame:Bitmap){
        // The emulator replay deliberately hides the overlay. Avoid creating
        // preview bitmaps when no ImageView is attached.
        if (preview == null || overlayContainer == null) return
        val now=System.currentTimeMillis()
        // Refresh the optional live preview less often to reduce UI/bitmap overhead.
        if(now-lastPreviewUpdate<300L)return
        lastPreviewUpdate=now
        val copy=try{Bitmap.createScaledBitmap(frame,previewWidth,previewHeight,true)}catch(_:Throwable){return}
        main.post{
            val image = preview
            if (image == null || overlayContainer == null) {
                copy.recycle()
                return@post
            }
            val old=previewBitmap
            previewBitmap=copy
            image.setImageBitmap(copy)
            if(old!==copy) retirePreviewBitmap(old)
        }
    }

    private fun hideDebugOverlay(){
        val oldPreview = previewBitmap
        try { preview?.setImageDrawable(null) } catch (_: Throwable) {}
        try { overlayContainer?.let { wm?.removeView(it) } } catch (_:Throwable) {}
        overlayContainer=null
        overlay=null
        preview=null
        previewBitmap=null
        retirePreviewBitmap(oldPreview, 750L)
        sendBroadcast(Intent(ACTION_DEBUG_OVERLAY_HIDDEN).setPackage(packageName))
    }

    private fun showOverlay(){
        wm=getSystemService(WINDOW_SERVICE) as WindowManager
        val panel=LinearLayout(this)
        panel.orientation=LinearLayout.VERTICAL
        panel.setBackgroundColor(0xE6202124.toInt())
        val titleBar=LinearLayout(this)
        titleBar.orientation=LinearLayout.HORIZONTAL
        titleBar.gravity=Gravity.CENTER_VERTICAL
        val title=TextView(this)
        title.text="Fly Away Indicator"
        title.textSize=14f
        title.setTextColor(0xFFFFFFFF.toInt())
        title.setPadding(10,6,10,6)
        title.layoutParams=LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f)
        val close=TextView(this)
        close.text="✕"
        close.textSize=22f
        close.gravity=Gravity.CENTER
        close.setTextColor(0xFFFFFFFF.toInt())
        close.contentDescription="Hide floating display"
        close.setPadding(14,5,14,5)
        close.isClickable=true
        close.isFocusable=true
        titleBar.addView(title)
        titleBar.addView(close)
        val image=ImageView(this)
        image.scaleType=ImageView.ScaleType.FIT_CENTER
        image.setBackgroundColor(0xFF101010.toInt())
        image.layoutParams=LinearLayout.LayoutParams(previewWidth,previewHeight)
        val label=TextView(this)
        label.text="● WAITING FOR AVIATOR\nLIVE CAPTURE PREVIEW — waiting for first frame\nDrag to move · tap to hide/show preview · pinch to resize"
        label.textSize=overlayTextSize
        label.setTextColor(0xFFFFFFFF.toInt())
        label.setPadding(10,8,10,8)
        panel.addView(titleBar)
        panel.addView(image)
        panel.addView(label)
        val lp=WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT)
        lp.gravity=Gravity.TOP or Gravity.START
        lp.x=overlayPrefs.getInt("x",24).coerceAtLeast(0)
        lp.y=overlayPrefs.getInt("y",80).coerceAtLeast(0)
        close.setOnClickListener{
            try { image.setImageDrawable(null) } catch (_: Throwable) {}
            try { wm?.removeView(panel) } catch (_:Throwable) {}
            overlayContainer=null
            overlay=null
            preview=null
            val oldPreview = previewBitmap
            previewBitmap = null
            retirePreviewBitmap(oldPreview, 750L)
        }
        panel.setOnTouchListener{_,e->when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                touchDownX=e.rawX;touchDownY=e.rawY;touchStartX=lp.x;touchStartY=lp.y;touchMoved=false
                true
            }
            MotionEvent.ACTION_POINTER_DOWN->{
                if(e.pointerCount>=2){
                    pinchStartDistance=pointerDistance(e)
                    pinchStartSize=previewWidth.toFloat()
                }
                true
            }
            MotionEvent.ACTION_MOVE->{
                if(e.pointerCount>=2 && pinchStartDistance>0f){
                    val distance=pointerDistance(e)
                    if(distance>0f){
                        val scale=(distance/pinchStartDistance).coerceIn(0.65f,1.7f)
                        previewWidth=(pinchStartSize*scale).toInt().coerceIn(120,420)
                        previewHeight=(previewWidth*resources.displayMetrics.heightPixels.toFloat()/resources.displayMetrics.widthPixels.toFloat()).toInt().coerceIn(180,760)
                        image.layoutParams=LinearLayout.LayoutParams(previewWidth,previewHeight)
                        previewWidth=previewWidth
                        previewHeight=previewHeight
                        previewBitmap?.let{bmp->
                            val resized=try{Bitmap.createScaledBitmap(bmp,previewWidth,previewHeight,true)}catch(_:Throwable){null}
                            if(resized!=null){
                                previewBitmap=resized
                                image.setImageBitmap(resized)
                                if(resized!==bmp) retirePreviewBitmap(bmp)
                            }
                        }
                        panel.requestLayout()
                        overlayPrefs.edit().putInt("preview_width",previewWidth).putInt("preview_height",previewHeight).apply()
                        touchMoved=true
                    }
                }else if(e.pointerCount==1){
                    val dx=e.rawX-touchDownX;val dy=e.rawY-touchDownY
                    if(kotlin.math.abs(dx)>6 || kotlin.math.abs(dy)>6) touchMoved=true
                    lp.x=(touchStartX+dx.toInt()).coerceAtLeast(0)
                    lp.y=(touchStartY+dy.toInt()).coerceAtLeast(0)
                    wm?.updateViewLayout(panel,lp)
                }
                true
            }
            MotionEvent.ACTION_POINTER_UP->{pinchStartDistance=0f;true}
            MotionEvent.ACTION_UP->{
                if(!touchMoved){
                    val visible=image.visibility==android.view.View.VISIBLE
                    image.visibility=if(visible) android.view.View.GONE else android.view.View.VISIBLE
                    label.text=buildOverlayText(if(recording) "RECORDING ROUND $round" else "WAITING FOR AVIATOR",indicatorPreDetected)
                    if(!visible) label.text=label.text.toString()+"\nLive preview: actual captured screen"
                }
                overlayPrefs.edit().putInt("x",lp.x).putInt("y",lp.y).apply()
                pinchStartDistance=0f
                true
            }
            else->true
        }}
        wm?.addView(panel,lp)
        overlayContainer=panel
        overlay=label
        preview=image
        previewWidth=overlayPrefs.getInt("preview_width",previewWidth).coerceIn(120,420)
        previewHeight=overlayPrefs.getInt("preview_height",previewHeight).coerceIn(180,760)
        image.layoutParams=LinearLayout.LayoutParams(previewWidth,previewHeight)
    }

    private fun pointerDistance(e:MotionEvent):Float{
        if(e.pointerCount<2)return 0f
        val dx=e.getX(0)-e.getX(1)
        val dy=e.getY(0)-e.getY(1)
        return kotlin.math.sqrt(dx*dx+dy*dy)
    }

    private fun notification():Notification{
        val nm=getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("scan","Fly Away Indicator",NotificationManager.IMPORTANCE_LOW))
        val restoreIntent=Intent(this,ScreenMonitorService::class.java).setAction(ACTION_SHOW_OVERLAY)
        val restorePending=PendingIntent.getService(
            this, 701, restoreIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this,"scan")
            .setContentTitle("Fly Away Indicator")
            .setContentText("Monitoring Aviator live screen · tap to show floating display")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(restorePending)
            .setOngoing(true)
            .build()
    }

    override fun onTaskRemoved(rootIntent:Intent?){
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy(){
        try{finishRound()}catch(_:Throwable){}
        detector.stopMonitoring()
        liveMultiplierGlyphDetector.reset()
        indicatorMonitoringActive=false
        reader?.close();reader=null;projection?.stop();projection=null
        recorder?.release();recorder=null
        lastFrame?.recycle();lastFrame=null
        redReader.close()
        textVerifier.close()
        try { preview?.setImageDrawable(null) } catch (_: Throwable) {}
        overlayContainer?.let{wm?.removeView(it)};overlayContainer=null;overlay=null;preview=null
        // Let the platform release the detached view's bitmap after service teardown;
        // immediate recycle can race a final software-canvas draw on Android 8.1.
        previewBitmap=null
        thread.quitSafely()
        if(::analysisThread.isInitialized) analysisThread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent:Intent?):IBinder?=null
}
