#include "bista_hypergimbal.h"

#include <android/log.h>
#include <android/looper.h>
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

// Transform device IMU coordinates (+X right, +Y up, +Z out of screen) into
// right-handed camera sensor coordinates (+u right along sensor width, +v down along sensor height, +z optical axis).
void getDeviceToSensorBasis(bool isFront, int32_t sensorOrientationDeg, float M[9]) {
    // Default POCO F7 verified:
    // Rear (90 deg): u = -Y, v = -X, z = -Z
    // Front (270 deg): u = +Y, v = -X, z = +Z
    if (!isFront) {
        if (sensorOrientationDeg == 270) {
            const float m[9] = {
                 0.0f,  1.0f,  0.0f,
                 1.0f,  0.0f,  0.0f,
                 0.0f,  0.0f, -1.0f
            };
            std::memcpy(M, m, sizeof(m));
        } else {
            // Standard 90 deg Rear Main (IMX882) & Ultra-Wide (OV08F)
            const float m[9] = {
                 0.0f, -1.0f,  0.0f,
                -1.0f,  0.0f,  0.0f,
                 0.0f,  0.0f, -1.0f
            };
            std::memcpy(M, m, sizeof(m));
        }
    } else {
        // Front OV20B (270 deg): optical axis is +Z (towards user)
        const float m[9] = {
             0.0f,  1.0f,  0.0f,
            -1.0f,  0.0f,  0.0f,
             0.0f,  0.0f,  1.0f
        };
        std::memcpy(M, m, sizeof(m));
    }
}

} // namespace

BistaHyperGimbal::BistaHyperGimbal() = default;

BistaHyperGimbal::~BistaHyperGimbal() {
    stop();
}

void BistaHyperGimbal::start() {
    if (running_.exchange(true)) return;
    resetFilter();
    imuThread_ = std::thread(&BistaHyperGimbal::imuThreadMain, this);
}

void BistaHyperGimbal::stop() {
    if (!running_.exchange(false)) return;
    if (imuThread_.joinable()) {
        imuThread_.join();
    }
}

void BistaHyperGimbal::resetFilter() {
    hasFilterState_ = false;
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
    ASensorEventQueue* queue = ASensorManager_createEventQueue(mgr, looper, 1, nullptr, nullptr);
    if (!queue) {
        HG_LOGE("ASensorManager_createEventQueue failed");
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
    int64_t rateWindowStartNs = 0;
    int32_t rateWindowCount = 0;

    ASensorEvent events[64];
    while (running_.load(std::memory_order_relaxed)) {
        ALooper_pollOnce(8, nullptr, nullptr, nullptr);
        ssize_t n = 0;
        while ((n = ASensorEventQueue_getEvents(queue, events, 64)) > 0) {
            std::lock_guard<std::mutex> lock(ringMu_);
            for (ssize_t i = 0; i < n; ++i) {
                const auto& ev = events[i];
                if (ev.type == ASENSOR_TYPE_ACCELEROMETER) {
                    // Low-pass filter gravity vector
                    constexpr float a = 0.12f;
                    lastAx = lastAx * (1.0f - a) + ev.acceleration.x * a;
                    lastAy = lastAy * (1.0f - a) + ev.acceleration.y * a;
                    lastAz = lastAz * (1.0f - a) + ev.acceleration.z * a;
                } else if (ev.type == ASENSOR_TYPE_GYROSCOPE_UNCALIBRATED || ev.type == ASENSOR_TYPE_GYROSCOPE) {
                    ImuSample s{};
                    s.tsNs = ev.timestamp;
                    if (ev.type == ASENSOR_TYPE_GYROSCOPE_UNCALIBRATED) {
                        s.wx = ev.uncalibrated_gyro.x_uncalib - ev.uncalibrated_gyro.x_bias;
                        s.wy = ev.uncalibrated_gyro.y_uncalib - ev.uncalibrated_gyro.y_bias;
                        s.wz = ev.uncalibrated_gyro.z_uncalib - ev.uncalibrated_gyro.z_bias;
                    } else {
                        s.wx = ev.vector.x;
                        s.wy = ev.vector.y;
                        s.wz = ev.vector.z;
                    }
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
                        if (dt >= 500000000LL) { // 0.5s window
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
}

Quat BistaHyperGimbal::qNormalize(const Quat& q) {
    float norm = std::sqrt(q.w * q.w + q.x * q.x + q.y * q.y + q.z * q.z);
    if (norm < 1e-8f) return {1.0f, 0.0f, 0.0f, 0.0f};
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

Quat BistaHyperGimbal::integrateRange(int64_t tStartNs, int64_t tEndNs) const {
    if (tStartNs == tEndNs) return {1.0f, 0.0f, 0.0f, 0.0f};
    bool reverse = tEndNs < tStartNs;
    int64_t lo = reverse ? tEndNs : tStartNs;
    int64_t hi = reverse ? tStartNs : tEndNs;

    // Clamp overly long jumps (e.g., first frame or pause)
    if (hi - lo > 250000000LL) {
        return {1.0f, 0.0f, 0.0f, 0.0f};
    }

    std::vector<ImuSample> slice;
    {
        std::lock_guard<std::mutex> lock(ringMu_);
        if (count_ < 2) return {1.0f, 0.0f, 0.0f, 0.0f};
        slice.reserve(128);
        size_t startPos = (writeIdx_ + kRingSize - count_) % kRingSize;
        for (size_t i = 0; i < count_; ++i) {
            const auto& s = ring_[(startPos + i) % kRingSize];
            if (s.tsNs >= lo - 5000000LL && s.tsNs <= hi + 5000000LL) {
                slice.push_back(s);
            }
        }
    }

    if (slice.size() < 2) return {1.0f, 0.0f, 0.0f, 0.0f};

    Quat q{1.0f, 0.0f, 0.0f, 0.0f};
    for (size_t i = 0; i + 1 < slice.size(); ++i) {
        int64_t segStart = std::max(lo, slice[i].tsNs);
        int64_t segEnd = std::min(hi, slice[i + 1].tsNs);
        if (segEnd <= segStart) continue;

        float dt = static_cast<float>(segEnd - segStart) * 1e-9f;
        float wx = 0.5f * (slice[i].wx + slice[i + 1].wx);
        float wy = 0.5f * (slice[i].wy + slice[i + 1].wy);
        float wz = 0.5f * (slice[i].wz + slice[i + 1].wz);

        float omega = std::sqrt(wx * wx + wy * wy + wz * wz);
        if (omega > 1e-6f) {
            Quat dq = qFromAxisAngle(wx / omega, wy / omega, wz / omega, omega * dt);
            q = qNormalize(qMul(q, dq));
        }
    }

    return reverse ? qConj(q) : q;
}

void BistaHyperGimbal::estimateGravityDevice(int64_t targetTsNs, float& gx, float& gy, float& gz) const {
    std::lock_guard<std::mutex> lock(ringMu_);
    if (count_ == 0) {
        gx = 0.0f; gy = 9.81f; gz = 0.0f;
        return;
    }
    size_t bestIdx = (writeIdx_ + kRingSize - 1) % kRingSize;
    int64_t bestDiff = INT64_MAX;
    size_t startPos = (writeIdx_ + kRingSize - count_) % kRingSize;
    for (size_t i = 0; i < count_; ++i) {
        size_t idx = (startPos + i) % kRingSize;
        int64_t diff = std::llabs(ring_[idx].tsNs - targetTsNs);
        if (diff < bestDiff) {
            bestDiff = diff;
            bestIdx = idx;
        }
    }
    gx = ring_[bestIdx].ax;
    gy = ring_[bestIdx].ay;
    gz = ring_[bestIdx].az;
}

GimbalFrameResult BistaHyperGimbal::computeFrameStrips(
    int64_t frameStartTsNs,
    int64_t rollingShutterSkewNs,
    int64_t exposureNs,
    GimbalMode mode,
    bool isFrontCamera,
    int32_t sensorOrientationDeg) {

    GimbalFrameResult out{};
    {
        std::lock_guard<std::mutex> lock(ringMu_);
        out.measuredGyroHz = measuredGyroHz_;
    }

    // Fallback to verified POCO F7 RS skew when metadata omits it
    if (rollingShutterSkewNs <= 0) {
        rollingShutterSkewNs = isFrontCamera ? 19440000LL : 26260000LL;
    }
    const int64_t midTsNs = frameStartTsNs + rollingShutterSkewNs / 2 + exposureNs / 2;

    // Gravity-derived roll angle for live horizon HUD & 360° Horizon Lock
    float gDevX = 0.0f, gDevY = 9.81f, gDevZ = 0.0f;
    estimateGravityDevice(midTsNs, gDevX, gDevY, gDevZ);

    float M_d2s[9], M_s2d[9];
    getDeviceToSensorBasis(isFrontCamera, sensorOrientationDeg, M_d2s);
    mat3Transpose(M_d2s, M_s2d);

    // Project gravity into camera sensor plane (u, v) to measure true horizon roll
    float gU = M_d2s[0] * gDevX + M_d2s[1] * gDevY + M_d2s[2] * gDevZ;
    float gV = M_d2s[3] * gDevX + M_d2s[4] * gDevY + M_d2s[5] * gDevZ;
    float gPlaneMag = std::sqrt(gU * gU + gV * gV);
    // Android accelerometer reports +9.81 along skyward UP; in sensor coords (+u right, +v down),
    // UP points along -v when upright in standard landscape, so atan2(gU, -gV) == 0° at level horizon.
    float instHorizonRollRad = smoothHorizonRollRad_;
    if (gPlaneMag > 2.5f) { // Ignore gimbal lock when pointing straight up/down
        instHorizonRollRad = std::atan2(gU, -gV);
    }
    // Shortest-arc unwrap for smooth 360° horizon tracking
    float rollDiff = instHorizonRollRad - smoothHorizonRollRad_;
    while (rollDiff > kPi) rollDiff -= 2.0f * kPi;
    while (rollDiff < -kPi) rollDiff += 2.0f * kPi;
    smoothHorizonRollRad_ += rollDiff * 0.22f;
    out.horizonRollDeg = smoothHorizonRollRad_ * (180.0f / kPi);

    // Integrate attitude from previous frame midpoint
    if (!hasFilterState_ || midTsNs <= prevMidTsNs_ || (midTsNs - prevMidTsNs_) > 250000000LL) {
        hasFilterState_ = true;
        prevMidTsNs_ = midTsNs;
        qRaw_ = {1.0f, 0.0f, 0.0f, 0.0f};
        qSmooth_ = {1.0f, 0.0f, 0.0f, 0.0f};
    } else {
        Quat dqFrame = integrateRange(prevMidTsNs_, midTsNs);
        qRaw_ = qNormalize(qMul(qRaw_, dqFrame));
        prevMidTsNs_ = midTsNs;
    }

    // Compute smooth virtual gimbal orientation
    float targetCrop = 1.0f;
    Quat qCorrMid{1.0f, 0.0f, 0.0f, 0.0f}; // Device-frame correction from raw -> virtual

    if (mode == GimbalMode::OFF) {
        qSmooth_ = qRaw_;
        targetCrop = 1.0f;
    } else {
        float slerpAlpha = (mode == GimbalMode::STANDARD) ? 0.18f : 0.075f;
        qSmooth_ = qSlerp(qSmooth_, qRaw_, slerpAlpha);
        // Correction rotation in device coordinates: bring raw sensor back to smooth virtual pose
        qCorrMid = qNormalize(qMul(qConj(qRaw_), qSmooth_));

        // Measure correction angle to clamp overshoot and adapt crop dynamically
        float corrAngle = 2.0f * std::acos(std::clamp(std::fabs(qCorrMid.w), 0.0f, 1.0f));
        float maxAngle = (mode == GimbalMode::STANDARD) ? 0.12f : 0.24f; // ~7° / ~14°
        if (corrAngle > maxAngle && corrAngle > 1e-5f) {
            float pull = 1.0f - (maxAngle / corrAngle);
            qSmooth_ = qSlerp(qSmooth_, qRaw_, pull);
            qCorrMid = qNormalize(qMul(qConj(qRaw_), qSmooth_));
            corrAngle = maxAngle;
        }
        targetCrop = (mode == GimbalMode::STANDARD)
            ? (1.04f + corrAngle * 0.40f)
            : (1.08f + corrAngle * 0.55f);
    }

    if (mode == GimbalMode::HORIZON_360) {
        targetCrop = std::max(targetCrop, 1.24f);
    }

    smoothCropScale_ = smoothCropScale_ * 0.85f + targetCrop * 0.15f;
    out.cropScale = smoothCropScale_;

    // Optional 360° Horizon Lock rotation around camera optical Z axis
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

    // Build 16 per-scanline correction matrices (cancels rolling shutter skew across entire frame height!)
    for (int s = 0; s < 16; ++s) {
        float R_sensor[9];
        if (mode == GimbalMode::OFF) {
            // Identity when completely OFF
            std::memset(R_sensor, 0, sizeof(R_sensor));
            R_sensor[0] = R_sensor[4] = R_sensor[8] = 1.0f;
        } else {
            int64_t stripTsNs = frameStartTsNs
                + static_cast<int64_t>(((static_cast<double>(s) + 0.5) / 16.0) * static_cast<double>(rollingShutterSkewNs))
                + exposureNs / 2;

            // Gyro delta from mid-frame to this scanline strip
            Quat dqStrip = integrateRange(midTsNs, stripTsNs);
            // Total device-frame correction for this scanline: undo scanline RS delta + apply gimbal smooth
            Quat qStripDev = qNormalize(qMul(qConj(dqStrip), qCorrMid));

            float R_dev[9], tmp[9], R_cam[9];
            qToMat3RowMajor(qStripDev, R_dev);
            // Similarity transform to sensor coordinates: R_cam = M_d2s * R_dev * M_s2d
            mat3Mul(M_d2s, R_dev, tmp);
            mat3Mul(tmp, M_s2d, R_cam);

            if (mode == GimbalMode::HORIZON_360) {
                mat3Mul(R_cam, R_horizon, R_sensor);
            } else {
                std::memcpy(R_sensor, R_cam, sizeof(R_cam));
            }
        }

        // Pack 3 rows into 3 vec4s
        float* dst = &out.stripRows[s * 12];
        dst[0] = R_sensor[0]; dst[1] = R_sensor[1]; dst[2] = R_sensor[2]; dst[3] = 0.0f;
        dst[4] = R_sensor[3]; dst[5] = R_sensor[4]; dst[6] = R_sensor[5]; dst[7] = 0.0f;
        dst[8] = R_sensor[6]; dst[9] = R_sensor[7]; dst[10] = R_sensor[8]; dst[11] = 0.0f;
    }

    return out;
}

} // namespace bista
