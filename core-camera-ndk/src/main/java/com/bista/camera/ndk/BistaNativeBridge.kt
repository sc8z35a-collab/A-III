package com.bista.camera.ndk

/**
 * JNI bridge to libbista_native.so (C++20 Camera2 NDK / Vulkan 1.3 / ADPF / NEON / IMU).
 * Every method returns a structured JSON string so telemetry can be inspected directly
 * and exported cleanly in the Phase 0 Lab Report.
 */
object BistaNativeBridge {
    init {
        System.loadLibrary("bista_native")
    }

    /** Exp-02 / Exp-03: Enumerates all NDK cameras + brute-probes hidden IDs 0..31. */
    external fun probeNdkCameras(): String

    /** Exp-01 / Exp-03 / Exp-04 / Exp-14: Live Camera2 NDK RAW/YUV stream benchmark + 1 silent still. */
    external fun runNdkStreamBenchmark(
        cameraId: String,
        imageFormat: Int,
        width: Int,
        height: Int,
        durationMs: Int,
        fireSilentStill: Boolean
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
}
