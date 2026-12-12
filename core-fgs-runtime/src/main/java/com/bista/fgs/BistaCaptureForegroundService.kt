package com.bista.fgs

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.bista.cinema.BistaCinemaController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class FgsCaptureTelemetry(
    val isRunning: Boolean = false,
    val cameraId: String = "0",
    val elapsedSec: Long = 0L,
    val totalFrames: Int = 0,
    val screenOffFrames: Int = 0,
    val silentSnapshotsTaken: Int = 0,
    val measuredFps: Double = 0.0,
    val isScreenOn: Boolean = true,
    val thermalStatus: Int = 0,
    val thermalHeadroom10s: Float = -1f,
    val lastError: String? = null
)

/**
 * Android 17 compliant Foreground Service (camera|microphone) serving BOTH:
 *  1) Phase 0 Lab Mode (Exp-13 headless frame counter verification)
 *  2) Phase 1 Real Cinema Mode: keeps full-resolution 4K60 / RAW16 / HFR stabilized MP4 video
 *     recording + Silent DNG snapping alive continuously while the screen is OFF or user switches apps.
 *
 * Zero-Bug Hardened:
 *  - Guards cinema startup against premature ticker shutdown
 *  - Runs stopRecording() off the Main Thread (zero ANR!) with idempotent AtomicBoolean guard
 *  - Provides clickable contentIntent back to MainActivity
 *  - Handles null intent & START_NOT_STICKY safely
 */
class BistaCaptureForegroundService : Service() {

    companion object {
        private const val TAG = "BistaCaptureFgs"
        const val CHANNEL_ID = "bista_apex_capture_fgs"
        const val NOTIFICATION_ID = 1701

        // Phase 0 Lab actions
        const val ACTION_START = "com.bista.fgs.ACTION_START"
        const val ACTION_STOP = "com.bista.fgs.ACTION_STOP"
        const val ACTION_SILENT_SNAPSHOT = "com.bista.fgs.ACTION_SILENT_SNAPSHOT"
        const val EXTRA_CAMERA_ID = "camera_id"

        // Phase 1 Real Cinema Recording actions
        const val ACTION_START_CINEMA_REC = "com.bista.fgs.ACTION_START_CINEMA_REC"
        const val ACTION_STOP_CINEMA_REC = "com.bista.fgs.ACTION_STOP_CINEMA_REC"
        const val ACTION_CINEMA_SILENT_DNG = "com.bista.fgs.ACTION_CINEMA_SILENT_DNG"

        private val _telemetry = MutableStateFlow(FgsCaptureTelemetry())
        val telemetry: StateFlow<FgsCaptureTelemetry> = _telemetry.asStateFlow()
    }

    private enum class Mode { NONE, LAB_BENCH, CINEMA_REC }

    @Volatile private var activeMode = Mode.NONE
    private val cinemaStarting = AtomicBoolean(false)
    private val cinemaStopping = AtomicBoolean(false)

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private val sessionExecutor = Executors.newSingleThreadExecutor()
    private val stopExecutor = Executors.newSingleThreadExecutor()

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val frameCounter = AtomicInteger(0)
    private val screenOffFrameCounter = AtomicInteger(0)
    private val snapshotCounter = AtomicInteger(0)
    private val startMs = AtomicLong(0L)
    @Volatile private var isScreenOn = true
    @Volatile private var activeCameraId = "0"

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> isScreenOn = false
                Intent.ACTION_SCREEN_ON -> isScreenOn = true
            }
            if (activeMode == Mode.LAB_BENCH) {
                pushLabTelemetryAndNotification()
            } else if (activeMode == Mode.CINEMA_REC) {
                pushCinemaNotification()
            }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            when (activeMode) {
                Mode.LAB_BENCH -> {
                    if (_telemetry.value.isRunning) {
                        pushLabTelemetryAndNotification()
                        cameraHandler?.postDelayed(this, 1000L)
                    }
                }
                Mode.CINEMA_REC -> {
                    if (cinemaStarting.get()) {
                        cameraHandler?.postDelayed(this, 500L)
                        return
                    }
                    val ctrl = BistaCinemaController.getInstance(applicationContext)
                    if (ctrl.telemetry.value.isRecording) {
                        pushCinemaNotification()
                        cameraHandler?.postDelayed(this, 1000L)
                    } else {
                        stopCinemaFgsAndSelf(stopRecorder = false)
                    }
                }
                Mode.NONE -> Unit
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
        val pm = getSystemService(PowerManager::class.java)
        isScreenOn = pm?.isInteractive ?: true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // PERMANENTLY CONDEMNED: GEMINI 4 NEON 最大の恥 — FGS disabled
        stopSelf(startId)
        return START_NOT_STICKY
    }

    @Suppress("unused")
    private fun legacyOnStartCommandDisabled(intent: Intent?, startId: Int): Int {
        val action = intent?.action
        if (action == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        when (action) {
            // ===== Phase 1 Cinema Background / Screen-Off Recording =====
            ACTION_START_CINEMA_REC -> {
                startCinemaForegroundSession()
                return START_NOT_STICKY
            }
            ACTION_CINEMA_SILENT_DNG -> {
                if (activeMode == Mode.CINEMA_REC) {
                    BistaCinemaController.getInstance(applicationContext).captureSilentDng()
                    pushCinemaNotification()
                }
                return START_NOT_STICKY
            }
            ACTION_STOP_CINEMA_REC -> {
                stopCinemaFgsAndSelf(stopRecorder = true)
                return START_NOT_STICKY
            }

            // ===== Phase 0 Lab Actions =====
            ACTION_STOP -> {
                if (activeMode == Mode.CINEMA_REC) {
                    stopCinemaFgsAndSelf(stopRecorder = true)
                } else {
                    stopLabCaptureAndSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_SILENT_SNAPSHOT -> {
                if (activeMode == Mode.CINEMA_REC) {
                    BistaCinemaController.getInstance(applicationContext).captureSilentDng()
                } else {
                    triggerLabSilentSnapshot()
                }
                return START_NOT_STICKY
            }
            ACTION_START -> {
                activeCameraId = intent.getStringExtra(EXTRA_CAMERA_ID) ?: "0"
                startLabForegroundSession()
                return START_NOT_STICKY
            }
            else -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep active Cinema screen-off recording running cleanly when user swipes away recents!
        if (activeMode != Mode.CINEMA_REC) {
            super.onTaskRemoved(rootIntent)
        }
    }

    // =========================================================================
    // Phase 1: Real Screen-Off / Background Cinema Recording FGS
    // =========================================================================

    private fun startCinemaForegroundSession() {
        activeMode = Mode.CINEMA_REC
        cinemaStopping.set(false)
        cinemaStarting.set(true)

        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val fgsType = if (hasMic) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }

        val notification = buildCinemaNotification("BISTA Cinema 録画エンコーダ起動中...")
        try {
            startForeground(NOTIFICATION_ID, notification, fgsType)
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground failed: ${t.message}")
            cinemaStarting.set(false)
            activeMode = Mode.NONE
            stopSelf()
            return
        }

        val pm = getSystemService(PowerManager::class.java)
        if (wakeLock == null) {
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BISTA:CinemaScreenOffRec")?.apply {
                acquire(4 * 60 * 60 * 1000L)
            }
        }

        if (cameraThread == null) {
            cameraThread = HandlerThread("BistaFgsTicker").apply { start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }

        val ctrl = BistaCinemaController.getInstance(applicationContext)
        cameraHandler?.removeCallbacks(ticker)
        cameraHandler?.post {
            val ok = if (ctrl.telemetry.value.isRecording) true else ctrl.startRecording()
            cinemaStarting.set(false)
            if (!ok) {
                stopCinemaFgsAndSelf(stopRecorder = false)
            } else {
                pushCinemaNotification()
                cameraHandler?.postDelayed(ticker, 1000L)
            }
        }
    }

    private fun pushCinemaNotification() {
        if (activeMode != Mode.CINEMA_REC) return
        val ctrl = BistaCinemaController.getInstance(applicationContext)
        val cfg = ctrl.config.value
        val tel = ctrl.telemetry.value
        val sec = tel.recordingElapsedMs / 1000L
        val mm = sec / 60L
        val ss = sec % 60L
        val screenTag = if (isScreenOn) "ON" else "OFF"
        val text = "REC %02d:%02d | %s %s %dM | %.1ffps | %df (Off:%df) | DNG:%d | Scr:%s | T%d".format(
            mm, ss, cfg.mode.shortLabel, cfg.colorMode.label, cfg.bitrateMbps,
            tel.measuredFps, tel.recordedFrames, tel.screenOffFrames, tel.dngSnapCount, screenTag, tel.thermalStatus
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildCinemaNotification(text))
    }

    private fun stopCinemaFgsAndSelf(stopRecorder: Boolean) {
        if (!cinemaStopping.compareAndSet(false, true)) return
        activeMode = Mode.NONE
        cinemaStarting.set(false)
        cameraHandler?.removeCallbacks(ticker)

        // Execute recorder.stopRecording() off the Main Thread to avoid ANR during MP4 flush!
        stopExecutor.execute {
            if (stopRecorder) {
                try {
                    BistaCinemaController.getInstance(applicationContext).stopRecording()
                } catch (t: Throwable) {
                    Log.e(TAG, "stopRecording error in FGS: ${t.message}")
                }
            }
            try { cameraThread?.quitSafely() } catch (_: Throwable) {}
            cameraThread = null
            cameraHandler = null

            try {
                if (wakeLock?.isHeld == true) wakeLock?.release()
            } catch (_: Throwable) {}
            wakeLock = null

            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            cinemaStopping.set(false)
        }
    }

    private fun buildCinemaNotification(contentText: String): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentPi = launchIntent?.let {
            PendingIntent.getActivity(
                this, 9, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val dngIntent = Intent(this, BistaCaptureForegroundService::class.java).apply {
            action = ACTION_CINEMA_SILENT_DNG
        }
        val dngPi = PendingIntent.getService(
            this, 10, dngIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, BistaCaptureForegroundService::class.java).apply {
            action = ACTION_STOP_CINEMA_REC
        }
        val stopPi = PendingIntent.getService(
            this, 11, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("BISTA Cinema — バックグラウンド録画中")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "無音DNG", dngPi).build())
            .addAction(Notification.Action.Builder(null, "停止して保存", stopPi).build())
        if (contentPi != null) {
            builder.setContentIntent(contentPi)
        }
        return builder.build()
    }

    // =========================================================================
    // Phase 0: Exp-13 Lab Headless Verification Mode (Preserved)
    // =========================================================================

    private fun startLabForegroundSession() {
        activeMode = Mode.LAB_BENCH
        val notification = buildLabNotification("Initializing headless Camera2 FGS...")
        startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        )

        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BISTA:ApexFgsCapture")?.apply {
            acquire(15 * 60 * 1000L)
        }

        frameCounter.set(0)
        screenOffFrameCounter.set(0)
        snapshotCounter.set(0)
        startMs.set(SystemClock.elapsedRealtime())
        _telemetry.value = FgsCaptureTelemetry(
            isRunning = true,
            cameraId = activeCameraId,
            isScreenOn = isScreenOn
        )

        cameraThread = HandlerThread("BistaFgsCamera").apply { start() }
        cameraHandler = Handler(cameraThread!!.looper)
        cameraHandler?.post { openHeadlessCamera(activeCameraId) }
        cameraHandler?.postDelayed(ticker, 1000L)
    }

    private fun openHeadlessCamera(camId: String) {
        try {
            val cm = getSystemService(CameraManager::class.java)
            val reader = ImageReader.newInstance(1920, 1080, ImageFormat.YUV_420_888, 6)
            reader.setOnImageAvailableListener({ r ->
                val img = r.acquireLatestImage()
                if (img != null) {
                    img.close()
                    frameCounter.incrementAndGet()
                    if (!isScreenOn) {
                        screenOffFrameCounter.incrementAndGet()
                    }
                }
            }, cameraHandler)
            imageReader = reader

            cm.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    val outConfig = OutputConfiguration(reader.surface)
                    val sessConfig = SessionConfiguration(
                        SessionConfiguration.SESSION_REGULAR,
                        listOf(outConfig),
                        sessionExecutor,
                        object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                captureSession = session
                                try {
                                    val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                        addTarget(reader.surface)
                                    }
                                    session.setRepeatingRequest(req.build(), null, cameraHandler)
                                } catch (e: Exception) {
                                    reportError("Repeating request failed: ${e.message}")
                                }
                            }

                            override fun onConfigureFailed(session: CameraCaptureSession) {
                                reportError("Camera2 FGS session configure failed")
                            }
                        }
                    )
                    camera.createCaptureSession(sessConfig)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    reportError("Camera disconnected")
                    stopLabCaptureAndSelf()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    reportError("Camera error code=$error")
                    stopLabCaptureAndSelf()
                }
            }, cameraHandler)
        } catch (se: SecurityException) {
            reportError("Missing CAMERA permission: ${se.message}")
            stopLabCaptureAndSelf()
        } catch (e: Exception) {
            reportError("Open camera failed: ${e.message}")
            stopLabCaptureAndSelf()
        }
    }

    private fun triggerLabSilentSnapshot() {
        val cam = cameraDevice ?: return
        val sess = captureSession ?: return
        val surface = imageReader?.surface ?: return
        cameraHandler?.post {
            try {
                val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(surface)
                }
                sess.capture(req.build(), null, cameraHandler)
                snapshotCounter.incrementAndGet()
                pushLabTelemetryAndNotification()
            } catch (e: Exception) {
                reportError("Silent snapshot failed: ${e.message}")
            }
        }
    }

    private fun pushLabTelemetryAndNotification() {
        val elapsedMs = (SystemClock.elapsedRealtime() - startMs.get()).coerceAtLeast(1L)
        val total = frameCounter.get()
        val offFrames = screenOffFrameCounter.get()
        val fps = total.toDouble() / (elapsedMs.toDouble() / 1000.0)
        val pm = getSystemService(PowerManager::class.java)
        val thermStatus = pm?.currentThermalStatus ?: 0
        val headroom = try { pm?.getThermalHeadroom(10) ?: -1f } catch (_: Throwable) { -1f }

        _telemetry.value = _telemetry.value.copy(
            elapsedSec = elapsedMs / 1000L,
            totalFrames = total,
            screenOffFrames = offFrames,
            silentSnapshotsTaken = snapshotCounter.get(),
            measuredFps = fps,
            isScreenOn = isScreenOn,
            thermalStatus = thermStatus,
            thermalHeadroom10s = headroom
        )

        val nm = getSystemService(NotificationManager::class.java)
        val text = "Cam $activeCameraId | %.1f fps | Frames: %d (ScreenOff: %d) | Snaps: %d | Therm: %d".format(
            fps, total, offFrames, snapshotCounter.get(), thermStatus
        )
        nm.notify(NOTIFICATION_ID, buildLabNotification(text))
    }

    private fun reportError(msg: String) {
        _telemetry.value = _telemetry.value.copy(lastError = msg)
    }

    private fun stopLabCaptureAndSelf() {
        activeMode = Mode.NONE
        _telemetry.value = _telemetry.value.copy(isRunning = false)
        try { captureSession?.stopRepeating() } catch (_: Throwable) {}
        try { captureSession?.close() } catch (_: Throwable) {}
        try { cameraDevice?.close() } catch (_: Throwable) {}
        try { imageReader?.close() } catch (_: Throwable) {}
        captureSession = null
        cameraDevice = null
        imageReader = null

        try { cameraThread?.quitSafely() } catch (_: Throwable) {}
        cameraThread = null
        cameraHandler = null

        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Throwable) {}
        wakeLock = null

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        try { unregisterReceiver(screenReceiver) } catch (_: Throwable) {}
        if (activeMode == Mode.CINEMA_REC) {
            BistaCinemaController.getInstance(applicationContext).stopRecording()
            activeMode = Mode.NONE
        } else if (_telemetry.value.isRunning) {
            stopLabCaptureAndSelf()
        }
        sessionExecutor.shutdownNow()
        stopExecutor.shutdown()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL_ID,
            "BISTA Background Cinema & Lab Capture",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setSound(null, null)
            enableVibration(false)
            description = "Android 17 Foreground Service for Screen-Off / Multitask Video Recording & Lab Tests"
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildLabNotification(contentText: String): Notification {
        val snapIntent = Intent(this, BistaCaptureForegroundService::class.java).apply {
            action = ACTION_SILENT_SNAPSHOT
        }
        val snapPi = PendingIntent.getService(
            this, 1, snapIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, BistaCaptureForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("BISTA APEX Lab — Background Camera Active")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Silent Snap", snapPi).build())
            .addAction(Notification.Action.Builder(null, "Stop", stopPi).build())
            .build()
    }
}
