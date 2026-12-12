package com.bista.camera.ndk

import android.hardware.HardwareBuffer
import android.view.Surface
import java.nio.ByteBuffer

/**
 * JNI bridge to libbista_native.so (C++20 Camera2 NDK / Vulkan 1.3 / HyperGimbal / EGL / ADPF / NEON / IMU).
 */
object BistaNativeBridge {
    init {
        System.loadLibrary("bista_native")
    }

    // ===== Phase 0 Hardware Lab Probes =====

    /** Exp-02 / Exp-03: Enumerates all NDK cameras + brute-probes hidden IDs 0..31. */
    external fun probeNdkCameras(): String

    /** Exp-01 / Exp-03 / Exp-04 / Exp-14: Live Camera2 NDK RAW/YUV stream benchmark + optional silent still. */
    external fun runNdkStreamBenchmark(
        cameraId: String,
        imageFormat: Int,
        width: Int,
        height: Int,
        durationMs: Int,
        fireSilentStill: Boolean
    ): String

    /** Exp-03 (Phase 0.5): Live Camera2 NDK stream benchmark with explicit target FPS range [targetFps, targetFps]. */
    external fun runNdkStreamBenchmarkFps(
        cameraId: String,
        imageFormat: Int,
        width: Int,
        height: Int,
        durationMs: Int,
        fireSilentStill: Boolean,
        targetFps: Int
    ): String

    /** Exp-01: Fires a single pure-Camera2-NDK silent still capture (zero MediaActionSound). */
    external fun fireSilentNdkStill(
        cameraId: String,
        imageFormat: Int,
        width: Int,
        height: Int
    ): String

    /** Exp-04 / Exp-07: Queries Adreno 825 Vulkan 1.3 capabilities, FP16, Subgroups, and AHB zero-copy import. */
    external fun probeVulkanAndZeroCopy(): String

    /** Exp-07: Executes real 4K DirectLog + RS Warp SPIR-V compute shader with GPU hardware timestamps. */
    external fun runVulkanComputeBenchmark(
        width: Int,
        height: Int,
        iterations: Int
    ): String

    /** Exp-07 / Exp-13: Probes ADPF APerformanceHint + CPU All-Big-Core topology. */
    external fun probeAdpfAndCpu(): String

    /** Exp-05: Multi-threaded ARM64 NEON SIMD lossless RAW10 DPCM compression benchmark. */
    external fun runNeonRawCompressionBenchmark(
        width: Int,
        height: Int,
        frames: Int
    ): String

    /** Exp-05: Sustained UFS 4.1 double-buffered sequential write stress test (auto-cleans temp file). */
    external fun runUfsStorageStressTest(
        cacheDir: String,
        totalMegabytes: Int,
        chunkMegabytes: Int
    ): String

    /** Exp-11: High-rate NDK ASensorManager Gyroscope + Accelerometer sampling rate & jitter benchmark. */
    external fun runImuRateBenchmark(durationMs: Int): String

    // ===== Phase 1 Live Vulkan 1.3 + HyperGimbal + Zero-Copy EGL Presenter =====

    external fun engineSetDiagnosticPath(path: String)

    external fun engineCreate(
        outWidth: Int,
        outHeight: Int,
        previewWidth: Int,
        previewHeight: Int
    ): Long

    external fun engineDestroy(handle: Long)

    external fun engineSetPreviewSurface(
        handle: Long,
        surface: Surface?,
        rotationDeg: Int,
        mirrorH: Boolean
    )

    external fun engineSetEncoderSurface(
        handle: Long,
        surface: Surface?,
        prefer10Bit: Boolean
    )

    external fun engineResetStabilizer(handle: Long)

    external fun engineClearCameraCache(handle: Long)

    external fun engineUpdateParams(
        handle: Long,
        gimbalMode: Int,
        colorMode: Int,
        flags: Int,
        sensorOrientationDeg: Int,
        cfaPattern: Int,
        floats22: FloatArray
    )

    /** Returns FloatArray(6): [gpuMs, horizonRollDeg, gyroHz, cropScale, avgLuma, clippedPct]. */
    external fun engineProcessYuvHardwareBuffer(
        handle: Long,
        hardwareBuffer: HardwareBuffer,
        timestampNs: Long,
        rollingShutterSkewNs: Long,
        exposureNs: Long
    ): FloatArray

    /** Returns FloatArray(6): [gpuMs, horizonRollDeg, gyroHz, cropScale, avgLuma, clippedPct]. */
    external fun engineProcessRaw16Buffer(
        handle: Long,
        directByteBuffer: ByteBuffer,
        rowStrideBytes: Int,
        rawWidth: Int,
        rawHeight: Int,
        timestampNs: Long,
        rollingShutterSkewNs: Long,
        exposureNs: Long
    ): FloatArray

    /** Copies latest 64x32 GPU Luma Waveform histogram into outBins2048. */
    external fun engineCopyWaveformScope(handle: Long, outBins2048: IntArray): Boolean

    /** Returns live Vulkan Swapchain + Encoder Transfer Tier diagnostic summary. */
    external fun engineGetDiagnostics(handle: Long): String

    /** Returns count of frames successfully swapped to MediaCodec encoder surface. */
    external fun engineGetEncoderFramesPresented(handle: Long): Long
}

