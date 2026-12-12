package com.bista.cinema

/**
 * Verified POCO F7 (25053PC47G / onyx) physical sensors discovered in Phase 0:
 *  - ID "0": Rear Main IMX882 (4096x3072 / 4096x2304, BGGR, RS=26.26ms, HLG10, OIS, LEVEL_3)
 *  - ID "2": Hidden Rear Ultra-Wide OV08F (3264x2448, LEVEL_3, RAW16+RAW10) [fallback logical "3"]
 *  - ID "1": Front OV20B (2592x1944, RS=19.44ms, LEVEL_3, RAW16+RAW10 -> 1.5x TAA-SR 4K)
 */
enum class BistaLens(
    val cameraId: String,
    val label: String,
    val sensorName: String,
    val isFront: Boolean,
    val defaultFocalNorm: Float,
    val defaultRsSkewNs: Long,
    val defaultCfa: Int,
    val supportsOis: Boolean
) {
    ULTRAWIDE_06X(
        cameraId = "2",
        label = "0.6× UW",
        sensorName = "OV08F 8MP (Hidden ID=2)",
        isFront = false,
        defaultFocalNorm = 0.54f,
        defaultRsSkewNs = 22_000_000L,
        defaultCfa = 0,
        supportsOis = false
    ),
    MAIN_1X(
        cameraId = "0",
        label = "1× MAIN",
        sensorName = "IMX882 1/1.95\" (ID=0)",
        isFront = false,
        defaultFocalNorm = 0.85f,
        defaultRsSkewNs = 26_260_000L,
        defaultCfa = 3, // Verified BGGR on POCO F7
        supportsOis = true
    ),
    FRONT_4K(
        cameraId = "1",
        label = "FRONT 4K",
        sensorName = "OV20B 4K TAA-SR (ID=1)",
        isFront = true,
        defaultFocalNorm = 0.80f,
        defaultRsSkewNs = 19_440_000L,
        defaultCfa = 3,
        supportsOis = false
    )
}

enum class CinemaVideoMode(
    val label: String,
    val shortLabel: String,
    val outWidth: Int,
    val outHeight: Int,
    val targetFps: Int,
    val isRawIsp: Boolean,
    val isHighSpeedSession: Boolean,
    val defaultBitrateMbps: Int
) {
    UHD_4K_60(
        label = "4K 60fps Cinema",
        shortLabel = "4K60",
        outWidth = 3840,
        outHeight = 2160,
        targetFps = 60,
        isRawIsp = false,
        isHighSpeedSession = false,
        defaultBitrateMbps = 120
    ),
    UHD_4K_30_RAW(
        label = "4K 30fps DirectRAW ISP",
        shortLabel = "4K30 RAW",
        outWidth = 3840,
        outHeight = 2160,
        targetFps = 30,
        isRawIsp = true,
        isHighSpeedSession = false,
        defaultBitrateMbps = 160
    ),
    FHD_120_HFR(
        label = "FHD 120fps HFR",
        shortLabel = "1080p120",
        outWidth = 1920,
        outHeight = 1080,
        targetFps = 120,
        isRawIsp = false,
        isHighSpeedSession = true,
        defaultBitrateMbps = 120
    ),
    FHD_240_HFR(
        label = "FHD 240fps Super-HFR",
        shortLabel = "1080p240",
        outWidth = 1920,
        outHeight = 1080,
        targetFps = 240,
        isRawIsp = false,
        isHighSpeedSession = true,
        defaultBitrateMbps = 160
    )
}

enum class ColorScienceMode(val nativeCode: Int, val label: String, val prefer10Bit: Boolean) {
    REC709(0, "Rec.709", false),
    BISTA_LOG(1, "BISTA-Log", true),
    HLG10(2, "HLG10", true)
}

enum class HyperGimbalMode(val nativeCode: Int, val label: String, val forceOisOff: Boolean) {
    OFF(0, "OFF", false),
    STANDARD(1, "STD", false),
    HYPERGIMBAL(2, "HYPER", true),
    HORIZON_360(3, "360° LOCK", true)
}

data class CinemaConfig(
    val lens: BistaLens = BistaLens.MAIN_1X,
    val mode: CinemaVideoMode = CinemaVideoMode.UHD_4K_60,
    val colorMode: ColorScienceMode = ColorScienceMode.BISTA_LOG,
    val gimbalMode: HyperGimbalMode = HyperGimbalMode.HYPERGIMBAL,
    val bitrateMbps: Int = 120,
    val zoomFactor: Float = 1.0f,
    val autoExposure: Boolean = true,
    val manualIso: Int = 100,
    val manualShutterNs: Long = 8_333_333L, // 1/120s
    val evComp: Float = 0.0f,
    val autoFocus: Boolean = true,
    val focusDiopters: Float = 0.0f,
    val wbTemp: Float = 0.0f,
    val wbTint: Float = 0.0f,
    val oisRequested: Boolean = true,
    val previewLutOn: Boolean = true,
    val peakingOn: Boolean = false,
    val peakingStrength: Float = 0.55f,
    val zebraOn: Boolean = false,
    val zebraThreshold: Float = 0.94f,
    val showWaveform: Boolean = true,
    val frontSoftboxOn: Boolean = false,
    val preRecordEnabled: Boolean = false,
    val screenOffRecordAllowed: Boolean = true,
    val audioEnabled: Boolean = true
) {
    /**
     * Verified POCO F7 Exp-11 constraint: OIS sample telemetry is hidden by Xiaomi HAL,
     * so HYPERGIMBAL & HORIZON_360 automatically lock OIS OFF to eliminate OIS-EIS conflict.
     */
    val effectiveOisOn: Boolean
        get() = lens.supportsOis && oisRequested && !gimbalMode.forceOisOff

    val activeLensLabel: String
        get() = when {
            lens == BistaLens.MAIN_1X && zoomFactor > 3.0f -> "4× SR"
            lens == BistaLens.MAIN_1X && zoomFactor >= 1.5f -> "%.1f× SR".format(zoomFactor)
            else -> lens.label
        }
}

data class CinemaTelemetry(
    val isCameraActive: Boolean = false,
    val isRecording: Boolean = false,
    val isPreRecordArmed: Boolean = false,
    val preRecordBufferedSec: Float = 0f,
    val recordingElapsedMs: Long = 0L,
    val recordedFrames: Long = 0L,
    val encoderFramesPresented: Long = 0L,
    val screenOffFrames: Long = 0L,
    val measuredFps: Double = 0.0,
    val gpuMs: Float = 0f,
    val horizonRollDeg: Float = 0f,
    val displayRotationDeg: Int = 0,
    val gyroHz: Float = 0f,
    val cropScale: Float = 1.0f,
    val avgLuma: Float = 0f,
    val clippedPct: Float = 0f,
    val audioDb: Float = -60f,
    val liveIso: Int = 0,
    val liveShutterNs: Long = 0L,
    val liveRsSkewMs: Float = 0f,
    val thermalStatus: Int = 0,
    val thermalHeadroom10s: Float = -1f,
    val activeCodecName: String = "",
    val actualCameraId: String = "0",
    val engineDiag: String = "",
    val dngSnapCount: Int = 0,
    val lastSavedMedia: String? = null,
    val lastSavedUri: String? = null,
    val statusBanner: String = "Ready",
    val lastError: String? = null
)
