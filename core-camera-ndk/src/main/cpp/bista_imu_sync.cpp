#include "bista_native.h"

#include <android/looper.h>
#include <android/sensor.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <iomanip>
#include <sstream>
#include <string>
#include <vector>

namespace bista {

std::string runImuRateBenchmark(int32_t durationMs) {
    const int32_t dur = std::clamp(durationMs, 300, 5000);
    ASensorManager* mgr = ASensorManager_getInstanceForPackage("com.bista.apex.lab");
    if (!mgr) {
        return R"({"ok":false,"error":"ASensorManager_getInstanceForPackage failed"})";
    }

    const ASensor* gyro = ASensorManager_getDefaultSensor(mgr, ASENSOR_TYPE_GYROSCOPE_UNCALIBRATED);
    bool gyroUncalib = true;
    if (!gyro) {
        gyro = ASensorManager_getDefaultSensor(mgr, ASENSOR_TYPE_GYROSCOPE);
        gyroUncalib = false;
    }
    const ASensor* accel = ASensorManager_getDefaultSensor(mgr, ASENSOR_TYPE_ACCELEROMETER);

    ALooper* looper = ALooper_prepare(ALOOPER_PREPARE_ALLOW_NON_CALLBACKS);
    ASensorEventQueue* queue = ASensorManager_createEventQueue(mgr, looper, 1, nullptr, nullptr);
    if (!queue) {
        return R"({"ok":false,"error":"ASensorManager_createEventQueue failed"})";
    }

    int32_t gyroMinDelayUs = gyro ? ASensor_getMinDelay(gyro) : -1;
    int32_t accelMinDelayUs = accel ? ASensor_getMinDelay(accel) : -1;
    std::string gyroName = gyro ? ASensor_getName(gyro) : "NONE";

    if (gyro) {
        ASensorEventQueue_enableSensor(queue, gyro);
        ASensorEventQueue_setEventRate(queue, gyro, std::max(1000, gyroMinDelayUs));
    }
    if (accel) {
        ASensorEventQueue_enableSensor(queue, accel);
        ASensorEventQueue_setEventRate(queue, accel, std::max(1000, accelMinDelayUs));
    }

    int64_t gyroFirstTs = 0, gyroLastTs = 0, gyroPrevTs = 0;
    int32_t gyroCount = 0;
    int32_t accelCount = 0;
    std::vector<double> gyroDeltasMs;
    gyroDeltasMs.reserve(4096);
    double peakGyroRadS = 0.0;

    auto t0 = std::chrono::steady_clock::now();
    ASensorEvent events[64];
    while (std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now() - t0).count() < dur) {
        ALooper_pollOnce(10, nullptr, nullptr, nullptr);
        ssize_t n = 0;
        while ((n = ASensorEventQueue_getEvents(queue, events, 64)) > 0) {
            for (ssize_t i = 0; i < n; ++i) {
                const auto& ev = events[i];
                if (ev.type == ASENSOR_TYPE_GYROSCOPE_UNCALIBRATED || ev.type == ASENSOR_TYPE_GYROSCOPE) {
                    if (gyroFirstTs == 0) gyroFirstTs = ev.timestamp;
                    if (gyroPrevTs > 0 && ev.timestamp > gyroPrevTs) {
                        gyroDeltasMs.push_back(static_cast<double>(ev.timestamp - gyroPrevTs) / 1e6);
                    }
                    gyroPrevTs = ev.timestamp;
                    gyroLastTs = ev.timestamp;
                    gyroCount++;
                    double mag = std::sqrt(
                        static_cast<double>(ev.data[0]) * ev.data[0] +
                        static_cast<double>(ev.data[1]) * ev.data[1] +
                        static_cast<double>(ev.data[2]) * ev.data[2]);
                    if (mag > peakGyroRadS) peakGyroRadS = mag;
                } else if (ev.type == ASENSOR_TYPE_ACCELEROMETER) {
                    accelCount++;
                }
            }
        }
    }

    if (gyro) ASensorEventQueue_disableSensor(queue, gyro);
    if (accel) ASensorEventQueue_disableSensor(queue, accel);
    ASensorManager_destroyEventQueue(mgr, queue);

    double gyroHz = 0.0;
    if (gyroCount >= 2 && gyroLastTs > gyroFirstTs) {
        double spanSec = static_cast<double>(gyroLastTs - gyroFirstTs) / 1e9;
        if (spanSec > 0.05) gyroHz = static_cast<double>(gyroCount - 1) / spanSec;
    }

    double avgDtMs = 0.0, p99DtMs = 0.0;
    if (!gyroDeltasMs.empty()) {
        std::sort(gyroDeltasMs.begin(), gyroDeltasMs.end());
        for (double d : gyroDeltasMs) avgDtMs += d;
        avgDtMs /= static_cast<double>(gyroDeltasMs.size());
        p99DtMs = gyroDeltasMs[std::min(gyroDeltasMs.size() - 1, (gyroDeltasMs.size() * 99) / 100)];
    }

    std::ostringstream oss;
    oss << std::fixed << std::setprecision(2)
        << R"({"ok":true,"gyroName":")" << jsonEscape(gyroName)
        << R"(","gyroUncalibrated":)" << (gyroUncalib ? "true" : "false")
        << R"(,"gyroMinDelayUs":)" << gyroMinDelayUs
        << R"(,"accelMinDelayUs":)" << accelMinDelayUs
        << R"(,"gyroSamples":)" << gyroCount
        << R"(,"accelSamples":)" << accelCount
        << R"(,"measuredGyroHz":)" << gyroHz
        << R"(,"gyroAvgDeltaMs":)" << avgDtMs
        << R"(,"gyroP99DeltaMs":)" << p99DtMs
        << R"(,"peakAngularVelRadS":)" << peakGyroRadS
        << "}";
    return oss.str();
}

} // namespace bista
