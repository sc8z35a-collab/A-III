#pragma once

#include <cstdint>
#include <iomanip>
#include <sstream>
#include <string>

namespace bista {

inline std::string jsonEscape(const std::string& input) {
    std::ostringstream oss;
    for (unsigned char c : input) {
        switch (c) {
            case '"':  oss << "\\\""; break;
            case '\\': oss << "\\\\"; break;
            case '\b': oss << "\\b"; break;
            case '\f': oss << "\\f"; break;
            case '\n': oss << "\\n"; break;
            case '\r': oss << "\\r"; break;
            case '\t': oss << "\\t"; break;
            default:
                if (c < 0x20) {
                    oss << "\\u" << std::hex << std::setw(4) << std::setfill('0')
                        << static_cast<int>(c) << std::dec;
                } else {
                    oss << static_cast<char>(c);
                }
        }
    }
    return oss.str();
}

std::string probeNdkCameras();
std::string runNdkStreamBenchmark(
    const std::string& cameraId,
    int32_t imageFormat,
    int32_t width,
    int32_t height,
    int32_t durationMs,
    bool fireSilentStill,
    int32_t targetFps = 0);
std::string fireSilentNdkStill(
    const std::string& cameraId,
    int32_t imageFormat,
    int32_t width,
    int32_t height);

std::string probeVulkanAndZeroCopy();
std::string runVulkanComputeBenchmark(int32_t width, int32_t height, int32_t iterations);

std::string probeAdpfAndCpu();
std::string runNeonRawCompressionBenchmark(int32_t width, int32_t height, int32_t frames);
std::string runUfsStorageStressTest(
    const std::string& cacheDir,
    int32_t totalMegabytes,
    int32_t chunkMegabytes);

std::string runImuRateBenchmark(int32_t durationMs);

} // namespace bista
