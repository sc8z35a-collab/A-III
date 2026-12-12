#include "bista_hypergimbal.h"

#include <android/log.h>
#include <android/sensor.h>

#include <algorithm>
#include <cmath>
#include <cstring>

#define HG_TAG "BISTA_HYPERGIMBAL"
#define HG_LOGI(...) __android_log_print(ANDROID_LOG_INFO, HG_TAG, __VA_ARGS__)
#define HG_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, HG_TAG, __VA_ARGS__)

namespace bista {

namespace {

constexpr float kPi = 3.14159265358979323846f;
constexpr float kMaxGyroRadPerSec = 25.0f;

void mat3Mul(const float a[9], const float b[9], float out[9]) {
    for (int r = 0; r < 3; ++r) {
        for (int c = 0; c < 3; ++c) {
            out[r * 3 + c] =
                a[r * 3 + 0] * b[0 * 3 + c] +
                a[r * 3 + 1] * b[1 * 3 + c] +
                a[r * 3 + 2] * b[2 * 3 + c];
        }
    }
}

void mat3Transpose(const float a[9], float out[9]) {
    for (int r = 0; r < 3; ++r) {
        for (int c = 0; c < 3; ++c) {
            out[r * 3 + c] = a[c * 3 + r];
        }
    }
}

// Right-handed (det = +1) device IMU (+X right, +Y up, +Z out of screen) ->
// camera sensor (+u right along sensor width, +v down along sensor height, +z optical axis).
void getDeviceToSensorBasis(bool isFront, int32_t sensorOrientationDeg, float M[9]) {
    const int32_t orient = ((sensorOrientationDeg % 360) + 360) % 360;
    if (!isFront) {
        if (orient == 0) {
            const float m[9] = {
                 1.0f,  0.0f,  0.0f,
                 0.0f, -1.0f,  0.0f,
                 0.0f,  0.0f, -1.0f
            };
            std::memcpy(M, m, sizeof(m));
        } else if (orient == 180) {
            const float m[9] = {
                -1.0f,  0.0f,  0.0f,
                 0.0f,  1.0f,  0.0f,
                 0.0f,  0.0f, -1.0f
            };
            std::memcpy(M, m, sizeof(m));
        } else if (orient == 270) {
            const float m[9] = {
                 0.0f,  1.0f,  0.0f,
                 1.0f,  0.0f,  0.0f,
                 0.0f,  0.0f, -1.0f
            };
            std::memcpy(M, m, sizeof(m));
        } else {
            // Standard 90 deg Rear Main (IMX882) & Ultra-Wide (OV08F) on POCO F7
            const float m[9] = {
                 0.0f, -1.0f,  0.0f,
                -1.0f,  0.0f,  0.0f,
                 0.0f,  0.0f, -1.0f
            };
            std::memcpy(M, m, sizeof(m));
        }
    } else {
        // Front camera (optical axis +Z toward user)
        if (orient == 90) {
            const float m[9] = {
                 0.0f, -1.0f,  0.0f,
                 1.0f,  0.0f,  0.0f,
                 0.0f,  0.0f,  1.0f
            };
            std::memcpy(M, m, sizeof(m));
        } else if (orient == 0) {
            const float m[9] = {
                -1.0f,  0.0f,  0.0f,
                 0.0f, -1.0f,  0.0f,
                 0.0f,  0.0f,  1.0f
            };
            std::memcpy(M, m, sizeof(m));
        } else if (orient == 180) {
            const float m[9] = {
                 1.0f,  0.0f,  0.0f,
                 0.0f,  1.0f,  0.0f,
                 0.0f,  0.0f,  1.0f
            };
            std::memcpy(M, m, sizeof(m));
        } else {
            // Standard 270 deg Front OV20B on POCO F7
            const float m[9] = {
                 0.0f,  1.0f,  0.0f,
                -1.0f,  0.0f,  0.0f,
                 0.0f,  0.0f,  1.0f
            };
            std::memcpy(M, m, sizeof(m));
        }
    }
}

} // namespace

BistaHyperGimbal::BistaHyperGimbal() {
    frameSlice_.reserve(256);
}

BistaHyperGimbal::~BistaHyperGimbal() {
    stop();
}

void BistaHyperGimbal::start() {
    if (running_.exchange(true)) return;
    {
        std::lock_guard<std::mutex> lock(ringMu_);
        writeIdx_ = 0;
        count_ = 0;
        measuredGyroHz_ = 0.0f;
        hasAccelSample_ = false;
    }
    resetFilter();
    imuThread_ = std::thread(&BistaHyperGimbal::imuThreadMain, this);
}

void BistaHyperGimbal::stop() {
    if (!running_.exchange(false)) return;
    {
        std::lock_guard<std::mutex> lock(looperMu_);
        if (imuLooper_) {
            ALooper_wake(imuLooper_);
        }
    }
    if (imuThread_.joinable()) {
        imuThread_.join();
    }
}

void BistaHyperGimbal::resetFilter() {
    hasFilterState_ = false;
    hasHorizonInit_ = false;
    prevMidTsNs_ = 0;
    qRaw_ = {1.0f, 0.0f, 0.0f, 0.0f};
    qSmooth_ = {1.0f, 0.0f, 0.0f, 0.0f};
    smoothHorizonRollRad_ = 0.0f;
    smoothCropScale_ = 1.0f;
}

void BistaHyperGimbal::imuThreadMain() {
    ASensorManager* mgr = ASensorManager_getInstanceForPackage("com.bista.apex.lab");
    if (!mgr) {
        HG_LOGE("ASensorManager_getInstanceForPackage failed");
        return;
    }

    const ASensor* gyro = ASensorManager_getDefaultSensor(mgr, ASENSOR_TYPE_GYROSCOPE_UNCALIBRATED);
    bool uncalib = true;
    if (!gyro) {
        gyro = ASensorManager_getDefaultSensor(mgr, ASENSOR_TYPE_GYROSCOPE);
        uncalib = false;
    }
    const ASensor* accel = ASensorManager_getDefaultSensor(mgr, ASENSOR_TYPE_ACCELEROMETER);

    ALooper* looper = ALooper_prepare(ALOOPER_PREPARE_ALLOW_NON_CALLBACKS);
    if (!looper) {
        HG_LOGE("ALooper_prepare failed");
        return;
    }
    ALooper_acquire(looper);
    {
        std::lock_guard<std::mutex> lock(looperMu_);
        imuLooper_ = looper;
    }

    ASensorEventQueue* queue = ASensorManager_createEventQueue(mgr, looper, 1, nullptr, nullptr);
    if (!queue) {
        HG_LOGE("ASensorManager_createEventQueue failed");
        {
            std::lock_guard<std::mutex> lock(looperMu_);
            imuLooper_ = nullptr;
        }
        ALooper_release(looper);
        return;
    }

    if (gyro) {
        int32_t minUs = std::max(1000, ASensor_getMinDelay(gyro));
        ASensorEventQueue_enableSensor(queue, gyro);
        ASensorEventQueue_setEventRate(queue, gyro, minUs);
        HG_LOGI("HyperGimbal gyro enabled: %s (uncalib=%d, minDelay=%dus)",
                ASensor_getName(gyro), uncalib ? 1 : 0, minUs);
    }
    if (accel) {
        int32_t minUs = std::max(2000, ASensor_getMinDelay(accel));
        ASensorEventQueue_enableSensor(queue, accel);
        ASensorEventQueue_setEventRate(queue, accel, minUs);
    }

    float lastAx = 0.0f, lastAy = 9.81f, lastAz = 0.0f;
    bool gotFirstAccel = false;
    int64_t rateWindowStartNs = 0;
    int32_t rateWindowCount = 0;

    ASensorEvent events[64];
    while (running_.load(std::memory_order_relaxed)) {
        ALooper_pollOnce(12, nullptr, nullptr, nullptr);
        if (!running_.load(std::memory_order_relaxed)) break;

        ssize_t n = 0;
        while ((n = ASensorEventQueue_getEvents(queue, events, 64)) > 0) {
            std::lock_guard<std::mutex> lock(ringMu_);
            for (ssize_t i = 0; i < n; ++i) {
                const auto& ev = events[i];
                if (ev.type == ASENSOR_TYPE_ACCELEROMETER) {
                    const float ax = ev.acceleration.x;
                    const float ay = ev.acceleration.y;
                    const float az = ev.acceleration.z;
                    if (std::isfinite(ax) && std::isfinite(ay) && std::isfinite(az)) {
                        if (!gotFirstAccel) {
                            lastAx = ax;
                            lastAy = ay;
                            lastAz = az;
                            gotFirstAccel = true;
                            hasAccelSample_ = true;
                        } else {
                            constexpr float a = 0.14f;
                            lastAx = lastAx * (1.0f - a) + ax * a;
                            lastAy = lastAy * (1.0f - a) + ay * a;
                            lastAz = lastAz * (1.0f - a) + az * a;
                        }
                    }
                } else if (ev.type == ASENSOR_TYPE_GYROSCOPE_UNCALIBRATED || ev.type == ASENSOR_TYPE_GYROSCOPE) {
                    float wx = 0.0f, wy = 0.0f, wz = 0.0f;
                    if (ev.type == ASENSOR_TYPE_GYROSCOPE_UNCALIBRATED) {
                        wx = ev.uncalibrated_gyro.x_uncalib - ev.uncalibrated_gyro.x_bias;
                        wy = ev.uncalibrated_gyro.y_uncalib - ev.uncalibrated_gyro.y_bias;
                        wz = ev.uncalibrated_gyro.z_uncalib - ev.uncalibrated_gyro.z_bias;
                    } else {
                        wx = ev.vector.x;
                        wy = ev.vector.y;
                        wz = ev.vector.z;
                    }
                    // Reject corrupted/NaN sensor glitches before entering ring buffer
                    if (!std::isfinite(wx) || !std::isfinite(wy) || !std::isfinite(wz)) continue;
                    wx = std::clamp(wx, -kMaxGyroRadPerSec, kMaxGyroRadPerSec);
                    wy = std::clamp(wy, -kMaxGyroRadPerSec, kMaxGyroRadPerSec);
                    wz = std::clamp(wz, -kMaxGyroRadPerSec, kMaxGyroRadPerSec);

                    ImuSample s{};
                    s.tsNs = ev.timestamp;
                    s.wx = wx;
                    s.wy = wy;
                    s.wz = wz;
                    s.ax = lastAx;
                    s.ay = lastAy;
                    s.az = lastAz;

                    ring_[writeIdx_] = s;
                    writeIdx_ = (writeIdx_ + 1) % kRingSize;
                    if (count_ < kRingSize) count_++;

                    if (rateWindowStartNs == 0) {
                        rateWindowStartNs = ev.timestamp;
                        rateWindowCount = 0;
                    } else {
                        rateWindowCount++;
                        int64_t dt = ev.timestamp - rateWindowStartNs;
                        if (dt >= 500000000LL) {
                            measuredGyroHz_ = static_cast<float>(rateWindowCount) * 1e9f / static_cast<float>(dt);
                            rateWindowStartNs = ev.timestamp;
                            rateWindowCount = 0;
                        }
                    }
                }
            }
        }
    }

    if (gyro) ASensorEventQueue_disableSensor(queue, gyro);
    if (accel) ASensorEventQueue_disableSensor(queue, accel);
    ASensorManager_destroyEventQueue(mgr, queue);

    {
        std::lock_guard<std::mutex> lock(looperMu_);
        imuLooper_ = nullptr;
    }
    ALooper_release(looper);
}

Quat BistaHyperGimbal::qNormalize(const Quat& q) {
    float norm = std::sqrt(q.w * q.w + q.x * q.x + q.y * q.y + q.z * q.z);
    if (!std::isfinite(norm) || norm < 1e-8f) return {1.0f, 0.0f, 0.0f, 0.0f};
    float inv = 1.0f / norm;
    return {q.w * inv, q.x * inv, q.y * inv, q.z * inv};
}

Quat BistaHyperGimbal::qMul(const Quat& a, const Quat& b) {
    return {
        a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z,
        a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
        a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
        a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w
    };
}

Quat BistaHyperGimbal::qConj(const Quat& q) {
    return {q.w, -q.x, -q.y, -q.z};
}

Quat BistaHyperGimbal::qFromAxisAngle(float ax, float ay, float az, float angle) {
    float half = 0.5f * angle;
    float s = std::sin(half);
    return {std::cos(half), ax * s, ay * s, az * s};
}

Quat BistaHyperGimbal::qSlerp(const Quat& a, const Quat& bIn, float t) {
    Quat b = bIn;
    float dot = a.w * b.w + a.x * b.x + a.y * b.y + a.z * b.z;
    if (dot < 0.0f) {
        dot = -dot;
        b = {-b.w, -b.x, -b.y, -b.z};
    }
    if (dot > 0.9995f) {
        return qNormalize({
            a.w + t * (b.w - a.w),
            a.x + t * (b.x - a.x),
            a.y + t * (b.y - a.y),
            a.z + t * (b.z - a.z)
        });
    }
    float theta0 = std::acos(std::clamp(dot, -1.0f, 1.0f));
    float theta = theta0 * t;
    float sinTheta0 = std::sin(theta0);
    if (std::fabs(sinTheta0) < 1e-6f) return a;
    float s0 = std::cos(theta) - dot * std::sin(theta) / sinTheta0;
    float s1 = std::sin(theta) / sinTheta0;
    return qNormalize({
        s0 * a.w + s1 * b.w,
        s0 * a.x + s1 * b.x,
        s0 * a.y + s1 * b.y,
        s0 * a.z + s1 * b.z
    });
}

void BistaHyperGimbal::qToMat3RowMajor(const Quat& q, float m[9]) {
    const float xx = q.x * q.x, yy = q.y * q.y, zz = q.z * q.z;
    const float xy = q.x * q.y, xz = q.x * q.z, yz = q.y * q.z;
    const float wx = q.w * q.x, wy = q.w * q.y, wz = q.w * q.z;

    m[0] = 1.0f - 2.0f * (yy + zz);
    m[1] = 2.0f * (xy - wz);
    m[2] = 2.0f * (xz + wy);

    m[3] = 2.0f * (xy + wz);
    m[4] = 1.0f - 2.0f * (xx + zz);
    m[5] = 2.0f * (yz - wx);

    m[6] = 2.0f * (xz - wy);
    m[7] = 2.0f * (yz + wx);
    m[8] = 1.0f - 2.0f * (xx + yy);
}

void BistaHyperGimbal::snapshotWindow(
    int64_t loNs, int64_t hiNs, float& outGyroHz, float& gx, float& gy, float& gz) {
    frameSlice_.clear();
    gx = 0.0f; gy = 9.81f; gz = 0.0f;

    std::lock_guard<std::mutex> lock(ringMu_);
    outGyroHz = measuredGyroHz_;
    if (count_ == 0) return;

    // Reverse-walk from newest sample to extract only the window [loNs - 8ms, hiNs + 8ms]
    const int64_t padLo = loNs - 8000000LL;
    const int64_t padHi = hiNs + 8000000LL;
    const int64_t targetMid = (loNs + hiNs) / 2;

    size_t bestGravIdx = (writeIdx_ + kRingSize - 1) % kRingSize;
    int64_t bestGravDiff = INT64_MAX;

    for (size_t step = 0; step < count_; ++step) {
        size_t idx = (writeIdx_ + kRingSize - 1 - step) % kRingSize;
        const auto& s = ring_[idx];
        int64_t diff = std::llabs(s.tsNs - targetMid);
        if (diff < bestGravDiff) {
            bestGravDiff = diff;
            bestGravIdx = idx;
        }
        if (s.tsNs <= padHi && s.tsNs >= padLo) {
            frameSlice_.push_back(s);
        }
        if (s.tsNs < padLo && diff > bestGravDiff) {
            break; // Ring is monotonic in timestamp; done scanning!
        }
    }

    gx = ring_[bestGravIdx].ax;
    gy = ring_[bestGravIdx].ay;
    gz = ring_[bestGravIdx].az;

    // Reverse into chronological order
    std::reverse(frameSlice_.begin(), frameSlice_.end());
}

Quat BistaHyperGimbal::integrateFromSnapshot(int64_t tStartNs, int64_t tEndNs) const {
    if (tStartNs == tEndNs || frameSlice_.size() < 2) return {1.0f, 0.0f, 0.0f, 0.0f};
    bool reverse = tEndNs < tStartNs;
    int64_t lo = reverse ? tEndNs : tStartNs;
    int64_t hi = reverse ? tStartNs : tEndNs;

    if (hi - lo > 250000000LL) return {1.0f, 0.0f, 0.0f, 0.0f};

    Quat q{1.0f, 0.0f, 0.0f, 0.0f};
    for (size_t i = 0; i + 1 < frameSlice_.size(); ++i) {
        const auto& a = frameSlice_[i];
        const auto& b = frameSlice_[i + 1];
        if (b.tsNs <= lo) continue;
        if (a.tsNs >= hi) break;

        int64_t segStart = std::max(lo, a.tsNs);
        int64_t segEnd = std::min(hi, b.tsNs);
        if (segEnd <= segStart) continue;

        float dt = static_cast<float>(segEnd - segStart) * 1e-9f;
        float wx = 0.5f * (a.wx + b.wx);
        float wy = 0.5f * (a.wy + b.wy);
        float wz = 0.5f * (a.wz + b.wz);

        float omega = std::sqrt(wx * wx + wy * wy + wz * wz);
        if (omega > 1e-6f) {
            Quat dq = qFromAxisAngle(wx / omega, wy / omega, wz / omega, omega * dt);
            q = qNormalize(qMul(q, dq));
        }
    }

    return reverse ? qConj(q) : q;
}

GimbalFrameResult BistaHyperGimbal::computeFrameStrips(
    int64_t frameStartTsNs,
    int64_t rollingShutterSkewNs,
    int64_t exposureNs,
    GimbalMode mode,
    bool isFrontCamera,
    int32_t sensorOrientationDeg) {

    GimbalFrameResult out{};

    // Clamp metadata to physically valid bounds
    if (rollingShutterSkewNs <= 0 || rollingShutterSkewNs > 60000000LL) {
        rollingShutterSkewNs = isFrontCamera ? 19440000LL : 26260000LL;
    }
    exposureNs = std::clamp<int64_t>(exposureNs, 0LL, 1000000000LL);

    const int64_t firstStripTsNs = frameStartTsNs + exposureNs / 2;
    const int64_t lastStripTsNs = frameStartTsNs + rollingShutterSkewNs + exposureNs / 2;
    const int64_t midTsNs = (firstStripTsNs + lastStripTsNs) / 2;

    const int64_t windowLo = (hasFilterState_ && prevMidTsNs_ > 0 && midTsNs > prevMidTsNs_ && (midTsNs - prevMidTsNs_) <= 250000000LL)
        ? std::min(prevMidTsNs_, firstStripTsNs)
        : firstStripTsNs;
    const int64_t windowHi = lastStripTsNs;

    // Single lock acquisition + zero heap allocations for entire frame!
    float gDevX = 0.0f, gDevY = 9.81f, gDevZ = 0.0f;
    snapshotWindow(windowLo, windowHi, out.measuredGyroHz, gDevX, gDevY, gDevZ);

    float M_d2s[9], M_s2d[9];
    getDeviceToSensorBasis(isFrontCamera, sensorOrientationDeg, M_d2s);
    mat3Transpose(M_d2s, M_s2d);

    // Project gravity into camera sensor plane (u, v) to measure true horizon roll
    float gU = M_d2s[0] * gDevX + M_d2s[1] * gDevY + M_d2s[2] * gDevZ;
    float gV = M_d2s[3] * gDevX + M_d2s[4] * gDevY + M_d2s[5] * gDevZ;
    float gPlaneMag = std::sqrt(gU * gU + gV * gV);

    if (gPlaneMag > 2.8f) { // Freeze roll smoothly near zenith/nadir gimbal lock
        float instHorizonRollRad = std::atan2(gU, -gV);
        if (!hasHorizonInit_) {
            // Snap immediately to true gravity on first valid frame (zero 0°->90° startup slew!)
            smoothHorizonRollRad_ = instHorizonRollRad;
            hasHorizonInit_ = true;
        } else {
            float rollDiff = instHorizonRollRad - smoothHorizonRollRad_;
            while (rollDiff > kPi) rollDiff -= 2.0f * kPi;
            while (rollDiff < -kPi) rollDiff += 2.0f * kPi;
            smoothHorizonRollRad_ += rollDiff * 0.22f;
        }
    }
    out.horizonRollDeg = smoothHorizonRollRad_ * (180.0f / kPi);

    // Integrate attitude from previous frame midpoint
    if (!hasFilterState_ || midTsNs <= prevMidTsNs_ || (midTsNs - prevMidTsNs_) > 250000000LL) {
        hasFilterState_ = true;
        prevMidTsNs_ = midTsNs;
        qRaw_ = {1.0f, 0.0f, 0.0f, 0.0f};
        qSmooth_ = {1.0f, 0.0f, 0.0f, 0.0f};
    } else {
        Quat dqFrame = integrateFromSnapshot(prevMidTsNs_, midTsNs);
        qRaw_ = qNormalize(qMul(qRaw_, dqFrame));
        prevMidTsNs_ = midTsNs;
    }

    float targetCrop = 1.0f;
    Quat qCorrMid{1.0f, 0.0f, 0.0f, 0.0f};

    if (mode == GimbalMode::OFF) {
        qSmooth_ = qRaw_;
        targetCrop = 1.0f;
    } else {
        float slerpAlpha = (mode == GimbalMode::STANDARD) ? 0.18f : 0.075f;
        qSmooth_ = qSlerp(qSmooth_, qRaw_, slerpAlpha);
        qCorrMid = qNormalize(qMul(qConj(qRaw_), qSmooth_));

        float corrAngle = 2.0f * std::acos(std::clamp(std::fabs(qCorrMid.w), 0.0f, 1.0f));
        float maxAngle = (mode == GimbalMode::STANDARD) ? 0.12f : 0.24f;
        if (corrAngle > maxAngle && corrAngle > 1e-5f) {
            float pull = 1.0f - (maxAngle / corrAngle);
            qSmooth_ = qSlerp(qSmooth_, qRaw_, pull);
            qCorrMid = qNormalize(qMul(qConj(qRaw_), qSmooth_));
            corrAngle = maxAngle;
        }
        targetCrop = (mode == GimbalMode::STANDARD)
            ? (1.04f + corrAngle * 0.45f)
            : (1.08f + corrAngle * 0.60f);
    }

    if (mode == GimbalMode::HORIZON_360) {
        // Compute roll-aware inscribed-rectangle margin so corners never expose black borders
        float absC = std::fabs(std::cos(smoothHorizonRollRad_));
        float absS = std::fabs(std::sin(smoothHorizonRollRad_));
        float rollSafeCrop = std::clamp(absC + 1.50f * absS, 1.24f, 1.72f);
        targetCrop = std::max(targetCrop, rollSafeCrop);
    }

    smoothCropScale_ = smoothCropScale_ * 0.85f + targetCrop * 0.15f;
    out.cropScale = std::clamp(smoothCropScale_, 1.0f, 2.0f);

    float R_horizon[9] = {
        1.0f, 0.0f, 0.0f,
        0.0f, 1.0f, 0.0f,
        0.0f, 0.0f, 1.0f
    };
    if (mode == GimbalMode::HORIZON_360) {
        float c = std::cos(-smoothHorizonRollRad_);
        float s = std::sin(-smoothHorizonRollRad_);
        R_horizon[0] = c;  R_horizon[1] = -s; R_horizon[2] = 0.0f;
        R_horizon[3] = s;  R_horizon[4] =  c; R_horizon[5] = 0.0f;
        R_horizon[6] = 0.0f; R_horizon[7] = 0.0f; R_horizon[8] = 1.0f;
    }

    for (int s = 0; s < 16; ++s) {
        float R_sensor[9];
        if (mode == GimbalMode::OFF) {
            std::memset(R_sensor, 0, sizeof(R_sensor));
            R_sensor[0] = R_sensor[4] = R_sensor[8] = 1.0f;
        } else {
            int64_t stripTsNs = frameStartTsNs
                + static_cast<int64_t>(((static_cast<double>(s) + 0.5) / 16.0) * static_cast<double>(rollingShutterSkewNs))
                + exposureNs / 2;

            Quat dqStrip = integrateFromSnapshot(midTsNs, stripTsNs);
            Quat qStripDev = qNormalize(qMul(qConj(dqStrip), qCorrMid));

            float R_dev[9], tmp[9], R_cam[9];
            qToMat3RowMajor(qStripDev, R_dev);
            mat3Mul(M_d2s, R_dev, tmp);
            mat3Mul(tmp, M_s2d, R_cam);

            if (mode == GimbalMode::HORIZON_360) {
                mat3Mul(R_cam, R_horizon, R_sensor);
            } else {
                std::memcpy(R_sensor, R_cam, sizeof(R_cam));
            }
        }

        float* dst = &out.stripRows[s * 12];
        dst[0] = R_sensor[0]; dst[1] = R_sensor[1]; dst[2] = R_sensor[2]; dst[3] = 0.0f;
        dst[4] = R_sensor[3]; dst[5] = R_sensor[4]; dst[6] = R_sensor[5]; dst[7] = 0.0f;
        dst[8] = R_sensor[6]; dst[9] = R_sensor[7]; dst[10] = R_sensor[8]; dst[11] = 0.0f;
    }

    return out;
}

} // namespace bista
