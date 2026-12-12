package com.bista.fgs

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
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
 * Android 17 compliant Foreground Service (camera|microphone) for Exp-13:
 * Proves continuous zero-sound headless Camera2 capture while screen is OFF or user switches apps.
 * Always displays the standard Android persistent notification & system camera indicator.
 */
class BistaCaptureForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "bista_apex_capture_fgs"
        const val NOTIFICATION_ID = 1701
        const val ACTION_START = "com.bista.fgs.ACTION_START"
        const val ACTION_STOP = "com.bista.fgs.ACTION_STOP"
        const val ACTION_SILENT_SNAPSHOT = "com.bista.fgs.ACTION_SILENT_SNAPSHOT"
        const val EXTRA_CAMERA_ID = "camera_id"

        private val _telemetry = MutableStateFlow(FgsCaptureTelemetry())
        val telemetry: StateFlow<FgsCaptureTelemetry> = _telemetry.asStateFlow()
    }

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private val sessionExecutor = Executors.newSingleThreadExecutor()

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
            pushTelemetryAndNotification()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (_telemetry.value.isRunning) {
                pushTelemetryAndNotification()
                cameraHandler?.postDelayed(this, 1000L)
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
        when (intent?.action) {
            ACTION_STOP -> {
                stopCaptureAndSelf()
                return START_NOT_STICKY
            }
            ACTION_SILENT_SNAPSHOT -> {
                triggerSilentSnapshot()
                return START_STICKY
            }
            else -> {
                activeCameraId = intent?.getStringExtra(EXTRA_CAMERA_ID) ?: "0"
                startForegroundSession()
                return START_STICKY
            }
        }
    }

    private fun startForegroundSession() {
        val notification = buildNotification("Initializing headless Camera2 FGS...")
        startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        )

        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BISTA:ApexFgsCapture")?.apply {
            acquire(15 * 60 * 1000L) // Safety 15-min cap for Phase 0 lab tests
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
                    stopCaptureAndSelf()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    reportError("Camera error code=$error")
                    stopCaptureAndSelf()
                }
            }, cameraHandler)
        } catch (se: SecurityException) {
            reportError("Missing CAMERA permission: ${se.message}")
            stopCaptureAndSelf()
        } catch (e: Exception) {
            reportError("Open camera failed: ${e.message}")
            stopCaptureAndSelf()
        }
    }

    private fun triggerSilentSnapshot() {
        val cam = cameraDevice ?: return
        val sess = captureSession ?: return
        val surface = imageReader?.surface ?: return
        cameraHandler?.post {
            try {
                // Pure Camera2 STILL_CAPTURE without MediaActionSound
                val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(surface)
                }
                sess.capture(req.build(), null, cameraHandler)
                snapshotCounter.incrementAndGet()
                pushTelemetryAndNotification()
            } catch (e: Exception) {
                reportError("Silent snapshot failed: ${e.message}")
            }
        }
    }

    private fun pushTelemetryAndNotification() {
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
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun reportError(msg: String) {
        _telemetry.value = _telemetry.value.copy(lastError = msg)
    }

    private fun stopCaptureAndSelf() {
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
        if (_telemetry.value.isRunning) {
            stopCaptureAndSelf()
        }
        sessionExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL_ID,
            "BISTA Background Camera Lab",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setSound(null, null)
            enableVibration(false)
            description = "Android 17 Foreground Service for Screen-Off / Multitask Camera Capture Verification"
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(contentText: String): Notification {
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
