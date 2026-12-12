package com.bista.cinema

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.core.content.ContextCompat
import com.bista.camera.ndk.BistaNativeBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Application-scoped singleton orchestrator for BISTA Phase 1 Live Video-First Cinema Engine.
 * Owns Camera2 session, native Adreno 825 Vulkan 1.3 + 466Hz HyperGimbal engine,
 * 160 Mbps 10-bit HEVC recorder (with 15s Pre-Record Time-Machine), and zero-sound DNG snap.
 *
 * Kept application-scoped so Android 17 Foreground Service (BistaCaptureForegroundService)
 * can continue full-resolution stabilized video recording seamlessly while the screen is OFF.
 */
class BistaCinemaController private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "BistaCinemaCtrl"

        @Volatile private var instance: BistaCinemaController? = null

        fun getInstance(context: Context): BistaCinemaController {
            return instance ?: synchronized(this) {
                instance ?: BistaCinemaController(context.applicationContext).also { instance = it }
            }
        }
    }

    private data class FrameMeta(
        val skewNs: Long,
        val exposureNs: Long,
        val iso: Int,
        val rGain: Float,
        val gGain: Float,
        val bGain: Float,
        val ccm9: FloatArray,
        val result: TotalCaptureResult
    )

    private val _config = MutableStateFlow(CinemaConfig())
    val config: StateFlow<CinemaConfig> = _config.asStateFlow()

    private val _telemetry = MutableStateFlow(CinemaTelemetry())
    val telemetry: StateFlow<CinemaTelemetry> = _telemetry.asStateFlow()

    private val cameraManager = appContext.getSystemService(CameraManager::class.java)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)

    private val camThread = HandlerThread("BistaCinemaCamera").apply { start() }
    private val camHandler = Handler(camThread.looper)
    private val sessionExecutor = Executors.newSingleThreadExecutor()
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private val recorder = BistaCinemaRecorder(
        context = appContext,
        onAudioDb = { db ->
            _telemetry.update { it.copy(audioDb = db) }
        },
        onError = { err ->
            Log.e(TAG, "Recorder error: $err")
            _telemetry.update { it.copy(lastError = err) }
        }
    )

    @Volatile private var engineHandle: Long = 0L
    private var engineOutW = 0
    private var engineOutH = 0

    @Volatile private var previewSurface: Surface? = null
    @Volatile private var cameraDevice: CameraDevice? = null
    @Volatile private var captureSession: CameraCaptureSession? = null
    @Volatile private var liveReader: ImageReader? = null
    @Volatile private var dngSnapReader: ImageReader? = null
    @Volatile private var activeCharacteristics: CameraCharacteristics? = null
    @Volatile private var actualCameraId: String = "0"
    @Volatile private var logicalWideZoomRatio: Float = 1.0f
    @Volatile private var activeSensorOrientation: Int = 90
    @Volatile private var activeCfaPattern: Int = 3
    @Volatile private var activeBlackLevel: Float = 64f
    @Volatile private var activeWhiteLevel: Float = 1023f
    @Volatile private var activeInputIsHlg: Boolean = false
    @Volatile private var isHighSpeedActive: Boolean = false
    @Volatile private var isOpeningCamera: Boolean = false
    @Volatile private var openGeneration: Long = 0L

    private val metaLock = Any()
    private val metaRing = LinkedHashMap<Long, FrameMeta>(32, 0.75f, false)
    @Volatile private var latestMeta: FrameMeta? = null

    private val pendingLiveRawDngSnap = AtomicBoolean(false)
    private val dngSnapCounter = AtomicInteger(0)
    private val screenOffFrameCounter = AtomicLong(0L)
    private val isProcessingFrame = AtomicBoolean(false)

    private var fpsWindowStartNs = 0L
    private var fpsWindowCount = 0
    private var lastHudPushMs = 0L

    private var currentActiveAfRegion: MeteringRectangle? = null

    fun setNativeDiagnosticPath(path: String) {
        try {
            BistaNativeBridge.engineSetDiagnosticPath(path)
        } catch (t: Throwable) {
            Log.e(TAG, "engineSetDiagnosticPath failed: ${t.message}")
        }
    }

    fun copyLatestWaveform(outBins2048: IntArray): Boolean {
        val h = engineHandle
        if (h == 0L) return false
        return try {
            BistaNativeBridge.engineCopyWaveformScope(h, outBins2048)
        } catch (_: Throwable) {
            false
        }
    }

    fun startCamera() {
        camHandler.post {
            if (cameraDevice != null || isOpeningCamera) {
                pushEngineParamsLocked()
                return@post
            }
            openActiveCameraLocked(allowHlgRetry = true, allowUwFallback = true)
        }
    }

    fun stopCameraIfNotRecording() {
        camHandler.post {
            if (recorder.state == BistaCinemaRecorder.State.RECORDING) {
                // Keep camera + Vulkan + encoder running cleanly for Screen-Off FGS!
                detachPreviewSurfaceLocked()
                return@post
            }
            stopAllLocked()
        }
    }

    fun forceStopEverything() {
        camHandler.post {
            stopAllLocked()
        }
    }

    fun attachPreviewSurface(surface: Surface) {
        camHandler.post {
            if (!surface.isValid) return@post
            previewSurface = surface
            val h = engineHandle
            if (h != 0L) {
                val cfg = _config.value
                BistaNativeBridge.engineSetPreviewSurface(
                    h, surface, activeSensorOrientation, cfg.lens.isFront
                )
            }
        }
    }

    fun detachPreviewSurface() {
        camHandler.post {
            detachPreviewSurfaceLocked()
        }
    }

    private fun detachPreviewSurfaceLocked() {
        previewSurface = null
        val h = engineHandle
        if (h != 0L) {
            BistaNativeBridge.engineSetPreviewSurface(h, null, 0, false)
        }
    }

    fun updateConfig(transform: (CinemaConfig) -> CinemaConfig) {
        val prev = _config.value
        val next = transform(prev)
        if (prev == next) return
        _config.value = next

        val needsSessionRestart = (prev.lens != next.lens) ||
            (prev.mode != next.mode) ||
            (prev.colorMode == ColorScienceMode.HLG10) != (next.colorMode == ColorScienceMode.HLG10)

        camHandler.post {
            if (needsSessionRestart) {
                if (recorder.state == BistaCinemaRecorder.State.RECORDING) {
                    // Do not interrupt active recording on lens/mode switch
                    _config.value = prev
                    _telemetry.update { it.copy(statusBanner = "Stop REC before switching lens/mode") }
                    return@post
                }
                if (recorder.state == BistaCinemaRecorder.State.PRE_RECORD_ARMED) {
                    disarmPreRecordLocked()
                }
                closeCameraLocked()
                openActiveCameraLocked(allowHlgRetry = true, allowUwFallback = true)
                if (next.preRecordEnabled) {
                    armPreRecordLocked()
                }
            } else {
                // Handle live Pre-Record toggle
                if (prev.preRecordEnabled != next.preRecordEnabled &&
                    recorder.state != BistaCinemaRecorder.State.RECORDING
                ) {
                    if (next.preRecordEnabled) armPreRecordLocked() else disarmPreRecordLocked()
                }
                // Live Vulkan + Camera2 parameter update (zero session restart!)
                if (prev.gimbalMode != next.gimbalMode && engineHandle != 0L) {
                    BistaNativeBridge.engineResetStabilizer(engineHandle)
                }
                pushEngineParamsLocked()
                applyLiveRepeatingRequestLocked()
            }
        }
    }

    fun tapToFocus(normX: Float, normY: Float) {
        camHandler.post {
            val cc = activeCharacteristics ?: return@post
            val activeArray = cc.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@post
            // Map portrait/landscape tap into active array coordinates
            val cx = (normX.coerceIn(0.05f, 0.95f) * activeArray.width()).toInt()
            val cy = (normY.coerceIn(0.05f, 0.95f) * activeArray.height()).toInt()
            val half = (minOf(activeArray.width(), activeArray.height()) * 0.08f).toInt().coerceAtLeast(64)
            val left = (cx - half).coerceIn(0, activeArray.width() - 2)
            val top = (cy - half).coerceIn(0, activeArray.height() - 2)
            val w = (half * 2).coerceAtMost(activeArray.width() - left)
            val h = (half * 2).coerceAtMost(activeArray.height() - top)
            currentActiveAfRegion = MeteringRectangle(left, top, w, h, MeteringRectangle.METERING_WEIGHT_MAX - 1)
            _config.update { it.copy(autoFocus = true) }
            applyLiveRepeatingRequestLocked(triggerAf = true)
        }
    }

    fun startRecording(): Boolean {
        var started = false
        val latch = java.util.concurrent.CountDownLatch(1)
        camHandler.post {
            try {
                if (cameraDevice == null) {
                    openActiveCameraLocked(allowHlgRetry = true, allowUwFallback = true)
                }
                val h = engineHandle
                if (h == 0L) {
                    _telemetry.update { it.copy(lastError = "Vulkan engine not initialized") }
                    return@post
                }
                val cfg = _config.value
                // If already PRE_RECORD_ARMED, recorder reuses its existing attached encoder surface!
                val wasPreRec = (recorder.state == BistaCinemaRecorder.State.PRE_RECORD_ARMED)
                val roll = _telemetry.value.horizonRollDeg
                val orientationHint = if (cfg.gimbalMode == HyperGimbalMode.HORIZON_360) {
                    0 // 360° Horizon Lock always delivers true level landscape pixels
                } else {
                    when {
                        roll in -135f..-45f -> 90   // Upright portrait
                        roll in 45f..135f -> 270    // Reverse portrait
                        roll > 135f || roll < -135f -> 180 // Reverse landscape
                        else -> 0                   // Standard landscape
                    }
                }
                val handle = recorder.startRecording(cfg, orientationHint)
                if (handle != null) {
                    if (!wasPreRec) {
                        BistaNativeBridge.engineSetEncoderSurface(h, handle.inputSurface, handle.is10Bit)
                    }
                    screenOffFrameCounter.set(0L)
                    started = true
                    _telemetry.update {
                        it.copy(
                            isRecording = true,
                            isPreRecordArmed = false,
                            activeCodecName = handle.codecName,
                            statusBanner = if (wasPreRec) "REC + Pre-Record Flushed!" else "REC ${cfg.mode.shortLabel} ${cfg.bitrateMbps}Mbps",
                            lastError = null
                        )
                    }
                }
            } finally {
                latch.countDown()
            }
        }
        try { latch.await(3, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Throwable) {}
        return started
    }

    fun stopRecording(): BistaCinemaRecorder.FinalizedClip? {
        var clip: BistaCinemaRecorder.FinalizedClip? = null
        val latch = java.util.concurrent.CountDownLatch(1)
        camHandler.post {
            try {
                val h = engineHandle
                if (h != 0L) {
                    BistaNativeBridge.engineSetEncoderSurface(h, null, false)
                }
                clip = recorder.stopAll()
                val savedLabel = clip?.let {
                    "${it.displayName} (${it.framesWritten}f / ${it.durationMs / 1000}s)"
                }
                _telemetry.update {
                    it.copy(
                        isRecording = false,
                        isPreRecordArmed = false,
                        preRecordBufferedSec = 0f,
                        recordingElapsedMs = 0L,
                        lastSavedMedia = savedLabel ?: it.lastSavedMedia,
                        statusBanner = if (savedLabel != null) "Saved: ${clip!!.displayName}" else "Stopped"
                    )
                }
                // Re-arm Pre-Record automatically if user had Pre-Record enabled
                if (_config.value.preRecordEnabled && cameraDevice != null) {
                    armPreRecordLocked()
                }
            } finally {
                latch.countDown()
            }
        }
        try { latch.await(3, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Throwable) {}
        return clip
    }

    /**
     * Captures a full-resolution 100% silent lossless Adobe DNG (.dng) into Pictures/BISTA/.
     * Works during viewfinder idle, active 4K60 video recording, AND screen-off FGS!
     */
    fun captureSilentDng() {
        camHandler.post {
            val cfg = _config.value
            if (cfg.mode.isRawIsp) {
                pendingLiveRawDngSnap.set(true)
                _telemetry.update { it.copy(statusBanner = "Capturing Silent RAW DNG...") }
                return@post
            }
            val cam = cameraDevice
            val sess = captureSession
            val rawReader = dngSnapReader
            if (cam == null || sess == null || rawReader == null) {
                _telemetry.update { it.copy(statusBanner = "RAW DNG snap unavailable in current HFR session") }
                return@post
            }
            try {
                // Pure Camera2 RAW_SENSOR capture — ZERO MediaActionSound, ZERO HAL JPEG!
                val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(rawReader.surface)
                    applyCommonControls(this, cfg)
                }
                sess.capture(req.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        synchronized(metaLock) {
                            latestMeta = extractFrameMeta(result)
                            val ts = result.get(TotalCaptureResult.SENSOR_TIMESTAMP)
                            if (ts != null) {
                                metaRing[ts] = latestMeta!!
                            }
                        }
                    }
                }, camHandler)
                _telemetry.update { it.copy(statusBanner = "Silent DNG fired...") }
            } catch (e: Exception) {
                Log.e(TAG, "Silent DNG capture failed: ${e.message}")
                _telemetry.update { it.copy(lastError = "Silent DNG failed: ${e.message}") }
            }
        }
    }

    private fun armPreRecordLocked() {
        val h = engineHandle
        if (h == 0L || recorder.state != BistaCinemaRecorder.State.IDLE) return
        val handle = recorder.armPreRecord(_config.value)
        if (handle != null) {
            BistaNativeBridge.engineSetEncoderSurface(h, handle.inputSurface, handle.is10Bit)
            _telemetry.update {
                it.copy(
                    isPreRecordArmed = true,
                    activeCodecName = handle.codecName,
                    statusBanner = "PRE-REC 15s Time-Machine Armed"
                )
            }
        }
    }

    private fun disarmPreRecordLocked() {
        if (recorder.state != BistaCinemaRecorder.State.PRE_RECORD_ARMED) return
        val h = engineHandle
        if (h != 0L) {
            BistaNativeBridge.engineSetEncoderSurface(h, null, false)
        }
        recorder.stopAll()
        _telemetry.update {
            it.copy(
                isPreRecordArmed = false,
                preRecordBufferedSec = 0f,
                statusBanner = "Pre-Record Disarmed"
            )
        }
    }

    private fun ensureVulkanEngineLocked(outW: Int, outH: Int) {
        if (engineHandle != 0L && engineOutW == outW && engineOutH == outH) {
            return
        }
        if (engineHandle != 0L) {
            try { BistaNativeBridge.engineDestroy(engineHandle) } catch (_: Throwable) {}
            engineHandle = 0L
        }
        val h = try {
            BistaNativeBridge.engineCreate(outW, outH, outW, outH)
        } catch (t: Throwable) {
            Log.e(TAG, "engineCreate threw: ${t.message}", t)
            _telemetry.update { it.copy(lastError = "Vulkan engine error: ${t.message}") }
            return
        }
        if (h == 0L) {
            _telemetry.update { it.copy(lastError = "Failed to initialize Adreno 825 Vulkan 1.3 Engine") }
            return
        }
        engineHandle = h
        engineOutW = outW
        engineOutH = outH
    }

    private fun openActiveCameraLocked(allowHlgRetry: Boolean, allowUwFallback: Boolean) {
        try {
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                isOpeningCamera = false
                _telemetry.update { it.copy(lastError = "Missing CAMERA permission") }
                return
            }

            isOpeningCamera = true
            val myGen = ++openGeneration
            val cfg = _config.value
            val requestedId = if (!allowUwFallback && cfg.lens == BistaLens.ULTRAWIDE_06X) "3" else cfg.lens.cameraId
            logicalWideZoomRatio = 1.0f

            val cc = try {
                cameraManager.getCameraCharacteristics(requestedId)
            } catch (e: Exception) {
                if (allowUwFallback && cfg.lens == BistaLens.ULTRAWIDE_06X) {
                    openActiveCameraLocked(allowHlgRetry, allowUwFallback = false)
                    return
                }
                isOpeningCamera = false
                _telemetry.update { it.copy(lastError = "Camera $requestedId unavailable: ${e.message}") }
                return
            }

            actualCameraId = requestedId
            activeCharacteristics = cc
            activeSensorOrientation = cc.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: if (cfg.lens.isFront) 270 else 90
            activeCfaPattern = cc.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) ?: cfg.lens.defaultCfa
            activeWhiteLevel = (cc.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL) ?: 1023).toFloat()
            val bl = cc.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)
            activeBlackLevel = if (bl != null) bl.getOffsetForIndex(0, 0).toFloat() else 64f

            if (requestedId == "3" && cfg.lens == BistaLens.ULTRAWIDE_06X) {
                val zRange = cc.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                logicalWideZoomRatio = (zRange?.lower ?: 0.6f).coerceIn(0.5f, 1.0f)
            }

            ensureVulkanEngineLocked(cfg.mode.outWidth, cfg.mode.outHeight)
            if (engineHandle == 0L) {
                isOpeningCamera = false
                return
            }

            previewSurface?.takeIf { it.isValid }?.let { surf ->
                BistaNativeBridge.engineSetPreviewSurface(engineHandle, surf, activeSensorOrientation, cfg.lens.isFront)
            }
            BistaNativeBridge.engineResetStabilizer(engineHandle)
            pushEngineParamsLocked()

            cameraManager.openCamera(requestedId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (myGen != openGeneration) {
                        try { camera.close() } catch (_: Throwable) {}
                        return
                    }
                    isOpeningCamera = false
                    cameraDevice = camera
                    configureSessionLocked(camera, cc, myGen, allowHlg = allowHlgRetry, allowDualRawSnap = true)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    try { camera.close() } catch (_: Throwable) {}
                    if (myGen == openGeneration) {
                        isOpeningCamera = false
                        if (cameraDevice === camera) cameraDevice = null
                        _telemetry.update { it.copy(isCameraActive = false, statusBanner = "Camera disconnected") }
                    }
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    try { camera.close() } catch (_: Throwable) {}
                    if (myGen != openGeneration) return
                    isOpeningCamera = false
                    if (cameraDevice === camera) cameraDevice = null
                    if (allowUwFallback && cfg.lens == BistaLens.ULTRAWIDE_06X && requestedId == "2") {
                        Log.w(TAG, "Hidden UW ID=2 open error=$error; falling back to logical ID=3 wide zoom")
                        openActiveCameraLocked(allowHlgRetry, allowUwFallback = false)
                    } else {
                        _telemetry.update { it.copy(isCameraActive = false, lastError = "Camera $requestedId error=$error") }
                    }
                }
            }, camHandler)
        } catch (t: Throwable) {
            isOpeningCamera = false
            val cfg = _config.value
            if (allowUwFallback && cfg.lens == BistaLens.ULTRAWIDE_06X && actualCameraId == "2") {
                Log.w(TAG, "Hidden UW ID=2 exception; falling back to logical ID=3: ${t.message}")
                openActiveCameraLocked(allowHlgRetry, allowUwFallback = false)
            } else {
                Log.e(TAG, "openActiveCameraLocked failed: ${t.message}", t)
                _telemetry.update { it.copy(lastError = "openCamera failed: ${t.message}") }
            }
        }
    }

    private fun createSafeImageReader(width: Int, height: Int, format: Int, maxImages: Int, usage: Long): ImageReader {
        return try {
            ImageReader.newInstance(width, height, format, maxImages, usage)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "ImageReader($width x $height fmt=$format usage=$usage) rejected; retrying default usage: ${e.message}")
            ImageReader.newInstance(width, height, format, maxImages)
        }
    }

    private fun configureSessionLocked(
        camera: CameraDevice,
        cc: CameraCharacteristics,
        myGen: Long,
        allowHlg: Boolean,
        allowDualRawSnap: Boolean
    ) {
        try {
            if (myGen != openGeneration) return
            val cfg = _config.value
            val mode = cfg.mode
            val map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return

            closeReadersLocked()

            // 1) Check ConstrainedHighSpeed path (FHD 120fps / 240fps on Rear Main)
            val wantsHfr = mode.isHighSpeedSession
            val hfrSize = Size(1920, 1080)
            val hfrRanges = try { map.getHighSpeedVideoFpsRangesFor(hfrSize) } catch (_: Throwable) { null }
            val chosenHfrRange = if (wantsHfr && hfrRanges != null) {
                hfrRanges.firstOrNull { it.lower == mode.targetFps && it.upper == mode.targetFps }
                    ?: hfrRanges.firstOrNull { it.upper == mode.targetFps }
            } else null

            if (wantsHfr && chosenHfrRange != null) {
                isHighSpeedActive = true
                activeInputIsHlg = false
                val reader = createSafeImageReader(
                    hfrSize.width, hfrSize.height, ImageFormat.PRIVATE, 8, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE
                )
                reader.setOnImageAvailableListener({ r -> onLiveYuvImageAvailable(r) }, camHandler)
                liveReader = reader

                val outConfig = OutputConfiguration(reader.surface)
                val sessCfg = SessionConfiguration(
                    SessionConfiguration.SESSION_HIGH_SPEED,
                    listOf(outConfig),
                    sessionExecutor,
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: CameraCaptureSession) {
                            camHandler.post {
                                if (myGen != openGeneration) {
                                    try { session.close() } catch (_: Throwable) {}
                                    return@post
                                }
                                captureSession = session
                                _telemetry.update {
                                    it.copy(
                                        isCameraActive = true,
                                        actualCameraId = actualCameraId,
                                        statusBanner = "HFR ${chosenHfrRange.upper}fps Live (Cam $actualCameraId)",
                                        lastError = null
                                    )
                                }
                                applyLiveRepeatingRequestLocked(overrideHfrRange = chosenHfrRange)
                            }
                        }

                        override fun onConfigureFailed(session: CameraCaptureSession) {
                            camHandler.post {
                                if (myGen != openGeneration) return@post
                                Log.e(TAG, "High-speed session configure failed")
                                _telemetry.update { it.copy(lastError = "HFR ${mode.targetFps}fps configure failed") }
                            }
                        }
                    }
                )
                camera.createCaptureSession(sessCfg)
                return
            }

            // 2) Standard / DirectRAW / HLG10 4K60 / Front 4K TAA-SR path
            isHighSpeedActive = false
            val outputs = ArrayList<OutputConfiguration>()

            if (mode.isRawIsp) {
                // Live 16-bit Bayer RAW stream directly into Vulkan Malvar-He-Cutler ISP!
                val rawSizes = map.getOutputSizes(ImageFormat.RAW_SENSOR)
                val rawSize = pickBestRawSize(rawSizes, prefer16x9 = (cfg.lens == BistaLens.MAIN_1X))
                activeInputIsHlg = false

                val reader = createSafeImageReader(
                    rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 6,
                    HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_CPU_READ_OFTEN
                )
                reader.setOnImageAvailableListener({ r -> onLiveRaw16ImageAvailable(r) }, camHandler)
                liveReader = reader
                outputs.add(OutputConfiguration(reader.surface))
            } else {
                // Exp-04 verified zero-copy YUV_420_888 HardwareBuffer -> Adreno 825 Vulkan YCbCr (extFmt=647)
                // (use PRIVATE only when explicitly requesting HW HLG10 10-bit input profile)
                val drProfiles = cc.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)
                val supportsHlg10 = drProfiles?.supportedProfiles?.contains(DynamicRangeProfiles.HLG10) == true
                val useHlg = allowHlg && cfg.colorMode == ColorScienceMode.HLG10 && supportsHlg10
                activeInputIsHlg = useHlg

                val liveFmt = if (useHlg) ImageFormat.PRIVATE else ImageFormat.YUV_420_888
                val availSizes = map.getOutputSizes(liveFmt) ?: map.getOutputSizes(ImageFormat.YUV_420_888)
                val streamSize = pickBestStreamSize(availSizes, mode.outWidth, mode.outHeight)

                val reader = createSafeImageReader(
                    streamSize.width, streamSize.height, liveFmt, 6, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE
                )
                reader.setOnImageAvailableListener({ r -> onLiveYuvImageAvailable(r) }, camHandler)
                liveReader = reader

                val liveOut = OutputConfiguration(reader.surface).apply {
                    if (useHlg) {
                        dynamicRangeProfile = DynamicRangeProfiles.HLG10
                    }
                }
                outputs.add(liveOut)

                // Simultaneous LEVEL_3 full-res RAW_SENSOR reader for instant Zero-Sound DNG snaps!
                val rawSizes = map.getOutputSizes(ImageFormat.RAW_SENSOR)
                if (allowDualRawSnap && !useHlg && rawSizes != null && rawSizes.isNotEmpty()) {
                    val maxRaw = rawSizes.maxByOrNull { it.width * it.height }!!
                    val snapReader = ImageReader.newInstance(maxRaw.width, maxRaw.height, ImageFormat.RAW_SENSOR, 2)
                    snapReader.setOnImageAvailableListener({ r -> onDngSnapImageAvailable(r) }, camHandler)
                    dngSnapReader = snapReader
                    outputs.add(OutputConfiguration(snapReader.surface))
                }
            }

            pushEngineParamsLocked()

            val sessCfg = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                sessionExecutor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        camHandler.post {
                            if (myGen != openGeneration) {
                                try { session.close() } catch (_: Throwable) {}
                                return@post
                            }
                            captureSession = session
                            val tag = buildString {
                                append(cfg.lens.label)
                                append(" • ")
                                append(mode.shortLabel)
                                if (activeInputIsHlg) append(" • HW-HLG10")
                                if (mode.isRawIsp) append(" • LIVE RAW16")
                            }
                            _telemetry.update {
                                it.copy(
                                    isCameraActive = true,
                                    actualCameraId = actualCameraId,
                                    statusBanner = tag,
                                    lastError = null
                                )
                            }
                            applyLiveRepeatingRequestLocked()
                            if (_config.value.preRecordEnabled && recorder.state == BistaCinemaRecorder.State.IDLE) {
                                armPreRecordLocked()
                            }
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        camHandler.post {
                            if (myGen != openGeneration) return@post
                            if (activeInputIsHlg && allowHlg) {
                                Log.w(TAG, "HLG10 session configure failed; retrying STANDARD YUV")
                                configureSessionLocked(camera, cc, myGen, allowHlg = false, allowDualRawSnap = allowDualRawSnap)
                            } else if (allowDualRawSnap && dngSnapReader != null) {
                                Log.w(TAG, "Dual YUV+RAW session configure failed; retrying single-stream YUV")
                                configureSessionLocked(camera, cc, myGen, allowHlg = false, allowDualRawSnap = false)
                            } else {
                                Log.e(TAG, "Camera2 session configure failed for cam=$actualCameraId")
                                _telemetry.update { it.copy(lastError = "Camera session configure failed (cam $actualCameraId)") }
                            }
                        }
                    }
                }
            )
            camera.createCaptureSession(sessCfg)
        } catch (t: Throwable) {
            Log.e(TAG, "configureSessionLocked exception: ${t.message}", t)
            if (allowDualRawSnap && dngSnapReader != null) {
                configureSessionLocked(camera, cc, myGen, allowHlg = false, allowDualRawSnap = false)
            } else {
                _telemetry.update { it.copy(lastError = "Camera configure error: ${t.message}") }
            }
        }
    }

    private fun applyLiveRepeatingRequestLocked(
        triggerAf: Boolean = false,
        overrideHfrRange: Range<Int>? = null
    ) {
        val cam = cameraDevice ?: return
        val sess = captureSession ?: return
        val surface = liveReader?.surface ?: return
        val cfg = _config.value

        try {
            val builder = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(surface)
                applyCommonControls(this, cfg, overrideHfrRange)
                if (triggerAf) {
                    set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                }
            }

            val cb = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult
                ) {
                    val m = extractFrameMeta(result)
                    synchronized(metaLock) {
                        latestMeta = m
                        val ts = result.get(TotalCaptureResult.SENSOR_TIMESTAMP)
                        if (ts != null) {
                            metaRing[ts] = m
                            if (metaRing.size > 24) {
                                val firstKey = metaRing.keys.firstOrNull()
                                if (firstKey != null) metaRing.remove(firstKey)
                            }
                        }
                    }
                }
            }

            if (isHighSpeedActive && sess is android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession) {
                val burst = sess.createHighSpeedRequestList(builder.build())
                sess.setRepeatingBurst(burst, cb, camHandler)
            } else {
                sess.setRepeatingRequest(builder.build(), cb, camHandler)
            }
        } catch (e: Exception) {
            Log.e(TAG, "setRepeatingRequest failed: ${e.message}")
            _telemetry.update { it.copy(lastError = "CaptureRequest error: ${e.message}") }
        }
    }

    private fun applyCommonControls(
        req: CaptureRequest.Builder,
        cfg: CinemaConfig,
        overrideHfrRange: Range<Int>? = null
    ) {
        val cc = activeCharacteristics
        // Always disable Xiaomi HAL video EIS so it never fights BISTA HyperGimbal!
        req.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)

        // OIS control: automatically OFF in HYPERGIMBAL / HORIZON_360 (verified Exp-11 requirement!)
        req.set(
            CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
            if (cfg.effectiveOisOn) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
            else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF
        )

        // Minimize OEM over-sharpening/plastic NR for clean cinema texture
        if (!cfg.mode.isRawIsp) {
            req.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF)
            req.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL)
        }

        // Target FPS range
        if (overrideHfrRange != null) {
            req.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, overrideHfrRange)
        } else if (cc != null) {
            val avail = cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            val targetFps = cfg.mode.targetFps
            val chosen = avail?.firstOrNull { it.lower == targetFps && it.upper == targetFps }
                ?: avail?.firstOrNull { it.upper == targetFps }
                ?: avail?.maxByOrNull { it.upper }
            if (chosen != null) {
                req.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, chosen)
            }
        }

        // Logical ultra-wide fallback zoom ratio
        if (logicalWideZoomRatio < 0.99f) {
            req.set(CaptureRequest.CONTROL_ZOOM_RATIO, logicalWideZoomRatio)
        }

        // Exposure: Auto vs Full Manual (ISO 50..2239 analog verified + Shutter 51us..1s)
        if (cfg.autoExposure || isHighSpeedActive) {
            req.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        } else {
            val isoRange = cc?.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val expRange = cc?.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val iso = if (isoRange != null) cfg.manualIso.coerceIn(isoRange.lower, isoRange.upper) else cfg.manualIso
            val maxFrameDur = (1_000_000_000L / cfg.mode.targetFps.coerceAtLeast(15))
            val shutter = if (expRange != null) {
                cfg.manualShutterNs.coerceIn(expRange.lower, minOf(expRange.upper, maxFrameDur))
            } else {
                cfg.manualShutterNs.coerceAtMost(maxFrameDur)
            }
            req.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            req.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            req.set(CaptureRequest.SENSOR_EXPOSURE_TIME, shutter)
        }

        // Focus: Continuous Video AF vs Manual Focus (diopters)
        if (cfg.autoFocus) {
            req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            currentActiveAfRegion?.let { region ->
                req.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
                req.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
            }
        } else {
            val minFocusDist = cc?.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 10f
            req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            req.set(CaptureRequest.LENS_FOCUS_DISTANCE, cfg.focusDiopters.coerceIn(0f, minFocusDist))
        }
    }

    private fun onLiveYuvImageAvailable(reader: ImageReader) {
        val image = try { reader.acquireLatestImage() } catch (_: Throwable) { null } ?: return
        if (!isProcessingFrame.compareAndSet(false, true)) {
            image.close()
            return
        }
        try {
            val h = engineHandle
            val hb = image.hardwareBuffer
            if (h != 0L && hb != null) {
                val tsNs = image.timestamp
                val meta = lookupMeta(tsNs)
                val skewNs = meta?.skewNs ?: _config.value.lens.defaultRsSkewNs
                val expNs = meta?.exposureNs ?: 8_000_000L

                val tel = BistaNativeBridge.engineProcessYuvHardwareBuffer(h, hb, tsNs, skewNs, expNs)
                hb.close()
                onFrameProcessedTelemetry(tsNs, skewNs, meta, tel)
            } else {
                hb?.close()
            }
        } catch (e: Exception) {
            Log.e(TAG, "YUV frame processing error: ${e.message}")
        } finally {
            image.close()
            isProcessingFrame.set(false)
        }
    }

    private fun onLiveRaw16ImageAvailable(reader: ImageReader) {
        val image = try { reader.acquireLatestImage() } catch (_: Throwable) { null } ?: return
        if (!isProcessingFrame.compareAndSet(false, true)) {
            image.close()
            return
        }
        try {
            val h = engineHandle
            val tsNs = image.timestamp
            val meta = lookupMeta(tsNs)

            // Update Vulkan RAW WB/CCM from live CaptureResult before dispatch!
            if (meta != null) {
                pushEngineParamsLocked(meta)
            }

            if (h != 0L && image.planes.isNotEmpty()) {
                val plane = image.planes[0]
                val skewNs = meta?.skewNs ?: _config.value.lens.defaultRsSkewNs
                val expNs = meta?.exposureNs ?: 16_000_000L
                val tel = BistaNativeBridge.engineProcessRaw16Buffer(
                    h,
                    plane.buffer,
                    plane.rowStride,
                    image.width,
                    image.height,
                    tsNs,
                    skewNs,
                    expNs
                )
                onFrameProcessedTelemetry(tsNs, skewNs, meta, tel)
            }

            // If user triggered Silent DNG Snap during Live RAW mode, save this exact RAW frame cleanly!
            if (pendingLiveRawDngSnap.compareAndSet(true, false)) {
                val cc = activeCharacteristics
                val res = meta?.result
                if (cc != null && res != null) {
                    saveDngSync(image, cc, res)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "RAW16 frame processing error: ${e.message}")
        } finally {
            image.close()
            isProcessingFrame.set(false)
        }
    }

    private fun onDngSnapImageAvailable(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (_: Throwable) { null } ?: return
        val cc = activeCharacteristics
        val res = lookupMeta(image.timestamp)?.result
        if (cc != null && res != null) {
            ioExecutor.execute {
                try {
                    saveDngSync(image, cc, res)
                } finally {
                    image.close()
                }
            }
        } else {
            image.close()
        }
    }

    private fun saveDngSync(image: Image, cc: CameraCharacteristics, result: TotalCaptureResult) {
        try {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val filename = "BISTA_RAW_${actualCameraId}_$ts.dng"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BISTA")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = appContext.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return
            appContext.contentResolver.openOutputStream(uri)?.use { os ->
                DngCreator(cc, result).use { creator ->
                    creator.writeImage(os, image)
                }
            }
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            appContext.contentResolver.update(uri, done, null, null)
            val cnt = dngSnapCounter.incrementAndGet()
            _telemetry.update {
                it.copy(
                    dngSnapCount = cnt,
                    lastSavedMedia = filename,
                    statusBanner = "Silent DNG saved ($filename)"
                )
            }
            Log.i(TAG, "Saved zero-sound full-res DNG: $filename (${image.width}x${image.height})")
        } catch (e: Exception) {
            Log.e(TAG, "saveDngSync error: ${e.message}")
            _telemetry.update { it.copy(lastError = "DNG save failed: ${e.message}") }
        }
    }

    private fun onFrameProcessedTelemetry(
        tsNs: Long,
        skewNs: Long,
        meta: FrameMeta?,
        tel: FloatArray
    ) {
        if (fpsWindowStartNs == 0L) {
            fpsWindowStartNs = tsNs
            fpsWindowCount = 0
        } else {
            fpsWindowCount++
        }
        val isInteractive = powerManager?.isInteractive ?: true
        if (!isInteractive && recorder.state == BistaCinemaRecorder.State.RECORDING) {
            screenOffFrameCounter.incrementAndGet()
        }

        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastHudPushMs < 100L) return // Smooth 10 Hz HUD updates (zero UI thrashing!)
        lastHudPushMs = nowMs

        val spanSec = (tsNs - fpsWindowStartNs).coerceAtLeast(1L) / 1e9
        val fps = if (spanSec >= 0.25 && fpsWindowCount > 0) {
            val f = fpsWindowCount / spanSec
            if (spanSec >= 1.0) {
                fpsWindowStartNs = tsNs
                fpsWindowCount = 0
            }
            f
        } else {
            _telemetry.value.measuredFps
        }

        val therm = powerManager?.currentThermalStatus ?: 0
        val headroom = try { powerManager?.getThermalHeadroom(10) ?: -1f } catch (_: Throwable) { -1f }

        _telemetry.update {
            it.copy(
                isCameraActive = true,
                isRecording = recorder.state == BistaCinemaRecorder.State.RECORDING,
                isPreRecordArmed = recorder.state == BistaCinemaRecorder.State.PRE_RECORD_ARMED,
                preRecordBufferedSec = recorder.preRecordBufferedSec(),
                recordingElapsedMs = recorder.recordingElapsedMs(),
                recordedFrames = recorder.recordedFramesCount(),
                screenOffFrames = screenOffFrameCounter.get(),
                measuredFps = fps,
                gpuMs = tel.getOrElse(0) { 0f },
                horizonRollDeg = tel.getOrElse(1) { 0f },
                gyroHz = tel.getOrElse(2) { 0f },
                cropScale = tel.getOrElse(3) { 1f },
                avgLuma = tel.getOrElse(4) { 0f },
                clippedPct = tel.getOrElse(5) { 0f },
                liveIso = meta?.iso ?: it.liveIso,
                liveShutterNs = meta?.exposureNs ?: it.liveShutterNs,
                liveRsSkewMs = skewNs / 1e6f,
                thermalStatus = therm,
                thermalHeadroom10s = headroom
            )
        }
    }

    private fun pushEngineParamsLocked(meta: FrameMeta? = latestMeta) {
        val h = engineHandle
        if (h == 0L) return
        val cfg = _config.value

        var flags = 0
        if (cfg.previewLutOn) flags = flags or 1
        if (cfg.peakingOn) flags = flags or 2
        if (cfg.zebraOn) flags = flags or 4
        if (activeInputIsHlg) flags = flags or 8
        if (cfg.lens.isFront) flags = flags or 16

        val floats = FloatArray(22)
        floats[0] = cfg.zoomFactor
        floats[1] = cfg.lens.defaultFocalNorm
        floats[2] = if (cfg.lens == BistaLens.FRONT_4K || cfg.zoomFactor > 1.2f) 0.35f else 0.0f
        floats[3] = cfg.peakingStrength
        floats[4] = cfg.zebraThreshold
        floats[5] = cfg.evComp
        floats[6] = cfg.wbTemp
        floats[7] = cfg.wbTint
        floats[8] = activeBlackLevel
        floats[9] = activeWhiteLevel
        floats[10] = meta?.rGain ?: 1.85f
        floats[11] = meta?.gGain ?: 1.00f
        floats[12] = meta?.bGain ?: 1.65f
        val ccm = meta?.ccm9 ?: floatArrayOf(
            1.52f, -0.38f, -0.14f,
            -0.18f, 1.34f, -0.16f,
            0.02f, -0.30f, 1.28f
        )
        for (i in 0 until 9) floats[13 + i] = ccm[i]

        BistaNativeBridge.engineUpdateParams(
            handle = h,
            gimbalMode = cfg.gimbalMode.nativeCode,
            colorMode = cfg.colorMode.nativeCode,
            flags = flags,
            sensorOrientationDeg = activeSensorOrientation,
            cfaPattern = activeCfaPattern,
            floats22 = floats
        )
    }

    private fun extractFrameMeta(result: TotalCaptureResult): FrameMeta {
        val skew = result.get(TotalCaptureResult.SENSOR_ROLLING_SHUTTER_SKEW)
            ?: _config.value.lens.defaultRsSkewNs
        val exp = result.get(TotalCaptureResult.SENSOR_EXPOSURE_TIME) ?: 8_000_000L
        val iso = result.get(TotalCaptureResult.SENSOR_SENSITIVITY) ?: 100

        val gains: RggbChannelVector? = result.get(TotalCaptureResult.COLOR_CORRECTION_GAINS)
        val rGain = gains?.red?.coerceIn(0.5f, 6.0f) ?: 1.85f
        val gGain = if (gains != null) ((gains.greenEven + gains.greenOdd) * 0.5f).coerceIn(0.5f, 3.0f) else 1.0f
        val bGain = gains?.blue?.coerceIn(0.5f, 6.0f) ?: 1.65f

        val ccm = floatArrayOf(
            1.52f, -0.38f, -0.14f,
            -0.18f, 1.34f, -0.16f,
            0.02f, -0.30f, 1.28f
        )
        val xform: ColorSpaceTransform? = result.get(TotalCaptureResult.COLOR_CORRECTION_TRANSFORM)
        if (xform != null) {
            for (r in 0 until 3) {
                for (c in 0 until 3) {
                    val v = xform.getElement(c, r).toFloat()
                    if (v.isFinite()) ccm[r * 3 + c] = v
                }
            }
        }
        return FrameMeta(skew, exp, iso, rGain, gGain, bGain, ccm, result)
    }

    private fun lookupMeta(tsNs: Long): FrameMeta? = synchronized(metaLock) {
        metaRing[tsNs] ?: latestMeta
    }

    private fun pickBestRawSize(sizes: Array<Size>?, prefer16x9: Boolean): Size {
        if (sizes == null || sizes.isEmpty()) return Size(4096, 3072)
        if (prefer16x9) {
            val widescreen = sizes.firstOrNull { it.width == 4096 && it.height == 2304 }
            if (widescreen != null) return widescreen
        }
        return sizes.maxByOrNull { it.width * it.height } ?: sizes[0]
    }

    private fun pickBestStreamSize(sizes: Array<Size>?, targetW: Int, targetH: Int): Size {
        if (sizes == null || sizes.isEmpty()) return Size(1920, 1080)
        // Exact match first (e.g., 3840x2160 on Rear Main)
        sizes.firstOrNull { it.width == targetW && it.height == targetH }?.let { return it }
        // Otherwise pick highest resolution up to targetW (e.g., 2592x1944 on Front OV20B -> 1.5x TAA-SR 4K!)
        val underOrEqual = sizes.filter { it.width <= targetW && it.height <= targetH }
        return underOrEqual.maxByOrNull { it.width * it.height }
            ?: sizes.maxByOrNull { it.width * it.height }
            ?: sizes[0]
    }

    private fun closeReadersLocked() {
        try { liveReader?.close() } catch (_: Throwable) {}
        try { dngSnapReader?.close() } catch (_: Throwable) {}
        liveReader = null
        dngSnapReader = null
        if (engineHandle != 0L) {
            BistaNativeBridge.engineClearCameraCache(engineHandle)
        }
    }

    private fun closeCameraLocked() {
        openGeneration++
        isOpeningCamera = false
        try { captureSession?.stopRepeating() } catch (_: Throwable) {}
        try { captureSession?.close() } catch (_: Throwable) {}
        try { cameraDevice?.close() } catch (_: Throwable) {}
        captureSession = null
        cameraDevice = null
        closeReadersLocked()
        _telemetry.update { it.copy(isCameraActive = false) }
    }

    private fun stopAllLocked() {
        if (engineHandle != 0L) {
            BistaNativeBridge.engineSetEncoderSurface(engineHandle, null, false)
        }
        recorder.stopAll()
        closeCameraLocked()
        if (engineHandle != 0L) {
            BistaNativeBridge.engineDestroy(engineHandle)
            engineHandle = 0L
            engineOutW = 0
            engineOutH = 0
        }
        _telemetry.update {
            it.copy(
                isCameraActive = false,
                isRecording = false,
                isPreRecordArmed = false,
                preRecordBufferedSec = 0f,
                recordingElapsedMs = 0L
            )
        }
    }
}
