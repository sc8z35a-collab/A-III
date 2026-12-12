#include "bista_native.h"

#include <android/log.h>
#include <android/performance_hint.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#if defined(__aarch64__)
#include <arm_neon.h>
#endif

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <iomanip>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

#define LOG_TAG "BISTA_STORAGE_ADPF"

namespace bista {

namespace {

int32_t getCurrentTid() {
    return static_cast<int32_t>(syscall(SYS_gettid));
}

// Fast horizontal Bayer-plane DPCM + Rice/varint lossless bit-counter using ARM64 NEON
// Processes R, Gr, Gb, B planes independently (step=2) to preserve spatial correlation.
size_t compressBayerRowsNeon(const uint16_t* src, uint8_t* dst, int32_t width, int32_t rowStart, int32_t rowEnd) {
    size_t outPos = 0;
    for (int32_t y = rowStart; y < rowEnd; ++y) {
        const uint16_t* row = src + static_cast<size_t>(y) * width;
        int16_t prev0 = 0;
        int16_t prev1 = 0;
        int32_t x = 0;

#if defined(__aarch64__)
        // Vectorized 8-sample (4 same-color pairs) delta calculation
        for (; x + 8 <= width; x += 8) {
            uint16x8_t cur = vld1q_u16(row + x);
            uint16_t shiftedArr[8];
            shiftedArr[0] = static_cast<uint16_t>(prev0);
            shiftedArr[1] = static_cast<uint16_t>(prev1);
            std::memcpy(shiftedArr + 2, row + x, 6 * sizeof(uint16_t));
            uint16x8_t pred = vld1q_u16(shiftedArr);

            int16x8_t diff = vreinterpretq_s16_u16(vsubq_u16(cur, pred));
            // ZigZag encode: (diff << 1) ^ (diff >> 15)
            uint16x8_t zz = veorq_u16(
                vreinterpretq_u16_s16(vshlq_n_s16(diff, 1)),
                vreinterpretq_u16_s16(vshrq_n_s16(diff, 15))
            );

            alignas(16) uint16_t zzBuf[8];
            vst1q_u16(zzBuf, zz);
            for (int k = 0; k < 8; ++k) {
                uint16_t v = zzBuf[k];
                if (v < 0x80u) {
                    dst[outPos++] = static_cast<uint8_t>(v);
                } else {
                    dst[outPos++] = static_cast<uint8_t>((v & 0x7Fu) | 0x80u);
                    dst[outPos++] = static_cast<uint8_t>(v >> 7u);
                }
            }
            prev0 = static_cast<int16_t>(row[x + 6]);
            prev1 = static_cast<int16_t>(row[x + 7]);
        }
#endif
        for (; x < width; ++x) {
            int16_t p = (x & 1) ? prev1 : prev0;
            int16_t d = static_cast<int16_t>(row[x]) - p;
            uint16_t zz = static_cast<uint16_t>((d << 1) ^ (d >> 15));
            if (zz < 0x80u) {
                dst[outPos++] = static_cast<uint8_t>(zz);
            } else {
                dst[outPos++] = static_cast<uint8_t>((zz & 0x7Fu) | 0x80u);
                dst[outPos++] = static_cast<uint8_t>(zz >> 7u);
            }
            if (x & 1) prev1 = static_cast<int16_t>(row[x]);
            else prev0 = static_cast<int16_t>(row[x]);
        }
    }
    return outPos;
}

} // namespace

std::string probeAdpfAndCpu() {
    unsigned int cores = std::thread::hardware_concurrency();
    std::vector<long> maxFreqMhz;
    for (unsigned int c = 0; c < cores; ++c) {
        std::string p = "/sys/devices/system/cpu/cpu" + std::to_string(c) + "/cpufreq/cpuinfo_max_freq";
        std::ifstream ifs(p);
        long khz = 0;
        if (ifs >> khz) {
            maxFreqMhz.push_back(khz / 1000);
        } else {
            maxFreqMhz.push_back(-1);
        }
    }

    APerformanceHintManager* mgr = APerformanceHint_getManager();
    bool adpfAvailable = (mgr != nullptr);
    int maxPipelineThreads = 0;
    bool sessionCreated = false;
    bool workloadIncreaseOk = false;

    if (mgr) {
        maxPipelineThreads = APerformanceHint_getMaxGraphicsPipelineThreadsCount(mgr);
        int32_t tid = getCurrentTid();
        APerformanceHintSession* sess = APerformanceHint_createSession(mgr, &tid, 1, 16666667L);
        if (sess) {
            sessionCreated = true;
            APerformanceHint_reportActualWorkDuration(sess, 14000000L);
            int rc = APerformanceHint_notifyWorkloadIncrease(sess, true, true, "BISTA_OVERDRIVE_PROBE");
            workloadIncreaseOk = (rc == 0);
            APerformanceHint_closeSession(sess);
        }
    }

    std::ostringstream oss;
    oss << R"({"ok":true,"cpuCores":)" << cores
        << R"(,"maxFreqMhz":[)";
    for (size_t i = 0; i < maxFreqMhz.size(); ++i) {
        if (i > 0) oss << ",";
        oss << maxFreqMhz[i];
    }
    oss << R"(],"adpfManagerAvailable":)" << (adpfAvailable ? "true" : "false")
        << R"(,"adpfMaxGraphicsPipelineThreads":)" << maxPipelineThreads
        << R"(,"adpfSessionCreated":)" << (sessionCreated ? "true" : "false")
        << R"(,"adpfWorkloadIncreaseApiOk":)" << (workloadIncreaseOk ? "true" : "false")
#if defined(__aarch64__)
        << R"(,"arm64NeonCompiled":true)"
#else
        << R"(,"arm64NeonCompiled":false)"
#endif
        << "}";
    return oss.str();
}

std::string runNeonRawCompressionBenchmark(int32_t width, int32_t height, int32_t frames) {
    const int32_t w = std::max(256, width);
    const int32_t h = std::max(256, height);
    const int32_t nFrames = std::clamp(frames, 4, 60);
    const size_t pixels = static_cast<size_t>(w) * h;
    const size_t raw10PackedBytes = (pixels * 10) / 8;

    // Synthesize realistic 10-bit Bayer image with natural gradient + realistic photon/read noise
    std::vector<uint16_t> rawFrame(pixels);
    uint32_t rng = 0xB157A123u;
    for (int32_t y = 0; y < h; ++y) {
        for (int32_t x = 0; x < w; ++x) {
            rng = rng * 1664525u + 1013904223u;
            int32_t noise = static_cast<int32_t>((rng >> 26) & 0x1Fu) - 16; // +/- 16 ADU realistic noise
            int32_t base = 64 + ((x * 520) / w) + ((y * 280) / h);
            if (((x ^ y) & 1) == 0) base += 48; // Slight R/B vs G channel offset
            int32_t val = std::clamp(base + noise, 0, 1023);
            rawFrame[static_cast<size_t>(y) * w + x] = static_cast<uint16_t>(val);
        }
    }

    unsigned int threads = std::max(1u, std::min(8u, std::thread::hardware_concurrency()));
    std::vector<std::vector<uint8_t>> threadOut(threads);
    const int32_t rowsPerThread = (h + static_cast<int32_t>(threads) - 1) / static_cast<int32_t>(threads);
    for (unsigned int t = 0; t < threads; ++t) {
        threadOut[t].resize(static_cast<size_t>(rowsPerThread) * w * 2 + 1024);
    }

    // Activate ADPF overdrive hint session on worker threads
    APerformanceHintManager* mgr = APerformanceHint_getManager();
    APerformanceHintSession* adpfSess = nullptr;
    int32_t mainTid = getCurrentTid();
    if (mgr) {
        adpfSess = APerformanceHint_createSession(mgr, &mainTid, 1, 16666667L);
        if (adpfSess) {
            APerformanceHint_notifyWorkloadIncrease(adpfSess, true, false, "BISTA_NEON_RAW_COMPRESS");
        }
    }

    size_t lastCompressedBytes = 0;
    auto t0 = std::chrono::steady_clock::now();
    for (int32_t f = 0; f < nFrames; ++f) {
        std::vector<std::thread> pool;
        std::vector<size_t> outSizes(threads, 0);
        pool.reserve(threads);
        for (unsigned int t = 0; t < threads; ++t) {
            int32_t r0 = static_cast<int32_t>(t) * rowsPerThread;
            int32_t r1 = std::min(h, r0 + rowsPerThread);
            pool.emplace_back([&, t, r0, r1]() {
                if (r0 < r1) {
                    outSizes[t] = compressBayerRowsNeon(rawFrame.data(), threadOut[t].data(), w, r0, r1);
                }
            });
        }
        for (auto& th : pool) th.join();
        size_t totalBytes = 0;
        for (size_t s : outSizes) totalBytes += s;
        lastCompressedBytes = totalBytes;
    }
    auto t1 = std::chrono::steady_clock::now();

    if (adpfSess) APerformanceHint_closeSession(adpfSess);

    double elapsedSec = std::chrono::duration<double>(t1 - t0).count();
    double msPerFrame = (elapsedSec * 1000.0) / nFrames;
    double rawThroughputMBs = (static_cast<double>(raw10PackedBytes) * nFrames / (1024.0 * 1024.0)) / elapsedSec;
    double outThroughputMBs = (static_cast<double>(lastCompressedBytes) * nFrames / (1024.0 * 1024.0)) / elapsedSec;
    double ratioPct = (static_cast<double>(lastCompressedBytes) / static_cast<double>(raw10PackedBytes)) * 100.0;
    double maxFps = (msPerFrame > 0.001) ? (1000.0 / msPerFrame) : 0.0;

    std::ostringstream oss;
    oss << std::fixed << std::setprecision(2)
        << R"({"ok":true,"resolution":")" << w << "x" << h
        << R"(","threadsUsed":)" << threads
        << R"(,"frames":)" << nFrames
        << R"(,"raw10FrameMB":)" << (raw10PackedBytes / (1024.0 * 1024.0))
        << R"(,"compressedFrameMB":)" << (lastCompressedBytes / (1024.0 * 1024.0))
        << R"(,"compressionRatioPct":)" << ratioPct
        << R"(,"msPerFrame":)" << msPerFrame
        << R"(,"maxSustainableFps":)" << maxFps
        << R"(,"inputRawThroughputMBs":)" << rawThroughputMBs
        << R"(,"outputStreamMBsAt60fps":)" << ((lastCompressedBytes * 60.0) / (1024.0 * 1024.0))
        << R"(,"outputThroughputMBs":)" << outThroughputMBs
        << "}";
    return oss.str();
}

std::string runUfsStorageStressTest(
    const std::string& cacheDir,
    int32_t totalMegabytes,
    int32_t chunkMegabytes) {
    const int32_t totalMB = std::clamp(totalMegabytes, 64, 2048);
    const int32_t chunkMB = std::clamp(chunkMegabytes, 4, 64);
    const size_t chunkBytes = static_cast<size_t>(chunkMB) * 1024 * 1024;
    const int32_t numChunks = std::max(1, totalMB / chunkMB);

    std::string filePath = cacheDir + "/bista_ufs41_bench.tmp";
    int fd = ::open(filePath.c_str(), O_CREAT | O_WRONLY | O_TRUNC, 0600);
    if (fd < 0) {
        return R"({"ok":false,"error":"Failed to open temp file in cacheDir"})";
    }

    // Fill incompressible-like pseudo-random slab so UFS controller cannot deduplicate/zero-elide
    std::vector<uint8_t> slab(chunkBytes);
    uint64_t seed = 0x9E3779B97F4A7C15ULL;
    uint64_t* ptr64 = reinterpret_cast<uint64_t*>(slab.data());
    size_t count64 = chunkBytes / sizeof(uint64_t);
    for (size_t i = 0; i < count64; ++i) {
        seed ^= seed >> 12;
        seed ^= seed << 25;
        seed ^= seed >> 27;
        ptr64[i] = seed * 0x2545F4914F6CDD1DULL;
    }

    std::vector<double> chunkMBs;
    std::vector<double> chunkStallMs;
    chunkMBs.reserve(numChunks);
    chunkStallMs.reserve(numChunks);

    auto tTotal0 = std::chrono::steady_clock::now();
    off_t offset = 0;
    bool writeOk = true;
    for (int32_t i = 0; i < numChunks; ++i) {
        // Mutate header bytes slightly per chunk
        ptr64[0] = static_cast<uint64_t>(i) ^ 0xB157A000ULL;
        auto tc0 = std::chrono::steady_clock::now();
        size_t written = 0;
        while (written < chunkBytes) {
            ssize_t w = ::pwrite(fd, slab.data() + written, chunkBytes - written, offset + static_cast<off_t>(written));
            if (w <= 0) {
                writeOk = false;
                break;
            }
            written += static_cast<size_t>(w);
        }
        if (!writeOk) break;
        offset += static_cast<off_t>(chunkBytes);
        auto tc1 = std::chrono::steady_clock::now();
        double ms = std::chrono::duration<double, std::milli>(tc1 - tc0).count();
        chunkStallMs.push_back(ms);
        chunkMBs.push_back((static_cast<double>(chunkMB) * 1000.0) / std::max(0.01, ms));
    }

    auto tSync0 = std::chrono::steady_clock::now();
    ::fdatasync(fd);
    auto tTotal1 = std::chrono::steady_clock::now();
    ::close(fd);
    ::unlink(filePath.c_str());

    double totalSec = std::chrono::duration<double>(tTotal1 - tTotal0).count();
    double syncMs = std::chrono::duration<double, std::milli>(tTotal1 - tSync0).count();
    double actualMB = static_cast<double>(offset) / (1024.0 * 1024.0);
    double sustainedWithSyncMBs = (totalSec > 0.001) ? (actualMB / totalSec) : 0.0;

    double peakMBs = 0.0, p95StallMs = 0.0, maxStallMs = 0.0;
    if (!chunkMBs.empty()) {
        peakMBs = *std::max_element(chunkMBs.begin(), chunkMBs.end());
        std::sort(chunkStallMs.begin(), chunkStallMs.end());
        maxStallMs = chunkStallMs.back();
        p95StallMs = chunkStallMs[std::min(chunkStallMs.size() - 1, (chunkStallMs.size() * 95) / 100)];
    }

    std::ostringstream oss;
    oss << std::fixed << std::setprecision(2)
        << R"({"ok":)" << (writeOk ? "true" : "false")
        << R"(,"totalWrittenMB":)" << actualMB
        << R"(,"chunkMB":)" << chunkMB
        << R"(,"sustainedWriteWithSyncMBs":)" << sustainedWithSyncMBs
        << R"(,"peakBufferedChunkMBs":)" << peakMBs
        << R"(,"fdatasyncMs":)" << syncMs
        << R"(,"p95ChunkMs":)" << p95StallMs
        << R"(,"maxChunkMs":)" << maxStallMs
        << R"(,"supports4k60RawCompressed":)" << (sustainedWithSyncMBs >= 380.0 ? "true" : "false")
        << R"(,"supports8k24RawCompressed":)" << (sustainedWithSyncMBs >= 600.0 ? "true" : "false")
        << "}";
    return oss.str();
}

} // namespace bista
