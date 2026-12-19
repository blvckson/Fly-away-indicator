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
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

class ScreenMonitorService : Service() {
    private data class CapturedFrame(
        val bitmap: Bitmap,
        val width: Int,
        val height: Int,
        val densityDpi: Int,
        val capturedAtElapsedMs: Long
    )

    companion object {
        const val ACTION_STATUS="com.blvckson.flyawayindicator.STATUS"
        const val ACTION_DEBUG_FRAME="com.blvckson.flyawayindicator.DEBUG_FRAME"
        const val ACTION_DEBUG_HIDE_PREVIEW="com.blvckson.flyawayindicator.DEBUG_HIDE_PREVIEW"
        const val ACTION_DEBUG_HIDE_OVERLAY="com.blvckson.flyawayindicator.DEBUG_HIDE_OVERLAY"
        const val ACTION_DEBUG_OVERLAY_HIDDEN="com.blvckson.flyawayindicator.DEBUG_OVERLAY_HIDDEN"
        const val EXTRA_STATUS="status"
        const val EXTRA_STATEMENT="statement"
        const val EXTRA_ROUNDS="rounds"
        const val EXTRA_RED="red"
        const val EXTRA_EVENT_ELAPSED_MS="event_elapsed_ms"
        const val EXTRA_EVENT_PROCESSED_ELAPSED_MS="event_processed_elapsed_ms"
        const val EXTRA_EVENT_QUEUE_DELAY_MS="event_queue_delay_ms"
        const val EXTRA_EVENT_PROCESSING_MS="event_processing_ms"
        const val EXTRA_EVENT_UI_UPDATED_ELAPSED_MS="event_ui_updated_elapsed_ms"
        const val ACTION_SHOW_OVERLAY="com.blvckson.flyawayindicator.SHOW_OVERLAY"
    }

    private var projection: MediaProjection?=null
    private var reader:ImageReader?=null
    private var recorder:RoundVideoRecorder?=null
    private val detector=LiveScreenDetector()
    private val textVerifier=AviatorTextVerifier()
    private val multiplierBehaviourTracker=MultiplierBehaviourTracker()
    // Cached OCR geometry is sampled from live frames between OCR callbacks, so a fast visual change is not delayed by the OCR cadence.
    private var lastMultiplierAppearanceSampleElapsedMs=0L
    private val multiplierProgressTracker=AviatorMultiplierProgressTracker()
    private val sceneAppearanceTracker=AviatorSceneAppearanceTracker()
    private val indicatorPhaseMachine=IndicatorPhaseMachine()
    private val indicatorRoundEndDetector=IndicatorRoundEndDetector()
    private val indicatorReacquisitionGate=IndicatorReacquisitionGate(requiredStableFrames=2)
    private val indicatorEvidenceContinuity=IndicatorEvidenceContinuity()
    private val videoAnalyser=VideoRoundAnalyser()
    private lateinit var analysisThread:HandlerThread
    private lateinit var analysisHandler:Handler
    private var nextRound=1
    private val redReader=RedMultiplierReader()
    private lateinit var store:RoundRecordStore
    private val thread=HandlerThread("FlyAwayCapture",Process.THREAD_PRIORITY_DISPLAY)
    private lateinit var handler:Handler
    private val frameAnalysisThread=HandlerThread("FlyAwayFrameAnalysis",Process.THREAD_PRIORITY_DISPLAY)
    private lateinit var frameAnalysisHandler:Handler
    private lateinit var frameQueue:LatestFrameQueue<CapturedFrame>
    private lateinit var main:Handler
    private var overlay:TextView?=null
    @Volatile private var preview:ImageView?=null
    private var overlayContainer:LinearLayout?=null
    private var previewBitmap:Bitmap?=null
    @Volatile private var previewVisible=false
    private var lastPreviewUpdate=0L
    private var previewWidth=220
    private var previewHeight=390
    private var wm:WindowManager?=null
    private val overlayEvents=ArrayDeque<String>()
    private var lastLoggedStatus=""
    private var lastPublishedStatus=""
    private var lastPublishedStatement=""
    private var lastPublishedPre=false
    // Monotonic guard prevents an older queued status from overwriting a newer one.
    private val statusUiSequence = AtomicLong(0L)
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
    private val indicatorChanges=ArrayDeque<Double>()
    private val indicatorBaseline=ArrayDeque<Double>()
    private var indicatorRoundActive=false
    private var indicatorPreScore=0.0
    private var indicatorPreHold=0
    private var indicatorPreDetected=false
    private var indicatorFrames=0
    private var indicatorBaselineScore=0.0
    private var indicatorLastFrameAtMs=0L
    private var indicatorRoundStartedAtMs=0L
    private var indicatorWasLongRound=false
    private var indicatorStartPlaneX=Float.NaN
    private var indicatorStartPlaneY=Float.NaN
    private var indicatorFlightProgress=0.0
    private var lastIndicatorSignalReport="Signal indices /100 — awaiting first live-round sample."
    private var lastVisualObservationReport="Visual observations: waiting for first live-round frame."
    private var lastVisualObservationAtMs=0L
    private var latchedRedSignalReport=""
    // Debug-build-only telemetry for round replay and capture-pipeline health.
    private var lastDebugFrameBroadcastAtMs=0L
    @Volatile private var capturedFrameCount=0L
    @Volatile private var processedFrameCount=0L
    @Volatile private var captureFrameErrors=0L
    @Volatile private var processingFrameErrors=0L
    @Volatile private var lastFrameProcessingDurationMs=0L
    @Volatile private var lastFrameQueueDelayMs=0L
    @Volatile private var lastFrameProcessingStartedAtElapsedMs=0L
    private var indicatorRedCapturedAtElapsedMs=0L
    private var indicatorRedProcessedAtElapsedMs=0L
    private var indicatorRedQueueDelayMs=0L
    private var indicatorRedProcessingMs=0L
    @Volatile private var lastCaptureFrameError=""
    @Volatile private var lastProcessingFrameError=""
    private val debugCommandReceiver=object : android.content.BroadcastReceiver(){
        override fun onReceive(context:android.content.Context?,intent:Intent?){
            if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)==0) return
            when (intent?.action) {
                ACTION_DEBUG_HIDE_PREVIEW -> main.post {
                    previewVisible=false
                    preview?.visibility=android.view.View.GONE
                }
                ACTION_DEBUG_HIDE_OVERLAY -> main.post { hideDebugOverlay() }
            }
        }
    }

    override fun onCreate(){
        super.onCreate()
        store=RoundRecordStore(this)
        nextRound=(store.all().maxOfOrNull{it.round}?:0)+1
        analysisThread=HandlerThread("FlyAwayRoundAnalysis",Process.THREAD_PRIORITY_BACKGROUND)
        analysisThread.start()
        analysisHandler=Handler(analysisThread.looper)
        thread.start()
        handler=Handler(thread.looper)
        frameAnalysisThread.start()
        frameAnalysisHandler=Handler(frameAnalysisThread.looper)
        frameQueue=LatestFrameQueue(
            scheduleDrain = { drain ->
                if (!frameAnalysisHandler.post { drain() }) {
                    throw IllegalStateException("Frame-analysis handler is not accepting work.")
                }
            },
            discard = { captured -> captured.bitmap.recycle() },
            process = { captured ->
                val startedAt=SystemClock.elapsedRealtime()
                lastFrameProcessingStartedAtElapsedMs=startedAt
                lastFrameQueueDelayMs=(startedAt-captured.capturedAtElapsedMs).coerceAtLeast(0L)
                try {
                    updateLivePreview(captured.bitmap)
                    processFrame(
                        captured.bitmap,captured.width,captured.height,captured.densityDpi,
                        captured.capturedAtElapsedMs
                    )
                    processedFrameCount++
                } finally {
                    lastFrameProcessingDurationMs=
                        (SystemClock.elapsedRealtime()-startedAt).coerceAtLeast(0L)
                }
            },
            onFailure = { failure ->
                processingFrameErrors++
                lastProcessingFrameError=
                    "${failure.javaClass.simpleName}: ${failure.message.orEmpty()}".take(160)
            }
        )
        main=Handler(Looper.getMainLooper())
        val debugFilter = android.content.IntentFilter(ACTION_DEBUG_HIDE_PREVIEW).apply {
            addAction(ACTION_DEBUG_HIDE_OVERLAY)
        }
        registerReceiver(debugCommandReceiver,debugFilter)
        overlayTextSize=overlayPrefs.getFloat("text_size",13f).coerceIn(10f,24f)
        overlayExpanded=overlayPrefs.getBoolean("expanded",true)
        showOverlay()
    }

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        startForeground(7,notification())
        if (intent?.action == ACTION_DEBUG_HIDE_OVERLAY) {
            if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0) {
                hideDebugOverlay()
            }
            return START_STICKY
        }
        if(intent?.action==ACTION_SHOW_OVERLAY){
            if(overlayContainer==null) showOverlay()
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

    private fun hideDebugOverlay() {
        // This is invoked only from a debug-build-only action. It removes the
        // floating UI panel without stopping MediaProjection or the frame pipeline.
        val panel = overlayContainer
        if (panel != null) {
            try { wm?.removeView(panel) } catch (_: Throwable) {}
        }
        previewVisible = false
        overlayContainer = null
        overlay = null
        preview = null
        sendBroadcast(Intent(ACTION_DEBUG_OVERLAY_HIDDEN).setPackage(packageName))
    }

    private fun startCapture(){
        if(reader!=null || projection==null)return
        val metrics=resources.displayMetrics
        val w=metrics.widthPixels
        val h=metrics.heightPixels
        val densityDpi=metrics.densityDpi
        reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,3)
        reader!!.setOnImageAvailableListener({ir->
            var image:android.media.Image?=null
            var rawBitmap:Bitmap?=null
            var frameBitmap:Bitmap?=null
            try{
                image=ir.acquireLatestImage() ?: return@setOnImageAvailableListener
                // Capture time is recorded immediately after ImageReader delivery,
                // before bitmap copying or waiting for the analysis worker.
                val captureTimestampElapsedMs=SystemClock.elapsedRealtime()
                val plane=image.planes[0]
                val row=plane.rowStride
                val stride=plane.pixelStride
                val padded=w+(row-stride*w)/stride
                rawBitmap=Bitmap.createBitmap(padded,h,Bitmap.Config.ARGB_8888)
                plane.buffer.rewind()
                rawBitmap!!.copyPixelsFromBuffer(plane.buffer)

                val readyBitmap=if(padded==w){
                    rawBitmap!!.also { rawBitmap=null }
                }else{
                    Bitmap.createBitmap(rawBitmap!!,0,0,w,h).also {
                        rawBitmap!!.recycle()
                        rawBitmap=null
                    }
                }
                frameBitmap=readyBitmap
                capturedFrameCount++
                // Debug-only raw ImageReader telemetry separates a black source
                // display from a bitmap/stride conversion error. This is sampled
                // before detector processing and does not affect frame ownership.
                if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
                    (capturedFrameCount <= 12L || capturedFrameCount % 60L == 0L)
                ) {
                    val centerX = (readyBitmap.width / 2).coerceIn(0, readyBitmap.width - 1)
                    val centerY = (readyBitmap.height / 2).coerceIn(0, readyBitmap.height - 1)
                    val centerPixel = readyBitmap.getPixel(centerX, centerY)
                    val sampleLuma = debugSampledLuminance(readyBitmap)
                    android.util.Log.i(
                        "REAL_AVIATOR_RAW_CAPTURE",
                        "n=$capturedFrameCount image=${image.width}x${image.height} " +
                            "reader=${w}x${h} bitmap=${readyBitmap.width}x${readyBitmap.height} " +
                            "rowStride=$row pixelStride=$stride padded=$padded " +
                            "center=0x${Integer.toHexString(centerPixel)} meanLuma=$sampleLuma"
                    )
                }
                val captured=CapturedFrame(
                    bitmap=readyBitmap,
                    width=w,
                    height=h,
                    densityDpi=densityDpi,
                    capturedAtElapsedMs=captureTimestampElapsedMs
                )
                // Ownership transfers to the bounded queue; the capture callback can
                // close the Image immediately instead of waiting for OCR and scoring.
                frameBitmap=null
                frameQueue.offer(captured)
            }catch(failure:Throwable){
                captureFrameErrors++
                lastCaptureFrameError=
                    "${failure.javaClass.simpleName}: ${failure.message.orEmpty()}".take(160)
            }finally{
                frameBitmap?.recycle()
                rawBitmap?.recycle()
                image?.close()
            }
        },handler)
        projection?.createVirtualDisplay(
            "FlyAwayAnalysis",w,h,densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader!!.surface,null,handler
        )
    }

    private fun processFrame(
        frame:Bitmap,w:Int,h:Int,density:Int,capturedAtElapsedMs:Long
    ){
        textVerifier.inspect(frame)
        val textEvidence=textVerifier.evidence()
        var multiplierProgress=multiplierProgressTracker.observe(
            textEvidence.multiplierValue,textEvidence.observedAtMillis
        )
        // OCR locates the multiplier box, but OCR itself can take hundreds of
        // milliseconds on Android 8.1. Re-sample that cached, fresh geometry from
        // the captured frame at a bounded cadence so appearance changes are scored
        // on the frame where they occur, not on the next OCR callback.
        val multiplierTextAgeMs=System.currentTimeMillis()-textEvidence.observedAtMillis
        val multiplierBoundsFresh=textEvidence.multiplierPresent &&
            textEvidence.multiplierBounds?.isValid()==true &&
            textEvidence.observedAtMillis>0L &&
            // Keep the last valid multiplier box through brief OCR stalls on
            // very short rounds; the screen/round gates below still reject result UI.
            multiplierTextAgeMs in 0L..10_000L &&
            !textEvidence.endConfirmed &&
            !textEvidence.waitingForNextRoundPresent &&
            !textEvidence.winBannerPresent
        val multiplierSampleDue=multiplierBoundsFresh &&
            (lastMultiplierAppearanceSampleElapsedMs==0L ||
                capturedAtElapsedMs-lastMultiplierAppearanceSampleElapsedMs>=100L)
        var multiplierBehaviour=when {
            !multiplierBoundsFresh -> {
                lastMultiplierAppearanceSampleElapsedMs=0L
                multiplierBehaviourTracker.clearCurrentSignal()
            }
            multiplierSampleDue -> {
                lastMultiplierAppearanceSampleElapsedMs=capturedAtElapsedMs
                val appearance=MultiplierAppearanceSampler.sample(frame,textEvidence.multiplierBounds)
                multiplierBehaviourTracker.observe(appearance,capturedAtElapsedMs)
            }
            else -> multiplierBehaviourTracker.currentState()
        }
        val state=detector.inspect(
            frame,textEvidence,multiplierBehaviour.samples,multiplierBehaviour.stabilityScore
        )
        val change=lastFrame?.let{frameDifference(it,frame)} ?: 0.0
        recentChanges.addLast(change)
        while(recentChanges.size>24)recentChanges.removeFirst()

        if(!state.planeX.isNaN() && !state.planeY.isNaN()){
            missing=0
            if(!lastPlaneX.isNaN()){
                val d=sqrt((state.planeX-lastPlaneX)*(state.planeX-lastPlaneX)+(state.planeY-lastPlaneY)*(state.planeY-lastPlaneY))
                lastMove=(lastMove*0.65+(d/(w*0.08)).coerceIn(0.0,1.0)*0.35)
            }
            lastPlaneX=state.planeX
            lastPlaneY=state.planeY
        }else missing++

        val central=centralChange(lastFrame,frame)
        val planePresent = !state.planeX.isNaN() && !state.planeY.isNaN()
        // The detector's verified identity latch survives occasional OCR misses;
        // ongoing live status is then sustained by aircraft and scene evidence.
        val visualLive = state.isLive &&
            multiplierBehaviour.samples >= 2 &&
            state.sceneScore >= 0.16 &&
            state.planeScore >= 0.08 &&
            state.multiplierVisualScore >= 0.07
        // Only sample the extra scene descriptors while a verified flight is
        // live (or its active round is resolving); avoid idle-screen CPU cost.
        var sceneAppearance=if(visualLive || indicatorPhaseMachine.isRoundActive)
            sceneAppearanceTracker.observe(frame) else AviatorSceneAppearance()

        // The aircraft/game detector already confirms consecutive live frames.
        // Use one phase controller so no second counter or OCR cooldown delays
        // BLACK -> GREEN, and so stale end-text cannot block the following round.
        // All round-relative timing and signal cadence use the frame's capture
        // timestamp, not the later time at which OCR/visual analysis finishes.
        val phaseNowMs=capturedAtElapsedMs
        val wallNowMs=System.currentTimeMillis()
        val roundResultLayoutVisible =
            AviatorRoundLayoutPolicy.isResultLayout(textEvidence, wallNowMs)
        val previousIndicatorPhase=indicatorPhaseMachine.phase
        val previousRoundStartGeneration=indicatorPhaseMachine.roundStartGeneration
        val previousRoundEndGeneration=indicatorPhaseMachine.roundEndGeneration
        val wasRoundActive=indicatorPhaseMachine.isRoundActive
        val wasAviatorScreenActive=indicatorPhaseMachine.isAviatorScreenActive
        val inferredRoundRestart=wasRoundActive && indicatorRoundEndDetector.observeFrame(
            phaseNowMs,wallNowMs,planePresent,textEvidence,
            state.planeX,state.planeY,w,h
        )
        val fallbackEndConfirmed=wasRoundActive && !inferredRoundRestart &&
            indicatorRoundEndDetector.isConfirmed(phaseNowMs,wallNowMs,textEvidence)
        val endConfirmed=inferredRoundRestart ||
            textEvidence.endConfirmed ||
            (fallbackEndConfirmed && (!visualLive || roundResultLayoutVisible))
        val aviatorScreenPresent=visualLive || endConfirmed ||
            textVerifier.isAviatorScreenVisible(wallNowMs)
        indicatorPhaseMachine.observeScreenPresence(aviatorScreenPresent,nowMs=phaseNowMs)
        val screenSessionEnded=wasAviatorScreenActive &&
            !indicatorPhaseMachine.isAviatorScreenActive
        indicatorPhaseMachine.observeLive(
            visualLive,endConfirmed,
            nowMs=phaseNowMs,
            displayNowMs=SystemClock.elapsedRealtime()
        )
        val roundStarted=indicatorPhaseMachine.roundStartGeneration!=previousRoundStartGeneration
        val roundEnded=indicatorPhaseMachine.roundEndGeneration!=previousRoundEndGeneration
        val currentIndicatorPhase=indicatorPhaseMachine.phase

        if(screenSessionEnded){
            // This is a confirmed screen-session expiry after the absence grace,
            // not an individual missed frame. Clear session-scoped trackers so the
            // next Aviator visit starts with a clean identity and round baseline.
            indicatorRoundEndDetector.reset()
            indicatorReacquisitionGate.reset()
            indicatorEvidenceContinuity.reset()
            indicatorRoundStartedAtMs=0L
            indicatorWasLongRound=false
            indicatorPreScore=0.0
            indicatorPreHold=0
            indicatorPreDetected=false
            indicatorFrames=0
            indicatorLastFrameAtMs=0L
            indicatorBaselineScore=0.0
            indicatorStartPlaneX=Float.NaN
            indicatorStartPlaneY=Float.NaN
            indicatorFlightProgress=0.0
            lastIndicatorSignalReport="Signal indices /100 — waiting for game screen."
            latchedRedSignalReport=""
            indicatorBaseline.clear()
            indicatorChanges.clear()
            recentChanges.clear()
            lastMove=0.0
            lastPlaneX=Float.NaN
            lastPlaneY=Float.NaN
            detector.resetTracking()
            multiplierBehaviourTracker.reset()
            lastMultiplierAppearanceSampleElapsedMs=0L
        }

        if(roundStarted){
            // Start fresh lifecycle helpers only for a genuinely new round. Seed
            // aircraft presence from this accepted live frame; do not reset on misses.
            indicatorRoundEndDetector.beginRound(
                planePresent,textEvidence.observedAtMillis,
                state.planeX,state.planeY,w,h
            )
            indicatorReacquisitionGate.reset()
            indicatorEvidenceContinuity.reset()
            indicatorRoundStartedAtMs=phaseNowMs
            indicatorRedCapturedAtElapsedMs=0L
            indicatorRedProcessedAtElapsedMs=0L
            indicatorRedQueueDelayMs=0L
            indicatorRedProcessingMs=0L
            indicatorWasLongRound=false
            indicatorPreScore=0.0
            indicatorPreHold=0
            indicatorPreDetected=false
            indicatorFrames=0
            indicatorLastFrameAtMs=0L
            indicatorBaselineScore=0.0
            indicatorStartPlaneX=if(planePresent) state.planeX else Float.NaN
            indicatorStartPlaneY=if(planePresent) state.planeY else Float.NaN
            indicatorFlightProgress=0.0
            lastIndicatorSignalReport="Signal indices /100 — collecting opening samples."
            latchedRedSignalReport=""
            indicatorBaseline.clear()
            indicatorChanges.clear()
            multiplierBehaviour=multiplierBehaviourTracker.startRoundBaseline()
            lastMultiplierAppearanceSampleElapsedMs=0L
            recentChanges.clear()
            lastMove=0.0
            lastPlaneX=Float.NaN
            lastPlaneY=Float.NaN
        }else if(previousIndicatorPhase==IndicatorPhase.RED &&
            currentIndicatorPhase==IndicatorPhase.GREEN && !roundEnded){
            // The 1.2-second alert has returned to GREEN, but this is still the same
            // round. Keep its baseline and one-alert lock until an end marker.
            indicatorPreScore=0.0
            indicatorPreHold=0
            indicatorPreDetected=false
        }else if(previousIndicatorPhase==IndicatorPhase.GREEN &&
            currentIndicatorPhase==IndicatorPhase.BLACK && !roundEnded){
            // The Aviator screen-presence lease and absence grace have both expired.
            // The session cleanup above has reset its round-scoped trackers.
            indicatorPreHold=0
            indicatorLastFrameAtMs=0L
            indicatorPreDetected=false
        }else if(roundEnded){
            // OCR FLEW AWAY, the sustained result-screen fallback, or a verified
            // return to the opening aircraft position releases the round lock.
            // The restart path requires prior flight progress and fresh bet-ready OCR.
            indicatorRoundEndDetector.reset()
            indicatorReacquisitionGate.reset()
            indicatorEvidenceContinuity.reset()
            indicatorRoundStartedAtMs=0L
            indicatorWasLongRound=false
            indicatorPreScore=0.0
            indicatorPreHold=0
            indicatorPreDetected=false
            indicatorFrames=0
            indicatorLastFrameAtMs=0L
            indicatorBaselineScore=0.0
            indicatorStartPlaneX=Float.NaN
            indicatorStartPlaneY=Float.NaN
            indicatorFlightProgress=0.0
            lastIndicatorSignalReport="Signal indices /100 — waiting for the next round."
            latchedRedSignalReport=""
            indicatorBaseline.clear()
            indicatorChanges.clear()
            recentChanges.clear()
            lastMove=0.0
            lastPlaneX=Float.NaN
            lastPlaneY=Float.NaN
            // Keep the positively identified Aviator screen session latched.
            // A verified fast restart already includes the new aircraft frame, so
            // clear only its previous motion baseline and retain live confirmation.
            // For an OCR/absence-confirmed end, fully reset round tracking as before.
            if(inferredRoundRestart) {
                detector.resetRoundMotionBaseline()
                // The current restart frame has already refreshed the multiplier
                // appearance. Keep those fresh samples so the new flight can be
                // accepted immediately; startRoundBaseline() reanchors them below.
            } else {
                detector.resetRoundTracking()
                multiplierBehaviourTracker.reset()
            }
        }
        // Re-anchor descriptive scene deltas at a confirmed round/session
        // boundary so lobby/result artwork is not mixed into a live-round trend.
        if(screenSessionEnded || roundStarted || roundEnded){
            sceneAppearanceTracker.reset()
            sceneAppearance=sceneAppearanceTracker.observe(frame)
            multiplierProgressTracker.reset()
            multiplierProgress=multiplierProgressTracker.observe(
                textEvidence.multiplierValue,textEvidence.observedAtMillis
            )
            lastVisualObservationAtMs=0L
        }
        val roundElapsedMs=if(indicatorRoundStartedAtMs>0L)
            (phaseNowMs-indicatorRoundStartedAtMs).coerceAtLeast(0L) else 0L

        if(lastVisualObservationAtMs==0L || phaseNowMs-lastVisualObservationAtMs>=650L){
            lastVisualObservationAtMs=phaseNowMs
            val planeSummary=if(planePresent){
                "plane@${(state.planeX/w.coerceAtLeast(1)*100f).toInt()}%," +
                    "${(state.planeY/h.coerceAtLeast(1)*100f).toInt()}%"
            }else "plane=not-seen"
            lastVisualObservationReport=sceneAppearance.diagnosticLine() +
                " | ${textEvidence.visualUiLine()} | $planeSummary" +
                " continuity=${(state.aircraftBehaviourScore*100).toInt()}%" +
                " movement=${(state.movementScore*100).toInt()}%" +
                " multiplier-styleΔ=${(multiplierBehaviour.changeScore*100).toInt()}% | " +
                multiplierProgress.diagnosticLine()
            val refreshSequence=statusUiSequence.get()
            main.post {
                if(statusUiSequence.get()==refreshSequence && overlayExpanded){
                    overlay?.text=buildOverlayText(lastPublishedStatus.ifBlank {
                        "ROUND VISUAL MONITORING"
                    },lastPublishedPre)
                    overlay?.textSize=overlayTextSize
                }
            }
        }

        val skipForReacquisition=indicatorReacquisitionGate.shouldSkipScoring(
            roundActive=indicatorPhaseMachine.isRoundActive,
            phase=currentIndicatorPhase,
            visualLive=visualLive
        )
        val detectorEvidenceLost=indicatorPhaseMachine.isRoundActive &&
            currentIndicatorPhase!=IndicatorPhase.RED && !visualLive
        if(detectorEvidenceLost){
            // Keep the round's baseline and recent valid samples through a short
            // visual dropout. The recovery gate still requires two stable frames;
            // the evidence-continuity policy decides whether the gap is long enough
            // to start a fresh temporal evidence epoch.
            indicatorEvidenceContinuity.markMissing(phaseNowMs)
            indicatorPreDetected=false
            lastMove=0.0
            lastPlaneX=Float.NaN
            lastPlaneY=Float.NaN
        }

        if(indicatorPhaseMachine.phase==IndicatorPhase.GREEN && visualLive && !skipForReacquisition){
            val recovery=indicatorEvidenceContinuity.recover(phaseNowMs)
            if(recovery!=null){
                if(recovery.shouldResetTemporalEvidence){
                    indicatorPreHold=0
                    indicatorPreScore=0.0
                    indicatorLastFrameAtMs=0L
                    indicatorChanges.clear()
                }else{
                    // Decay toward the round's opening baseline across the missing
                    // interval instead of either trusting stale evidence or erasing it.
                    indicatorPreScore=indicatorBaselineScore+
                        (indicatorPreScore-indicatorBaselineScore)*recovery.scoreRetention
                    indicatorPreHold=(indicatorPreHold-recovery.holdDecaySteps).coerceAtLeast(0)
                    // Start a fresh frame cadence after the two-frame reacquisition.
                    indicatorLastFrameAtMs=phaseNowMs
                }
            }
        }

        indicatorRoundActive=indicatorPhaseMachine.isRoundActive
        indicatorPreDetected=currentIndicatorPhase==IndicatorPhase.RED
        var debugTrend=0.5
        var debugCentral=central
        var debugAircraft=state.planeScore
        var debugMovement=state.movementScore
        var debugMultiplier=multiplierBehaviour.changeScore
        var debugCandidate=0.0
        var debugEvidence=false
        var debugIndependentSignals=0
        var debugScoringActive=false
        var debugWarningPathReady=false
        var debugTrendCheck=false
        var debugBaselineRiseCheck=false
        var debugCandidateScoreCheck=false
        var debugSmoothedScoreCheck=false
        var debugCorroborationCheck=false
        var debugSustainedCheck=false
        var debugRequiredConfirmations=0
        var debugBaselineRise=0.0
        var debugSmoothedPreScore=indicatorPreScore
        var debugUltraShortPathReady=false
        var debugFastShortPathReady=false
        var debugNormalPathReady=false
        var debugLongPathReady=false

        if(indicatorPhaseMachine.phase==IndicatorPhase.GREEN && visualLive && !skipForReacquisition && !roundResultLayoutVisible){
            debugScoringActive=true
            indicatorFrames++
            // Keep trend samples strictly within this confirmed round. The opening
            // frame is retained instead of being discarded by the BLACK -> GREEN reset.
            // Ignore the lobby-to-live screen cut in the trend and central-change
            // channels; it is a round-start transition, not a pre-fly signal.
            val roundJustStarted = roundStarted
            val roundResumed = !roundStarted &&
                previousIndicatorPhase==IndicatorPhase.BLACK &&
                currentIndicatorPhase==IndicatorPhase.GREEN
            val skipTransitionFrame = roundJustStarted || roundResumed
            val indicatorCentralChange=if(skipTransitionFrame) 0.0 else central
            // Ignore both the lobby-to-live cut and a detector-reacquisition cut.
            // Neither is a within-round pre-fly-away visual trend.
            if(!skipTransitionFrame) indicatorChanges.addLast(change)
            while(indicatorChanges.size>10)indicatorChanges.removeFirst()

            // Use monotonic capture cadence, not wall-clock time. This keeps the
            // confirmation responsive on slower devices without assuming a fixed FPS.
            val frameTimeMs=phaseNowMs
            val elapsedSincePrevious=if(indicatorLastFrameAtMs==0L) 50L
                else (frameTimeMs-indicatorLastFrameAtMs).coerceAtLeast(1L)
            if(indicatorLastFrameAtMs>0L && elapsedSincePrevious>700L){
                // A brief processing delay is not a new round and must not wipe
                // every confirmation. Decay the hold using the same bounded
                // continuity window used after a visual reacquisition.
                if(elapsedSincePrevious>1_500L){
                    indicatorPreHold=0
                    indicatorPreScore=0.0
                    indicatorChanges.clear()
                }else{
                    indicatorPreHold=(
                        indicatorPreHold -
                            indicatorEvidenceContinuity.holdDecayStepsForGap(elapsedSincePrevious)
                    ).coerceAtLeast(0)
                }
            }
            val frameDeltaMs=elapsedSincePrevious.coerceIn(16L,500L)
            indicatorLastFrameAtMs=frameTimeMs

            // Keep Build 74's adaptive, multi-signal model. Use the recent per-round
            // trend and a robust four-sample opening baseline so short rounds do not
            // spend too long calibrating before the late visual change is evaluated.
            val indicatorTrend=if(indicatorChanges.size>=4) changeTrend(indicatorChanges) else 0.5
            // Plane presence and smooth tracking are not pre-fly evidence.
            // Score only a loss of aircraft shape/trajectory continuity; normal
            // flight movement is tracked separately and cannot corroborate RED.
            val aircraftSignal=(1.0-state.aircraftBehaviourScore).coerceIn(0.0,1.0)
            val movementSignal=(lastMove*0.55+
                state.movementScore*0.45).coerceIn(0.0,1.0)
            val signals=PreFlySignals(
                trend=indicatorTrend,
                central=indicatorCentralChange,
                plane=aircraftSignal,
                movement=movementSignal,
                multiplier=multiplierBehaviour.changeScore
            )
            val candidate=PreFlyTiming.candidate(signals)
            debugTrend=indicatorTrend
            debugCentral=indicatorCentralChange
            debugAircraft=aircraftSignal
            debugMovement=movementSignal
            debugMultiplier=multiplierBehaviour.changeScore
            debugCandidate=candidate

            // Collect four opening observations for a stable normal baseline.
            // The separately gated ultra-short path can begin after two samples.
            if(PreFlyTiming.shouldCollectOpeningBaseline(indicatorBaseline.size)){
                indicatorBaseline.addLast(candidate)
                indicatorBaselineScore=PreFlyTiming.medianBaseline(indicatorBaseline.toList())
            }
            val baselineSampleCount=indicatorBaseline.size
            val baselineReady=indicatorFrames>=3 && baselineSampleCount>=2

            val scores=PreFlyTiming.signalScores(signals)
            lastIndicatorSignalReport=scores.diagnosticLine()
            // Measure actual aircraft travel from this round's first confirmed
            // plane position. Normal rounds need more progress than the short-round
            // fallback, preventing ordinary take-off movement from arming RED.
            if(planePresent && indicatorStartPlaneX.isNaN()){
                indicatorStartPlaneX=state.planeX
                indicatorStartPlaneY=state.planeY
            }
            if(planePresent && !indicatorStartPlaneX.isNaN() && !indicatorStartPlaneY.isNaN()){
                val dx=(state.planeX-indicatorStartPlaneX).toDouble()
                val dy=(state.planeY-indicatorStartPlaneY).toDouble()
                val screenDiagonal=sqrt(w.toDouble()*w.toDouble()+h.toDouble()*h.toDouble()).coerceAtLeast(1.0)
                val progress=(sqrt(dx*dx+dy*dy)/screenDiagonal).coerceIn(0.0,1.0)
                indicatorFlightProgress=max(indicatorFlightProgress,progress)
            }
            val independentSignals=PreFlyTiming.evidenceCount(signals)
            debugIndependentSignals=independentSignals

            // Keep the established short/medium/long readiness safeguards. The
            // six warning checks below are evaluated only after a real round has
            // enough opening samples and measured aircraft travel.
            val isLongRound=roundElapsedMs>=PreFlyTiming.LONG_ROUND_THRESHOLD_MS
            val ultraShortPathReady = PreFlyTiming.isUltraShortPathReady(
                roundElapsedMs, baselineSampleCount, indicatorFrames, indicatorFlightProgress
            )
            val fastShortPathReady = PreFlyTiming.isFastShortPathReady(
                isLongRound, baselineSampleCount, indicatorFrames, indicatorFlightProgress
            )
            val normalPathReady = PreFlyTiming.isNormalPathReady(
                isLongRound, baselineReady, baselineSampleCount, indicatorFrames,
                indicatorFlightProgress
            )
            val useUltraShortThresholds = ultraShortPathReady && !normalPathReady
            val longPathReady = isLongRound &&
                baselineReady &&
                baselineSampleCount >= 2 &&
                indicatorFrames >= 16 &&
                indicatorFlightProgress >= 0.08
            val warningPathReady = !roundResumed &&
                (ultraShortPathReady || fastShortPathReady || normalPathReady || longPathReady)
            debugWarningPathReady=warningPathReady
            debugUltraShortPathReady=ultraShortPathReady
            debugFastShortPathReady=fastShortPathReady
            debugNormalPathReady=normalPathReady
            debugLongPathReady=longPathReady
            val useFastShortThresholds =
                fastShortPathReady && !normalPathReady && !useUltraShortThresholds

            // Keep established smoothing for ordinary rounds. Ultra-short eligibility
            // is now known (including current-frame aircraft progress); after those
            // gates, react faster to sustained corroborated evidence instead of
            // averaging it over most of a 1.5-second flight.
            val smoothingAlpha=if(useUltraShortThresholds){
                (1.0-kotlin.math.exp(-frameDeltaMs.toDouble()/55.0))
                    .coerceIn(0.65,0.92)
            }else{
                (1.0-kotlin.math.exp(-frameDeltaMs.toDouble()/120.0))
                    .coerceIn(0.22,0.68)
            }
            indicatorPreScore=if(indicatorFrames==1) candidate
                else indicatorPreScore*(1.0-smoothingAlpha)+candidate*smoothingAlpha
            debugSmoothedPreScore=indicatorPreScore

            // The requested six checks are independent warning requirements:
            // visual trend, rise above the opening baseline, candidate score,
            // smoothed pre-warning score, corroborating evidence, and persistence.
            // The first five are scored for each round class using its existing
            // Build-74 calibration; the sixth is the existing confirmation hold.
            val baselineRise = candidate - indicatorBaselineScore
            debugBaselineRise=baselineRise
            val trendCheck = when {
                isLongRound -> signals.trend >= 0.58
                useUltraShortThresholds -> signals.trend >= 0.62
                useFastShortThresholds -> signals.trend >= 0.76
                else -> signals.trend >= 0.62
            }
            val baselineRiseCheck = when {
                isLongRound -> baselineRise >= max(0.01, indicatorBaselineScore * 0.05)
                useUltraShortThresholds -> baselineRise >= 0.025
                useFastShortThresholds -> baselineRise >= 0.075
                else -> baselineRise >= 0.06
            }
            val candidateScoreCheck = when {
                isLongRound -> candidate >= max(0.18, indicatorBaselineScore)
                useUltraShortThresholds -> candidate >= max(0.36, indicatorBaselineScore * 1.05)
                useFastShortThresholds -> candidate >= max(0.38, indicatorBaselineScore * 1.25)
                else -> candidate >= max(0.34, indicatorBaselineScore * 1.28)
            }
            val smoothedScoreCheck = when {
                isLongRound -> indicatorPreScore >= max(0.20, indicatorBaselineScore)
                useUltraShortThresholds -> indicatorPreScore >= max(0.36, indicatorBaselineScore + 0.02)
                useFastShortThresholds -> indicatorPreScore >= max(0.42, indicatorBaselineScore + 0.06)
                else -> indicatorPreScore >= max(0.40, indicatorBaselineScore + 0.05)
            }

            debugTrendCheck=trendCheck
            debugBaselineRiseCheck=baselineRiseCheck
            debugCandidateScoreCheck=candidateScoreCheck
            debugSmoothedScoreCheck=smoothedScoreCheck
            val corroborationCheck = if (isLongRound) {
                val longTrend = signals.trend >= 0.58
                val longCentral = signals.central >= 0.10
                val longPlane = signals.plane >= 0.20
                val longMovement = signals.movement >= 0.06
                val longMultiplier = signals.multiplier >= 0.10
                val longCount =
                    (if (longTrend) 1 else 0) +
                    (if (longCentral) 1 else 0) +
                    (if (longPlane) 1 else 0) +
                    (if (longMovement) 1 else 0) +
                    (if (longMultiplier) 1 else 0)
                // Ordinary aircraft travel is expected throughout a live round.
                // Only a tracked-aircraft discontinuity or independent multiplier
                // appearance change may corroborate a visual-change channel.
                val longPaired =
                    (longTrend && (longCentral || longPlane || longMultiplier)) ||
                    (longCentral && (longPlane || longMultiplier)) ||
                    (longPlane && longMultiplier)
                val longVisual = longTrend || longCentral
                val longAircraftAnomaly = longPlane
                longCount >= 2 && longPaired && longVisual &&
                    (longAircraftAnomaly || longMultiplier)
            } else {
                val trendEvidence = signals.trend >= 0.62
                val centralEvidence = signals.central >= 0.13
                val planeEvidence = signals.plane >= 0.08
                val movementEvidence = signals.movement >= 0.11
                val multiplierEvidence = signals.multiplier >= 0.12
                // Corroboration must cross evidence groups: a visual-change
                // channel plus aircraft motion/behaviour or multiplier appearance.
                // Two closely related visual checks cannot corroborate each other.
                val visualEvidence = trendEvidence || centralEvidence
                // Raw movement is normal in every flight. Require an aircraft
                // tracking anomaly or multiplier-appearance change as the distinct
                // corroborator, rather than counting the plane's ordinary travel.
                val independentBehaviourEvidence = planeEvidence || multiplierEvidence
                val pairedEvidence = visualEvidence && independentBehaviourEvidence
                independentSignals >= (if (useUltraShortThresholds) 2 else if (useFastShortThresholds) 3 else 2) &&
                    pairedEvidence
            }

            debugCorroborationCheck=corroborationCheck
            val evidenceBuilding = warningPathReady &&
                PreFlyAwayWarningGate.isEvidenceBuilding(
                    visualTrend = trendCheck,
                    baselineRise = baselineRiseCheck,
                    candidateScore = candidateScoreCheck,
                    smoothedPreWarningScore = smoothedScoreCheck,
                    corroboratingEvidence = corroborationCheck
                )
            debugEvidence = evidenceBuilding

            if(isLongRound && !indicatorWasLongRound){
                // Keep at most one prior confirmation; the current frame must
                // still satisfy the long-round checks before the hold can reach 2.
                indicatorPreHold=PreFlyTiming.carryIntoLongRoundHold(indicatorPreHold)
            }
            indicatorWasLongRound=isLongRound
            val requiredConfirmations=PreFlyTiming.requiredConfirmations(
                frameDeltaMs,
                independentSignals,
                longRound=isLongRound,
                ultraShortRound=useUltraShortThresholds
            )
            debugRequiredConfirmations=requiredConfirmations
            indicatorPreHold=if(isLongRound)
                PreFlyTiming.updatedLongRoundHold(indicatorPreHold,evidenceBuilding)
            else
                PreFlyTiming.updatedHold(indicatorPreHold,evidenceBuilding)

            val sustainedCheck = indicatorPreHold >= requiredConfirmations
            debugSustainedCheck=sustainedCheck
            val preEvidence = warningPathReady && PreFlyAwayWarningGate.isTriggered(
                visualTrend = trendCheck,
                baselineRise = baselineRiseCheck,
                candidateScore = candidateScoreCheck,
                smoothedPreWarningScore = smoothedScoreCheck,
                corroboratingEvidence = corroborationCheck,
                sustainedEvidence = sustainedCheck
            )

            // Freeze baseline learning while independently corroborated evidence builds, so
            // the opening reference cannot drift upward during a warning streak.
            if(!roundResumed && baselineReady && !evidenceBuilding && PreFlyTiming.shouldLearnBaseline(
                candidate=candidate,
                baselineScore=indicatorBaselineScore,
                signals=signals
            )){
                indicatorBaseline.addLast(candidate)
                while(indicatorBaseline.size>12)indicatorBaseline.removeFirst()
                indicatorBaselineScore=PreFlyTiming.medianBaseline(indicatorBaseline.toList())
            }

            if(preEvidence && indicatorPhaseMachine.phase==IndicatorPhase.GREEN){
                val phaseBeforeAlert=indicatorPhaseMachine.phase
                indicatorPhaseMachine.markPreFlyAway(
                    nowMs=phaseNowMs,
                    displayNowMs=SystemClock.elapsedRealtime()
                )
                if(phaseBeforeAlert==IndicatorPhase.GREEN &&
                    indicatorPhaseMachine.phase==IndicatorPhase.RED){
                    indicatorPreDetected=true
                    indicatorRedCapturedAtElapsedMs=phaseNowMs
                    indicatorRedProcessedAtElapsedMs=SystemClock.elapsedRealtime()
                    indicatorRedQueueDelayMs=lastFrameQueueDelayMs
                    indicatorRedProcessingMs=(
                        indicatorRedProcessedAtElapsedMs-lastFrameProcessingStartedAtElapsedMs
                    ).coerceAtLeast(0L)
                    latchedRedSignalReport=lastIndicatorSignalReport +
                        " | " + lastVisualObservationReport
                    // Queue RED immediately at the decision point, before debug
                    // telemetry or optional capture-side work can compete for the
                    // main looper. The bottom-of-frame publish remains deduplicated.
                    publish(
                        status="PRE-FLY-AWAY DETECTED",
                        pre=true,
                        statement="Pre-fly-away visual/behavioural transition detected. Red indicator ON. $latchedRedSignalReport",
                        eventElapsedMs=indicatorRedCapturedAtElapsedMs,
                        eventProcessedAtElapsedMs=indicatorRedProcessedAtElapsedMs,
                        eventQueueDelayMs=indicatorRedQueueDelayMs,
                        eventProcessingMs=indicatorRedProcessingMs
                    )
                    // Vibrate only for the single permitted GREEN -> RED transition.
                    vibrateForPreFlyAway()
                }
            }
        }else if(indicatorPhaseMachine.phase==IndicatorPhase.GREEN){
            // A missing frame or either stable reacquisition frame contributes no
            // new score. Keep prior evidence bounded by the recovery policy above.
            if(indicatorPhaseMachine.isRoundActive && !visualLive){
                indicatorEvidenceContinuity.markMissing(phaseNowMs)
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

        if((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
            phaseNowMs-lastDebugFrameBroadcastAtMs>=250L){
            lastDebugFrameBroadcastAtMs=phaseNowMs
            sendBroadcast(
                Intent(ACTION_DEBUG_FRAME).setPackage(packageName)
                    .putExtra("phase",indicatorPhaseMachine.phase.name)
                    .putExtra("screenPresent",aviatorScreenPresent)
                    .putExtra("textVerified",textEvidence.verified)
                    .putExtra("gameControlsPresent",textEvidence.gameControlsPresent)
                    .putExtra("betButtonPresent",textEvidence.betButtonPresent)
                    .putExtra("cashOutPresent",textEvidence.cashOutPresent)
                    .putExtra("endConfirmed",textEvidence.endConfirmed)
                    .putExtra("ocrStatus",textVerifier.status())
                    .putExtra("textObservedAt",textEvidence.observedAtMillis)
                    .putExtra("multiplierPresent",textEvidence.multiplierPresent)
                    .putExtra("aviatorLabelPresent",textEvidence.aviatorLabelPresent)
                    .putExtra("multiplierBounds",textEvidence.multiplierBounds!=null)
                    .putExtra("detectorLive",state.isLive)
                    .putExtra("visualLive",visualLive)
                    .putExtra("liveCandidate",state.liveCandidate)
                    .putExtra("liveStableHits",state.stableHits)
                    .putExtra("liveMissHits",state.missHits)
                    .putExtra("liveConfidence",state.confidence)
                    .putExtra("liveCentralScore",state.centralScore)
                    .putExtra("identityConfirmed",state.identityConfirmed)
                    .putExtra("planePresent",planePresent)
                    .putExtra("planeScore",state.planeScore)
                    .putExtra("sceneScore",state.sceneScore)
                    .putExtra("multiplierVisualScore",state.multiplierVisualScore)
                    .putExtra("multiplierSamples",multiplierBehaviour.samples)
                    .putExtra("aircraftBehaviour",state.aircraftBehaviourScore)
                    .putExtra("movement",state.movementScore)
                    .putExtra("roundActive",indicatorPhaseMachine.isRoundActive)
                    .putExtra("roundStartGeneration",indicatorPhaseMachine.roundStartGeneration)
                    .putExtra("roundEndGeneration",indicatorPhaseMachine.roundEndGeneration)
                    .putExtra("roundElapsedMs",roundElapsedMs)
                    .putExtra("debugFrameElapsedMs",phaseNowMs)
                    .putExtra("planeXNorm",if(planePresent) state.planeX/w.toFloat() else Float.NaN)
                    .putExtra("planeYNorm",if(planePresent) state.planeY/h.toFloat() else Float.NaN)
                    .putExtra("indicatorFrames",indicatorFrames)
                    .putExtra("baselineSamples",indicatorBaseline.size)
                    .putExtra("flightProgress",indicatorFlightProgress)
                    .putExtra("trend",debugTrend)
                    .putExtra("central",debugCentral)
                    .putExtra("aircraftSignal",debugAircraft)
                    .putExtra("movementSignal",debugMovement)
                    .putExtra("multiplierSignal",debugMultiplier)
                    .putExtra("multiplierValue",multiplierProgress.value ?: Double.NaN)
                    .putExtra("multiplierDelta",multiplierProgress.delta)
                    .putExtra("multiplierGrowthPerSecond",multiplierProgress.growthPerSecond)
                    .putExtra("multiplierGrowthAcceleration",multiplierProgress.growthAccelerationPerSecondSquared)
                    .putExtra("multiplierProgressSamples",multiplierProgress.samples)
                    .putExtra("multiplierReanchored",multiplierProgress.reanchored)
                    .putExtra("graphRedCoverage",sceneAppearance.graphRedCoverage)
                    .putExtra("graphRedExtent",sceneAppearance.graphRedRightExtent)
                    .putExtra("graphRedVerticalCenter",sceneAppearance.graphRedVerticalCenter)
                    .putExtra("blueGlowCoverage",sceneAppearance.blueGlowCoverage)
                    .putExtra("purpleGlowCoverage",sceneAppearance.purpleGlowCoverage)
                    .putExtra("brightCoverage",sceneAppearance.brightCoverage)
                    .putExtra("meanLuminance",sceneAppearance.meanLuminance)
                    .putExtra("luminanceSpread",sceneAppearance.luminanceSpread)
                    .putExtra("edgeActivity",sceneAppearance.edgeActivity)
                    .putExtra("redCoverageDelta",sceneAppearance.redCoverageDelta)
                    .putExtra("redExtentDelta",sceneAppearance.redExtentDelta)
                    .putExtra("glowCoverageDelta",sceneAppearance.glowCoverageDelta)
                    .putExtra("luminanceDelta",sceneAppearance.luminanceDelta)
                    .putExtra("edgeActivityDelta",sceneAppearance.edgeActivityDelta)
                    .putExtra("uiVisualState",textEvidence.visualUiLine())
                    .putExtra("candidate",debugCandidate)
                    .putExtra("baselineScore",indicatorBaselineScore)
                    .putExtra("smoothedPreScore",debugSmoothedPreScore)
                    .putExtra("baselineRise",debugBaselineRise)
                    .putExtra("warningScoringActive",debugScoringActive)
                    .putExtra("warningPathReady",debugWarningPathReady)
                    .putExtra("ultraShortPathReady",debugUltraShortPathReady)
                    .putExtra("fastShortPathReady",debugFastShortPathReady)
                    .putExtra("normalPathReady",debugNormalPathReady)
                    .putExtra("longPathReady",debugLongPathReady)
                    .putExtra("trendCheck",debugTrendCheck)
                    .putExtra("baselineRiseCheck",debugBaselineRiseCheck)
                    .putExtra("candidateScoreCheck",debugCandidateScoreCheck)
                    .putExtra("smoothedScoreCheck",debugSmoothedScoreCheck)
                    .putExtra("corroborationCheck",debugCorroborationCheck)
                    .putExtra("sustainedCheck",debugSustainedCheck)
                    .putExtra("requiredConfirmations",debugRequiredConfirmations)
                    .putExtra("independentSignals",debugIndependentSignals)
                    .putExtra("preEvidence",debugEvidence)
                    .putExtra("preHold",indicatorPreHold)
                    .putExtra("reacquisitionSkip",skipForReacquisition)
                    .putExtra("captureFrames",capturedFrameCount)
                    .putExtra("processedFrames",processedFrameCount)
                    .putExtra("queueReplacements",frameQueue.replacedCount)
                    .putExtra("captureFrameErrors",captureFrameErrors)
                    .putExtra("processingFrameErrors",processingFrameErrors)
                    .putExtra("frameProcessingMs",lastFrameProcessingDurationMs)
                    .putExtra("frameQueueDelayMs",lastFrameQueueDelayMs)
                    .putExtra("lastCaptureError",lastCaptureFrameError)
                    .putExtra("lastProcessingError",lastProcessingFrameError)
            )
        }

        when(indicatorPhaseMachine.phase){
            IndicatorPhase.BLACK -> publish("WAITING FOR GAME SCREEN",false,
                "Indicator is black. Waiting for verified live-round evidence.")
            IndicatorPhase.GREEN -> publish("ROUND VISUAL MONITORING — GREEN",false,
                "Aviator live round confirmed. Tracking visual behaviour for the pre-fly-away change.")
            IndicatorPhase.RED -> publish(
                "PRE-FLY-AWAY DETECTED",true,
                "Pre-fly-away visual/behavioural transition detected. Red indicator ON. ${latchedRedSignalReport.ifBlank { lastIndicatorSignalReport }}",
                eventElapsedMs=indicatorRedCapturedAtElapsedMs,
                eventProcessedAtElapsedMs=indicatorRedProcessedAtElapsedMs,
                eventQueueDelayMs=indicatorRedQueueDelayMs,
                eventProcessingMs=indicatorRedProcessingMs
            )
        }

        lastFrame?.recycle()
        lastFrame=Bitmap.createBitmap(frame)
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

    private fun changeTrend(history:ArrayDeque<Double> = recentChanges):Double{
        val a=history.toList().takeLast(8)
        if(a.size<2)return 0.5
        val split=max(1,a.size/2)
        val early=a.take(split).average()
        val late=a.drop(split).average()
        return ((late-early)/max(0.012,early+0.012)+0.5).coerceIn(0.0,1.0)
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

    private fun publish(
        status:String,pre:Boolean,statement:String,
        eventElapsedMs:Long?=null,
        eventProcessedAtElapsedMs:Long?=null,
        eventQueueDelayMs:Long=0L,
        eventProcessingMs:Long=0L
    ){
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

        // Preserve capture and decision timestamps, but publish only after the main
        // thread has applied the updated overlay text and colour. This measures the
        // UI-state update instead of treating frame capture or worker processing as
        // the time the warning reached the app's UI.
        val processedAt=eventProcessedAtElapsedMs ?: SystemClock.elapsedRealtime()
        val eventAt=eventElapsedMs ?: processedAt
        val recordedRounds=store.all().size
        val uiSequence=statusUiSequence.incrementAndGet()
        val updateUi=Runnable {
            // Statuses can be queued from capture, frame-analysis and service threads.
            // Ignore an older queued message if a newer phase was published meanwhile.
            if(statusUiSequence.get()!=uiSequence) return@Runnable
            overlay?.text=buildOverlayText(status,pre)
            overlay?.textSize=overlayTextSize
            overlay?.setTextColor(0xFFFFFFFF.toInt())
            overlay?.setBackgroundColor(when(indicatorPhaseMachine.phase){
                IndicatorPhase.RED -> 0xFFE53935.toInt()
                IndicatorPhase.GREEN -> 0xFF2E7D32.toInt()
                IndicatorPhase.BLACK -> 0xE6202124.toInt()
            })
            val uiUpdatedAt=SystemClock.elapsedRealtime()
            sendBroadcast(
                Intent(ACTION_STATUS)
                    .putExtra(EXTRA_STATUS,status)
                    .putExtra(EXTRA_STATEMENT,statement)
                    .putExtra(EXTRA_RED,pre)
                    .putExtra(EXTRA_ROUNDS,recordedRounds)
                    .putExtra(EXTRA_EVENT_ELAPSED_MS,eventAt)
                    .putExtra(EXTRA_EVENT_PROCESSED_ELAPSED_MS,processedAt)
                    .putExtra(EXTRA_EVENT_QUEUE_DELAY_MS,eventQueueDelayMs)
                    .putExtra(EXTRA_EVENT_PROCESSING_MS,eventProcessingMs)
                    .putExtra(EXTRA_EVENT_UI_UPDATED_ELAPSED_MS,uiUpdatedAt)
            )
        }
        // Fast-round alerts have a narrow actionable window. Prioritize the RED UI
        // update ahead of ordinary queued UI work without allowing stale statuses
        // to overwrite the latest phase.
        if(status=="PRE-FLY-AWAY DETECTED" && pre) {
            main.postAtFrontOfQueue(updateUi)
        } else {
            main.post(updateUi)
        }
    }

    private fun vibrateForPreFlyAway(){
        try{
            val vibrator=if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S){
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            }else{
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as Vibrator
            }
            if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.O){
                vibrator.vibrate(VibrationEffect.createOneShot(450L,VibrationEffect.DEFAULT_AMPLITUDE))
            }else{
                @Suppress("DEPRECATION")
                vibrator.vibrate(450L)
            }
        }catch(_:Throwable){
            // Keep the visual red alert even if vibration is unavailable.
        }
    }

    private fun buildOverlayText(status:String,pre:Boolean):String =
        // Compact status only; detailed visual diagnostics stay out of the live game.
        when(indicatorPhaseMachine.phase){
            IndicatorPhase.BLACK -> "● WAITING"
            IndicatorPhase.GREEN -> "● MONITORING"
            IndicatorPhase.RED -> "● WARNING"
        }

    private fun updateLivePreview(frame:Bitmap){
        // The preview is optional. Do not resize captured frames while the overlay
        // is hidden or its image panel is collapsed; this work competes with the
        // live detector and queues avoidable main-thread UI tasks.
        if(!previewVisible || preview==null)return
        val now=System.currentTimeMillis()
        if(now-lastPreviewUpdate<500L)return
        lastPreviewUpdate=now
        val copy=try{Bitmap.createScaledBitmap(frame,previewWidth,previewHeight,true)}catch(_:Throwable){return}
        main.post{
            if(!previewVisible || preview==null){
                copy.recycle()
                return@post
            }
            val old=previewBitmap
            previewBitmap=copy
            preview?.setImageBitmap(copy)
            if(old!==copy)old?.recycle()
        }
    }

    private fun showOverlay(){
        wm=getSystemService(WINDOW_SERVICE) as WindowManager
        val panel=LinearLayout(this)
        panel.orientation=LinearLayout.VERTICAL
        panel.setBackgroundColor(0xE6202124.toInt())
        val titleBar=LinearLayout(this)
        titleBar.orientation=LinearLayout.HORIZONTAL
        titleBar.gravity=Gravity.CENTER_VERTICAL
        val label=TextView(this)
        label.text="● WAITING"
        label.textSize=overlayTextSize
        label.setSingleLine(true)
        label.setTextColor(0xFFFFFFFF.toInt())
        label.setPadding(10,7,10,7)
        label.layoutParams=LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f)
        val close=TextView(this)
        close.text="✕"
        close.textSize=18f
        close.gravity=Gravity.CENTER
        close.setTextColor(0xFFFFFFFF.toInt())
        close.contentDescription="Hide floating display"
        close.setPadding(12,4,12,4)
        close.isClickable=true
        close.isFocusable=true
        titleBar.addView(label)
        titleBar.addView(close)
        val image=ImageView(this)
        image.scaleType=ImageView.ScaleType.FIT_CENTER
        image.setBackgroundColor(0xFF101010.toInt())
        image.layoutParams=LinearLayout.LayoutParams(previewWidth,previewHeight)
        image.visibility=android.view.View.GONE
        panel.addView(titleBar)
        panel.addView(image)
        val lp=WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT)
        lp.gravity=Gravity.TOP or Gravity.START
        lp.x=overlayPrefs.getInt("x",24).coerceAtLeast(0)
        lp.y=overlayPrefs.getInt("y",80).coerceAtLeast(0)
        close.setOnClickListener{
            try { wm?.removeView(panel) } catch (_:Throwable) {}
            previewVisible=false
            overlayContainer=null
            overlay=null
            preview=null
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
                            if(resized!=null){previewBitmap=resized;image.setImageBitmap(resized)}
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
                    previewVisible=!visible
                    // Tap toggles an optional preview; the default chip remains one line.
                    label.text=buildOverlayText(lastPublishedStatus,lastPublishedPre)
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
        previewVisible=false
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
        try{unregisterReceiver(debugCommandReceiver)}catch(_:Throwable){}
        try{finishRound()}catch(_:Throwable){}
        try{reader?.setOnImageAvailableListener(null,null)}catch(_:Throwable){}
        try{frameQueue.close()}catch(_:Throwable){}
        reader?.close();reader=null;projection?.stop();projection=null
        recorder?.release();recorder=null
        if(::frameAnalysisHandler.isInitialized){
            // Run detector/bitmap cleanup after any in-flight frame finishes, on the
            // same worker that owns those mutable objects.
            frameAnalysisHandler.post {
                lastFrame?.recycle();lastFrame=null
                redReader.close()
                textVerifier.close()
            }
            frameAnalysisThread.quitSafely()
        }else{
            lastFrame?.recycle();lastFrame=null
            redReader.close()
            textVerifier.close()
        }
        previewVisible=false
        overlayContainer?.let{wm?.removeView(it)};overlayContainer=null;overlay=null;preview=null
        previewBitmap?.recycle();previewBitmap=null
        thread.quitSafely()
        if(::analysisThread.isInitialized) analysisThread.quitSafely()
        super.onDestroy()
    }

    private fun debugSampledLuminance(bitmap: Bitmap): Double {
        val stepX = (bitmap.width / 48).coerceAtLeast(1)
        val stepY = (bitmap.height / 48).coerceAtLeast(1)
        var sum = 0.0
        var count = 0
        for (y in 0 until bitmap.height step stepY) {
            for (x in 0 until bitmap.width step stepX) {
                val color = bitmap.getPixel(x, y)
                val red = (color shr 16) and 255
                val green = (color shr 8) and 255
                val blue = color and 255
                sum += (red * 0.299 + green * 0.587 + blue * 0.114) / 255.0
                count++
            }
        }
        return if (count == 0) 0.0 else sum / count
    }

    override fun onBind(intent:Intent?):IBinder?=null
}
