// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Runs on the old phone: owns the camera, records video, serves live view, and listens for
 * remote commands.
 *
 * The camera delivers one stream of small frames (ImageAnalysis). Each frame goes to live view
 * (when someone is watching) and to the recorder (while recording). Recording encodes those
 * frames itself instead of using CameraX's VideoCapture, which crashes this phone's media service.
 */
class CameraService : LifecycleService() {

    companion object {
        const val PORT = 8765
        private const val MIN_FREE_MB = 200                     // stop cleanly when storage is nearly full
        /** Intent extra: start recording as soon as the service starts (auto-start after a restart). */
        const val EXTRA_RESUME_RECORDING = "resume_recording"
    }

    private val viExecutor by lazy { ContextCompat.getMainExecutor(this) }
    private var server: CommandServer? = null
    private val frames = FrameHub()          // newest live-view picture, shared with the server
    private val analysisExecutor = Executors.newSingleThreadExecutor()   // frames are handled here, off the main thread
    private var wakeLock: PowerManager.WakeLock? = null
    private var regListener: NsdManager.RegistrationListener? = null

    // Camera state (main thread only)
    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null            // the bound camera, for focusing
    private val modes = CameraModeController()   // decides off / watching / on (see CameraModes.kt)
    private var cameraOpen = false                // bound, or binding
    private var lastBindFailAt = 0L               // a failed bind is retried at most every BIND_RETRY_MS
    private var modeTickStarted = false
    private val BIND_RETRY_MS = 10_000L

    /** /motion reads and changes these; a change takes effect straight away. */
    private val motionSettings = object : MotionEndpoint {
        override fun current() = Triple(Settings.idle(this@CameraService), Settings.sensitivity(this@CameraService), Settings.areas(this@CameraService))
        override fun save(idle: IdleSetting, sensitivity: Sensitivity, areas: List<MotionArea>) {
            Settings.setIdle(this@CameraService, idle)
            Settings.setSensitivity(this@CameraService, sensitivity)
            Settings.setAreas(this@CameraService, areas)
            onMain { evaluateMode() }
        }
    }

    /** /rotate reads and changes the picture's extra quarter turns; live view and areas follow at once. */
    private val rotationSetting = object : RotationEndpoint {
        override fun current() = Settings.rotate(this@CameraService)
        override fun save(turns: Int) {
            Settings.setRotate(this@CameraService, turns)
            onMain { evaluateMode() }
        }
    }
    @Volatile private var rotateTurns = 0   // cached with the motion settings

    // Motion clips: decided by MotionClips every 500 ms on the main thread, logged in the event store.
    private val clips = MotionClips(stopAfterMs = 8_000)   // + motionNow's 2 s hold = ~10 s after the last movement
    private val events by lazy { EventStore(java.io.File(filesDir, "events.tsv")) }
    private var clipFile: String? = null   // the file a running motion clip started in (main thread only)

    // Motion watching: settings cached on the main thread (every 500 ms), used on the frame thread.
    private val detector = MotionDetector()
    @Volatile private var watchIdle = IdleSetting.OFF
    @Volatile private var watchSensitivity = Sensitivity.MEDIUM
    @Volatile private var watchAreas: List<MotionArea> = emptyList()
    private var lastMotionCheckAt = 0L    // frame thread only
    private var lastMotionAt = 0L         // frame thread only
    @Volatile private var cameraOpenedAt = 0L   // the first ~2 s after opening, exposure is still settling
    @Volatile private var lastMotionResult: MotionResult? = null   // the numbers behind the last check, for tuning

    // Focus: focus once and hold it; focus again only when the picture stays soft, every 5 min, or on request.
    private val focus = FocusKeeper()
    private var lastSharpAt = 0L                   // frame thread only
    @Volatile private var lastSharpness = 0.0     // shown in /status, for tuning

    private val store by lazy { RecordingStore(this) }   // where recordings go (Gallery folder on Android 10+)
    private val library by lazy { MediaStoreRecordingLibrary(this) }   // finished recordings, for the viewer's list
    // The only microphone reader: the recorder and listeners each get a copy (see MicHub).
    private val mic = MicHub({ AudioRecordSource() }, onListeners = { CameraState.listeners = it })
    private val talk by lazy {
        TalkSession(AudioTrackSpeaker(this), onState = { what ->
            CameraState.talking = what == "talk"                       // a real voice
            CameraState.sound = what?.takeIf { it != "talk" }           // or an attention sound
            notifyHandler.post { refreshNotification() }               // show it now, not at the next tick
        })
    }   // walkie-talkie: viewer's voice on the speaker

    private val recorder = RecordingController(
        nextDestination = ::nextDestination,
        newWriter = { d, w, h, r ->
            Mp4Writer(d, w, h, r, mic = if (has(Manifest.permission.RECORD_AUDIO)) mic.join(176_400) else null)   // ~2 s queue
        },
        onError = { msg ->
            CameraState.error = "recording: $msg"
            CameraState.recording = false
            Settings.record(this, AutoEvent.RECORDING_FAILED)   // e.g. storage full: don't resume recording after a restart
        }
    )

    // Some devices need a Preview use case before they deliver frames; this gives it a surface nobody looks at.
    private val dummySurface = Preview.SurfaceProvider { request ->
        val tex = SurfaceTexture(0)
        tex.setDefaultBufferSize(request.resolution.width, request.resolution.height)
        val surface = Surface(tex)
        request.provideSurface(surface, viExecutor) { surface.release(); tex.release() }
    }

    // ---- lifecycle ---------------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        try {
            startInForeground()
        } catch (e: Exception) {
            CameraState.error = "foreground: ${e.message}"
            CameraState.running = false
            stopSelf()
            return
        }
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "camremote:service").apply { acquire() }
        CameraState.error = null
        Settings.dropOldSecrets(this)
        CameraViewers.get(this)   // the viewer list (made, or upgraded from 0.9.x, before the first viewer asks)
        try {
            // HTTPS only: if the certificate can't be made, there is no server at all (never plain HTTP).
            val tls = CameraIdentity.serverSocketFactory(this)
            server = CommandServer(PORT, CameraViewers.get(this), Lockout(SystemClock::elapsedRealtime), frames, library, talk, mic, motion = motionSettings, rotation = rotationSetting,
                events = { try { events.all() } catch (_: Exception) { emptyList() } }, guestStatus = { guestStatus() }) { cmd -> handle(cmd) }
                .also { it.makeSecure(tls, null); it.start(2_000) }   // 2 s read timeout = a talk stops 2 s after the voice stops arriving
        } catch (e: Exception) {
            CameraState.error = "secure server: ${e.message}"
        }
        registerNsd()
        try { store.cleanupPending() } catch (_: Exception) {}   // remove hidden half-files from a killed recording
        CameraState.running = true
        notifyHandler.post(notifyTick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // super call moves the LifecycleService to STARTED, which CameraX needs before binding.
        super.onStartCommand(intent, flags, startId)
        if (CameraState.running && !modeTickStarted) {
            // Started here, not in onCreate, so the first camera bind happens after the service is STARTED.
            modeTickStarted = true
            notifyHandler.post(modeTick)
        }
        if (intent?.getBooleanExtra(EXTRA_RESUME_RECORDING, false) == true && CameraState.running) {
            startRec()   // recording begins once the camera is ready
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    override fun onDestroy() {
        notifyHandler.removeCallbacks(notifyTick)
        notifyHandler.removeCallbacks(modeTick)
        recorder.stop()   // finishes the current file so it isn't left broken
        CameraState.recording = false
        CameraState.motionRecording = false
        try { cameraProvider?.unbindAll() } catch (_: Exception) {}
        cameraOpen = false
        CameraState.mode = CameraMode.OFF
        analysisExecutor.shutdown()
        CameraState.liveAvailable = false
        server?.stop()
        mic.shutdown()   // switch the microphone off now rather than waiting for every user to let go
        regListener?.let {
            try { (getSystemService(NSD_SERVICE) as NsdManager).unregisterService(it) } catch (_: Exception) {}
        }
        wakeLock?.let { if (it.isHeld) it.release() }
        CameraState.running = false
        CameraState.recording = false
        super.onDestroy()
    }

    // ---- foreground notification -------------------------------------------------------------

    private fun has(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun startInForeground() {
        val channel = "camremote"
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(
                    NotificationChannel(channel, "Camera service", NotificationManager.IMPORTANCE_LOW)
                )
        }
        val n = buildNotification(notificationText(false, 0, false, 0))

        if (Build.VERSION.SDK_INT >= 30) {
            // Only declare the types we actually hold permission for (Android 14+ throws otherwise).
            var types = 0
            if (has(Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (has(Manifest.permission.RECORD_AUDIO)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (types != 0) startForeground(1, n, types) else startForeground(1, n)
        } else {
            startForeground(1, n)
        }
    }

    private fun buildNotification(text: String) = NotificationCompat.Builder(this, "camremote")
        .setContentTitle("Mojo Cam camera is on")
        .setContentText(text)
        .setSmallIcon(android.R.drawable.ic_menu_camera)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    // Keeps the notification line in step with what the camera is doing (screen is usually off).
    private val notifyHandler = Handler(Looper.getMainLooper())
    private var shownText = ""
    private fun refreshNotification() {
        val secs = if (CameraState.recording) (SystemClock.elapsedRealtime() - CameraState.startedAt) / 1000 else 0L
        val text = notificationText(CameraState.recording, secs, CameraState.talking, CameraState.listeners, CameraState.sound,
            watching = watchIdle == IdleSetting.WATCH, motion = CameraState.motionRecording)
        if (text != shownText) {              // only re-post when it actually changed
            shownText = text
            try {
                (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(1, buildNotification(text))
            } catch (_: Exception) {}
        }
    }

    private val notifyTick = object : Runnable {
        override fun run() {
            refreshNotification()
            if (CameraState.running) notifyHandler.postDelayed(this, 1_000)
        }
    }

    // ---- camera ------------------------------------------------------------------------------

    // Asks the mode controller what the camera should do and opens or closes it to match.
    private val modeTick = object : Runnable {
        override fun run() {
            evaluateMode()
            if (CameraState.running) notifyHandler.postDelayed(this, 500)
        }
    }

    /** Main thread only. Called every 500 ms and straight after anything that changes what's needed. */
    private fun evaluateMode() {
        if (!CameraState.running) return
        val allowed = has(Manifest.permission.CAMERA)
        if (!allowed && CameraState.error == null) CameraState.error = "camera: CAMERA permission not granted"
        watchIdle = Settings.idle(this)
        watchSensitivity = Settings.sensitivity(this)
        watchAreas = Settings.areas(this)
        rotateTurns = Settings.rotate(this)
        val mode = modes.update(frames.wanted(), recorder.isRecording, watchIdle, allowed)
        CameraState.mode = mode
        if (mode == CameraMode.OFF) {
            if (cameraOpen) closeCamera()
        } else if (!cameraOpen && SystemClock.elapsedRealtime() - lastBindFailAt >= BIND_RETRY_MS) {
            bindCamera()
        }
        handleMotionClips()
    }

    /** Starts and stops motion clips and logs events. Main thread, from [evaluateMode]. */
    private fun handleMotionClips() {
        val now = System.currentTimeMillis()
        if (CameraState.motionRecording && !recorder.isRecording) {   // e.g. storage full stopped it
            CameraState.motionRecording = false
            clips.manualStopped(now)
            clipFile = null
        }
        if (CameraState.motionRecording && clipFile == null) clipFile = recorder.currentFile?.first
        val manual = recorder.isRecording && !CameraState.motionRecording
        when (val a = clips.tick(now, CameraState.motionNow, watchIdle == IdleSetting.WATCH, manual)) {
            ClipAction.StartClip -> {
                beginRecording()   // no Settings.record: a motion clip never comes back after a restart
                CameraState.motionRecording = true
                clipFile = null
            }
            is ClipAction.EndClip -> {
                val file = clipFile ?: recorder.currentFile?.first
                CameraState.motionRecording = false
                recorder.stop()
                CameraState.recording = false
                clipFile = null
                if (file != null) logEvent(MotionEvent(0, a.startedAtMs, (a.endedAtMs - a.startedAtMs) / 1000, file, 0, false))
            }
            is ClipAction.Mark -> recorder.currentFile?.let { (name, startMs) ->
                val offset = (System.nanoTime() / 1_000_000 - startMs) / 1000   // same clock as RecordingController
                logEvent(MotionEvent(0, a.atMs, 0, name, offset.coerceAtLeast(0), true))
            }
            ClipAction.None -> {}
        }
    }

    private fun logEvent(e: MotionEvent) {
        try { events.add(e.copy(id = events.nextId())) } catch (_: Exception) { /* an event is not worth a crash */ }
    }

    private fun closeCamera() {
        try { cameraProvider?.unbindAll() } catch (_: Exception) {}
        camera = null
        cameraOpen = false
        CameraState.liveAvailable = false
    }

    @androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    private fun bindCamera() {
        cameraOpen = true   // binding: don't start a second bind meanwhile
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                if (CameraState.mode == CameraMode.OFF || !CameraState.running) {   // no longer needed while we waited
                    cameraOpen = false
                    return@addListener
                }
                // The slowest steady rate this camera offers (15 fps on the S6); none lower than 30 = default rate.
                val range = try {
                    CameraSelector.DEFAULT_BACK_CAMERA.filter(provider.availableCameraInfos).firstOrNull()
                        ?.let { androidx.camera.camera2.interop.Camera2CameraInfo.from(it) }
                        ?.getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                        ?.map { it.lower to it.upper }
                        ?.let { slowestFixedRange(it) }
                } catch (_: Exception) { null }
                CameraState.watchFps = range?.second ?: 0
                val analysis = buildAnalysis(range)
                fun preview() = Preview.Builder().build().apply { setSurfaceProvider(dummySurface) }

                val attempts: List<() -> Array<UseCase>> = listOf(
                    { arrayOf(analysis) },
                    { arrayOf(preview(), analysis) },   // some phones need a preview before they send frames
                )
                var lastError: Exception? = null
                var bound = false
                for (makeSet in attempts) {
                    try {
                        provider.unbindAll()
                        camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, *makeSet())
                        bound = true
                        break
                    } catch (e: Exception) {
                        lastError = e
                    }
                }
                if (!bound) throw lastError ?: IllegalStateException("could not bind camera")
                cameraOpenedAt = SystemClock.elapsedRealtime()
                focus.cameraOpened(cameraOpenedAt)   // first focus once exposure has settled
                CameraState.liveAvailable = true
            } catch (e: Exception) {
                CameraState.error = "camera: ${e.message}"
                CameraState.liveAvailable = false
                cameraOpen = false
                lastBindFailAt = SystemClock.elapsedRealtime()
                recorder.stop()
                CameraState.recording = false
            }
        }, viExecutor)
    }

    // ---- frames: live view + recording -------------------------------------------------------

    /** One ~640x480 frame stream shared by live view and recording, at [fps] when given (min..max). */
    @androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    private fun buildAnalysis(fps: Pair<Int, Int>?): ImageAnalysis {
        val b = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                    )
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        if (fps != null) {
            androidx.camera.camera2.interop.Camera2Interop.Extender(b).setCaptureRequestOption(
                android.hardware.camera2.CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, android.util.Range(fps.first, fps.second))
        }
        return b.build().apply { setAnalyzer(analysisExecutor) { image -> onCameraFrame(image) } }
    }

    private fun onCameraFrame(image: ImageProxy) {
        try {
            watchForMotion(image)   // before the early return: motion is watched even when nobody views
            checkFocus(image)       // likewise: motion clips need a sharp picture too
            val live = frames.wanted()
            if (!live && !recorder.isRecording) return
            val (y, u, v) = image.planes
            val frame = YuvFrame(
                image.width, image.height, y.buffer, y.rowStride, u.buffer, v.buffer, u.rowStride, u.pixelStride
            )
            val rotation = effectiveRotation(image.imageInfo.rotationDegrees, rotateTurns)
            recorder.onFrame(frame, image.imageInfo.timestamp, rotation)   // ignored unless recording
            if (live) frames.publish(toJpeg(frame, 70), rotation)
        } catch (_: Exception) {
            // a bad frame is skipped; the next one will try again
        } finally {
            image.close()   // must always be closed or the camera stops sending frames
        }
    }

    /** About 5 times a second while the idle setting is Watch: samples the picture and asks the detector. */
    private fun watchForMotion(image: ImageProxy) {
        if (watchIdle != IdleSetting.WATCH) {
            if (CameraState.motionNow || CameraState.tooDark) { CameraState.motionNow = false; CameraState.tooDark = false }
            detector.reset()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - cameraOpenedAt < 2_000) {   // just opened: the picture brightens as exposure settles, not motion
            detector.reset()
            return
        }
        if (now - lastMotionCheckAt < 200) return
        lastMotionCheckAt = now
        val plane = image.planes[0]
        val buf = plane.buffer
        val step = 8
        val cols = image.width / step
        val rows = image.height / step
        val values = IntArray(cols * rows)
        for (r in 0 until rows) {
            val rowStart = r * step * plane.rowStride
            for (c in 0 until cols) values[r * cols + c] = buf.get(rowStart + c * step * plane.pixelStride).toInt() and 0xff
        }
        val result = detector.check(LumaGrid(cols, rows, values), effectiveRotation(image.imageInfo.rotationDegrees, rotateTurns), watchAreas, watchSensitivity)
        CameraState.tooDark = result.tooDark
        lastMotionResult = result
        if (result.motion) lastMotionAt = now
        CameraState.motionNow = lastMotionAt != 0L && now - lastMotionAt < 2_000
    }

    /** About 5 times a second: measures sharpness and asks [focus] whether to focus now. Frame thread. */
    private fun checkFocus(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastSharpAt < 200) return
        lastSharpAt = now
        val plane = image.planes[0]
        val s = sharpness(plane.buffer, image.width, image.height, plane.rowStride, plane.pixelStride)
        lastSharpness = s
        if (focus.sample(now, s)) viExecutor.execute { focusNow() }
    }

    /** Focuses on the middle of the picture and holds it there (no auto-cancel). Main thread. */
    private fun focusNow() {
        val cam = camera ?: return
        try {
            val middle = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f)
            cam.cameraControl.startFocusAndMetering(
                FocusMeteringAction.Builder(middle, FocusMeteringAction.FLAG_AF).disableAutoCancel().build()
            )
        } catch (_: Exception) {
            // a camera without focus control keeps its own focus, as before
        }
    }

    private fun toJpeg(frame: YuvFrame, quality: Int): ByteArray {
        val nv21 = yuvConvert(frame, YuvLayout.NV21)
        val out = ByteArrayOutputStream()
        YuvImage(nv21, ImageFormat.NV21, frame.width, frame.height, null)
            .compressToJpeg(Rect(0, 0, frame.width, frame.height), quality, out)
        return out.toByteArray()
    }

    // ---- recording ---------------------------------------------------------------------------

    private fun startRec() {
        if (recorder.isRecording) return
        beginRecording()
        evaluateMode()   // opens the camera now if it was off; frames (and so recording) begin once it's ready
    }

    private fun beginRecording() {
        CameraState.error = null
        recorder.start()
        CameraState.recording = true
        CameraState.startedAt = SystemClock.elapsedRealtime()
    }

    private fun stopRec() {
        recorder.stop()
        CameraState.recording = false
        evaluateMode()   // the camera goes back to the idle setting after the linger
    }

    /** Where the next 10-minute file goes (Movies/CamRemote when possible), or null when storage is nearly full. */
    private fun nextDestination(): SegmentDestination? {
        val useSd = Settings.useSd(this)
        if (Storage.freeMb(Storage.dir(this, useSd)) < MIN_FREE_MB) return null   // same storage the file goes to
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        var fellBack = false
        val dest = store.next(useSd, stamp) { problem -> fellBack = true; CameraState.error = problem }
        if (!fellBack) CameraState.error = clearedError(CameraState.error)   // Gallery works again: drop the old note
        return dest
    }

    // ---- remote commands ---------------------------------------------------------------------

    private fun handle(cmd: String): String {
        if (cmd == "recordings") return recordingsList()
        when (cmd) {
            "start" -> {
                onMain {
                    if (CameraState.motionRecording) { clips.manualStarted(); CameraState.motionRecording = false; clipFile = null }   // now theirs
                    startRec()
                }
                Settings.record(this, AutoEvent.RECORDING_STARTED)
            }
            "focus" -> focus.manualRequest()   // the next frame check (within ~200 ms) focuses
            "stop" -> {
                onMain {
                    clips.manualStopped(System.currentTimeMillis())
                    CameraState.motionRecording = false
                    clipFile = null
                    stopRec()
                }
                Settings.record(this, AutoEvent.RECORDING_STOPPED)
            }
        }
        return status()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) { block(); return }
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { try { block() } finally { latch.countDown() } }
        latch.await(3, TimeUnit.SECONDS)
    }

    /** The viewer's recordings list; an error message instead if the media library can't be read. */
    private fun recordingsList(): String = try {
        val secs = if (CameraState.recording) (SystemClock.elapsedRealtime() - CameraState.startedAt) / 1000 else 0L
        recordingsJson(library.list(), Storage.freeMb(Storage.dir(this, Settings.useSd(this))), CameraState.recording, secs)
    } catch (e: Exception) {
        JSONObject().put("error", "recordings: ${e.message}").toString()
    }

    private val appVersion: String by lazy {
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }
    }

    private fun status(): String {
        val useSd = Settings.useSd(this)
        val secs = if (CameraState.recording) (SystemClock.elapsedRealtime() - CameraState.startedAt) / 1000 else 0L
        return JSONObject()
            .put("recording", CameraState.recording)
            .put("seconds", secs)
            .put("freeMb", Storage.freeMb(Storage.dir(this, useSd)))
            .put("storage", if (useSd) "sd" else "internal")
            .put("error", CameraState.error ?: JSONObject.NULL)
            .put("live", CameraState.liveAvailable)
            .put("talking", CameraState.talking)
            .put("sound", CameraState.sound ?: JSONObject.NULL)
            .put("listeners", CameraState.listeners)
            .put("build", appVersion)
            .put("mode", CameraState.mode.name.lowercase())
            .put("rotate", rotateTurns)
            .put("motion", CameraState.motionRecording)
            .put("motionNow", CameraState.motionNow)
            .put("tooDark", CameraState.tooDark)
            .put("motionCheck", lastMotionResult?.let {
                JSONObject().put("mean", it.mean.toInt()).put("changedPct", (it.changedFraction * 1000).toInt() / 10.0)
                    .put("areaPct", (it.areaFraction * 1000).toInt() / 10.0)
            } ?: JSONObject.NULL)
            .put("battery", batteryJson())
            .put("camera", JSONObject().put("watchFps", CameraState.watchFps)
                .put("sharpness", (lastSharpness * 10).toInt() / 10.0).put("focuses", focus.focusCount))
            .toString()
    }

    /**
     * The status a guest gets: whether there's a picture, the camera's mode, the picture's turn and the app version.
     * Nothing about battery, recording, storage, motion, who else is listening or talking.
     */
    private fun guestStatus(): String = JSONObject()
        .put("live", CameraState.liveAvailable)
        .put("mode", CameraState.mode.name.lowercase())
        .put("rotate", rotateTurns)
        .put("build", appVersion)
        .toString()

    /** Battery level %, charging, temperature °C and voltage, from Android's last battery broadcast. */
    private fun batteryJson(): JSONObject {
        val i = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return JSONObject()
        val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return JSONObject()
            .put("level", if (level < 0) JSONObject.NULL else level * 100 / scale)
            .put("charging", i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0)
            .put("tempC", i.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0)
            .put("voltageMv", i.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, 0))
    }

    // ---- discovery ---------------------------------------------------------------------------

    private fun registerNsd() {
        val info = NsdServiceInfo().apply {
            serviceName = "CamRemote"
            serviceType = SERVICE_TYPE
            port = PORT
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
        }
        regListener = l
        try {
            (getSystemService(NSD_SERVICE) as NsdManager).registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (_: Exception) {}
    }
}
