#pragma once

#include <android/looper.h>
#include <array>
#include <atomic>
#include <cstdint>
#include <mutex>
#include <thread>
#include <vector>

namespace bista {

enum class GimbalMode : int32_t {
    OFF = 0,
    STANDARD = 1,
    HYPERGIMBAL = 2,
    HORIZON_360 = 3
};

struct Quat {
    float w = 1.0f;
    float x = 0.0f;
    float y = 0.0f;
    float z = 0.0f;
};

struct GimbalFrameResult {
    // 16 scanline strip 3x3 rotation matrices, packed as 48 vec4s (3 rows per strip, row.w = 0)
    float stripRows[48 * 4];
    float cropScale = 1.0f;
    float horizonRollDeg = 0.0f;
    float measuredGyroHz = 0.0f;
};

/**
 * BISTA HyperGimbal Native Engine (Zero-Bug Hardened):
 * - Dedicated real-time 466Hz lsm6dsv uncalibrated gyro + accelerometer thread (CLOCK_BOOTTIME synced)
 * - Zero per-frame heap allocations (single-lock snapshot of relevant IMU window)
 * - Instant gravity horizon lock initialization + safe 360° inscribed-rectangle crop margin
 * - Instantaneous ALooper_wake shutdown
 */
class BistaHyperGimbal {
public:
    BistaHyperGimbal();
    ~BistaHyperGimbal();

    void start();
    void stop();
    void resetFilter();

    GimbalFrameResult computeFrameStrips(
        int64_t frameStartTsNs,
        int64_t rollingShutterSkewNs,
        int64_t exposureNs,
        GimbalMode mode,
        bool isFrontCamera,
        int32_t sensorOrientationDeg);

private:
    struct ImuSample {
        int64_t tsNs = 0;
        float wx = 0.0f, wy = 0.0f, wz = 0.0f; // bias-corrected rad/s (device coords)
        float ax = 0.0f, ay = 0.0f, az = 0.0f; // m/s^2 (device coords)
    };

    void imuThreadMain();

    void snapshotWindow(int64_t loNs, int64_t hiNs, float& outGyroHz, float& gx, float& gy, float& gz);
    Quat integrateFromSnapshot(int64_t tStartNs, int64_t tEndNs) const;

    static Quat qNormalize(const Quat& q);
    static Quat qMul(const Quat& a, const Quat& b);
    static Quat qConj(const Quat& q);
    static Quat qFromAxisAngle(float ax, float ay, float az, float angle);
    static Quat qSlerp(const Quat& a, const Quat& b, float t);
    static void qToMat3RowMajor(const Quat& q, float m[9]);

    std::atomic<bool> running_{false};
    std::thread imuThread_;

    std::mutex looperMu_;
    ALooper* imuLooper_ = nullptr;

    mutable std::mutex ringMu_;
    static constexpr size_t kRingSize = 2048; // ~4.4s at 466Hz
    std::array<ImuSample, kRingSize> ring_{};
    size_t writeIdx_ = 0;
    size_t count_ = 0;
    float measuredGyroHz_ = 0.0f;
    bool hasAccelSample_ = false;

    // Reusable per-frame snapshot buffer (owned exclusively by GPU render thread -> 0 mallocs/frame!)
    std::vector<ImuSample> frameSlice_;

    // Filter state (accessed exclusively on GPU render thread)
    bool hasFilterState_ = false;
    bool hasHorizonInit_ = false;
    int64_t prevMidTsNs_ = 0;
    Quat qRaw_{1.0f, 0.0f, 0.0f, 0.0f};
    Quat qSmooth_{1.0f, 0.0f, 0.0f, 0.0f};
    float smoothHorizonRollRad_ = 0.0f;
    float smoothCropScale_ = 1.0f;
};

} // namespace bista
