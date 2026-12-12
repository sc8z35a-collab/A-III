#include "bista_native.h"

#include <android/hardware_buffer.h>
#include <android/log.h>
#include <camera/NdkCameraCaptureSession.h>
#include <camera/NdkCameraDevice.h>
#include <camera/NdkCameraManager.h>
#include <camera/NdkCameraMetadata.h>
#include <media/NdkImage.h>
#include <media/NdkImageReader.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include <set>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

#define LOG_TAG "BISTA_CAM_NDK"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace bista {

namespace {

const char* facingToString(uint8_t facing) {
    switch (facing) {
        case ACAMERA_LENS_FACING_FRONT:    return "FRONT";
        case ACAMERA_LENS_FACING_BACK:     return "BACK";
        case ACAMERA_LENS_FACING_EXTERNAL: return "EXTERNAL";
        default:                           return "UNKNOWN";
    }
}

const char* hwLevelToString(uint8_t level) {
    switch (level) {
        case ACAMERA_INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED:  return "LIMITED";
        case ACAMERA_INFO_SUPPORTED_HARDWARE_LEVEL_FULL:     return "FULL";
        case ACAMERA_INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY:   return "LEGACY";
        case ACAMERA_INFO_SUPPORTED_HARDWARE_LEVEL_3:        return "LEVEL_3";
        case ACAMERA_INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL: return "EXTERNAL";
        default:                                             return "UNKNOWN";
    }
}

std::string formatToName(int32_t fmt) {
    switch (fmt) {
        case AIMAGE_FORMAT_RAW16:       return "RAW_SENSOR(32)";
        case AIMAGE_FORMAT_RAW_PRIVATE: return "RAW_PRIVATE(36)";
        case AIMAGE_FORMAT_RAW10:       return "RAW10(37)";
        case AIMAGE_FORMAT_RAW12:       return "RAW12(38)";
        case AIMAGE_FORMAT_RAW14:       return "RAW14(44)";
        case AIMAGE_FORMAT_YUV_420_888: return "YUV_420_888(35)";
        case AIMAGE_FORMAT_JPEG:        return "JPEG(256)";
        default:                        return "FMT_" + std::to_string(fmt);
    }
}

struct StreamContext {
    std::atomic<int32_t> frameCount{0};
    std::atomic<int32_t> ahbSuccessCount{0};
    std::atomic<int32_t> rawPlaneBytes{0};
    std::atomic<int64_t> firstTimestampNs{0};
    std::atomic<int64_t> lastTimestampNs{0};
    std::atomic<int64_t> rollingShutterSkewNs{0};
    std::atomic<int32_t> oisSampleBatches{0};
    std::mutex deltaMutex;
    std::vector<double> frameDeltasMs;
};

void onImageAvailable(void* context, AImageReader* reader) {
    auto* ctx = static_cast<StreamContext*>(context);
    AImage* image = nullptr;
    media_status_t status = AImageReader_acquireLatestImage(reader, &image);
    if (status != AMEDIA_OK || image == nullptr) {
        return;
    }

    int64_t tsNs = 0;
    AImage_getTimestamp(image, &tsNs);
    int64_t prev = ctx->lastTimestampNs.exchange(tsNs);
    int64_t expectedZero = 0;
    ctx->firstTimestampNs.compare_exchange_strong(expectedZero, tsNs);

    if (prev > 0 && tsNs > prev) {
        double dtMs = static_cast<double>(tsNs - prev) / 1e6;
        std::lock_guard<std::mutex> lock(ctx->deltaMutex);
        if (ctx->frameDeltasMs.size() < 2000) {
            ctx->frameDeltasMs.push_back(dtMs);
        }
    }

    AHardwareBuffer* ahb = nullptr;
    if (AImage_getHardwareBuffer(image, &ahb) == AMEDIA_OK && ahb != nullptr) {
        ctx->ahbSuccessCount.fetch_add(1);
    }

    if (ctx->rawPlaneBytes.load() == 0) {
        uint8_t* data = nullptr;
        int len = 0;
        if (AImage_getPlaneData(image, 0, &data, &len) == AMEDIA_OK && len > 0) {
            ctx->rawPlaneBytes.store(len);
        }
    }

    ctx->frameCount.fetch_add(1);
    AImage_delete(image);
}

void onDeviceDisconnected(void*, ACameraDevice*) {}
void onDeviceError(void*, ACameraDevice*, int err) {
    LOGE("ACameraDevice error: %d", err);
}

struct SessionState {
    std::mutex mu;
    std::condition_variable cv;
    bool ready = false;
    bool closed = false;
};

void onSessionActive(void* ctx, ACameraCaptureSession*) {
    auto* st = static_cast<SessionState*>(ctx);
    {
        std::lock_guard<std::mutex> lock(st->mu);
        st->ready = true;
    }
    st->cv.notify_all();
}

void onSessionReady(void* ctx, ACameraCaptureSession*) {
    auto* st = static_cast<SessionState*>(ctx);
    {
        std::lock_guard<std::mutex> lock(st->mu);
        st->ready = true;
    }
    st->cv.notify_all();
}

void onSessionClosed(void* ctx, ACameraCaptureSession*) {
    auto* st = static_cast<SessionState*>(ctx);
    {
        std::lock_guard<std::mutex> lock(st->mu);
        st->closed = true;
    }
    st->cv.notify_all();
}

void onCaptureCompleted(
    void* context,
    ACameraCaptureSession*,
    ACaptureRequest*,
    const ACameraMetadata* result) {
    if (!context || !result) return;
    auto* ctx = static_cast<StreamContext*>(context);

    ACameraMetadata_const_entry entry{};
    if (ACameraMetadata_getConstEntry(result, ACAMERA_SENSOR_ROLLING_SHUTTER_SKEW, &entry) == ACAMERA_OK
        && entry.count > 0) {
        ctx->rollingShutterSkewNs.store(entry.data.i64[0]);
    }
    if (ACameraMetadata_getConstEntry(result, ACAMERA_STATISTICS_OIS_TIMESTAMPS, &entry) == ACAMERA_OK
        && entry.count > 0) {
        ctx->oisSampleBatches.fetch_add(1);
    }
}

} // namespace

std::string probeNdkCameras() {
    ACameraManager* mgr = ACameraManager_create();
    if (!mgr) {
        return R"({"ok":false,"error":"ACameraManager_create failed"})";
    }

    ACameraIdList* idList = nullptr;
    camera_status_t st = ACameraManager_getCameraIdList(mgr, &idList);
    std::set<std::string> advertised;
    std::vector<std::string> allIds;
    if (st == ACAMERA_OK && idList != nullptr) {
        for (int i = 0; i < idList->numCameras; ++i) {
            std::string id(idList->cameraIds[i]);
            advertised.insert(id);
            allIds.push_back(id);
        }
        ACameraManager_deleteCameraIdList(idList);
    }

    // Brute-probe hidden physical/logical camera IDs 0..31
    std::vector<std::string> hiddenIds;
    for (int i = 0; i <= 31; ++i) {
        std::string id = std::to_string(i);
        if (advertised.count(id)) continue;
        ACameraMetadata* meta = nullptr;
        if (ACameraManager_getCameraCharacteristics(mgr, id.c_str(), &meta) == ACAMERA_OK && meta) {
            hiddenIds.push_back(id);
            allIds.push_back(id);
            ACameraMetadata_free(meta);
        }
    }

    std::ostringstream oss;
    oss << R"({"ok":true,"advertisedCount":)" << advertised.size()
        << R"(,"hiddenDiscovered":[)";
    for (size_t i = 0; i < hiddenIds.size(); ++i) {
        if (i > 0) oss << ",";
        oss << "\"" << jsonEscape(hiddenIds[i]) << "\"";
    }
    oss << R"(],"cameras":[)";

    bool firstCam = true;
    for (const auto& id : allIds) {
        ACameraMetadata* meta = nullptr;
        if (ACameraManager_getCameraCharacteristics(mgr, id.c_str(), &meta) != ACAMERA_OK || !meta) {
            continue;
        }
        if (!firstCam) oss << ",";
        firstCam = false;

        uint8_t facing = 255;
        uint8_t hwLevel = 255;
        int32_t activeW = 0, activeH = 0;
        bool hasRaw16 = false, hasRaw10 = false, hasRaw12 = false, hasRaw14 = false;
        int32_t maxRawW = 0, maxRawH = 0;
        bool supportsOisSamples = false;

        ACameraMetadata_const_entry entry{};
        if (ACameraMetadata_getConstEntry(meta, ACAMERA_LENS_FACING, &entry) == ACAMERA_OK && entry.count > 0) {
            facing = entry.data.u8[0];
        }
        if (ACameraMetadata_getConstEntry(meta, ACAMERA_INFO_SUPPORTED_HARDWARE_LEVEL, &entry) == ACAMERA_OK && entry.count > 0) {
            hwLevel = entry.data.u8[0];
        }
        if (ACameraMetadata_getConstEntry(meta, ACAMERA_SENSOR_INFO_ACTIVE_ARRAY_SIZE, &entry) == ACAMERA_OK && entry.count >= 4) {
            activeW = entry.data.i32[2] - entry.data.i32[0];
            activeH = entry.data.i32[3] - entry.data.i32[1];
        }
        if (ACameraMetadata_getConstEntry(meta, ACAMERA_STATISTICS_INFO_AVAILABLE_OIS_DATA_MODES, &entry) == ACAMERA_OK) {
            for (uint32_t k = 0; k < entry.count; ++k) {
                if (entry.data.u8[k] == ACAMERA_STATISTICS_OIS_DATA_MODE_ON) {
                    supportsOisSamples = true;
                }
            }
        }
        if (ACameraMetadata_getConstEntry(meta, ACAMERA_SCALER_AVAILABLE_STREAM_CONFIGURATIONS, &entry) == ACAMERA_OK) {
            for (uint32_t k = 0; k + 3 < entry.count; k += 4) {
                int32_t fmt = entry.data.i32[k];
                int32_t w = entry.data.i32[k + 1];
                int32_t h = entry.data.i32[k + 2];
                int32_t isInput = entry.data.i32[k + 3];
                if (isInput != 0) continue;
                if (fmt == AIMAGE_FORMAT_RAW16) { hasRaw16 = true; if (w * h > maxRawW * maxRawH) { maxRawW = w; maxRawH = h; } }
                if (fmt == AIMAGE_FORMAT_RAW10) { hasRaw10 = true; if (w * h > maxRawW * maxRawH) { maxRawW = w; maxRawH = h; } }
                if (fmt == AIMAGE_FORMAT_RAW12) { hasRaw12 = true; if (w * h > maxRawW * maxRawH) { maxRawW = w; maxRawH = h; } }
                if (fmt == AIMAGE_FORMAT_RAW14) { hasRaw14 = true; if (w * h > maxRawW * maxRawH) { maxRawW = w; maxRawH = h; } }
            }
        }

        oss << R"({"id":")" << jsonEscape(id)
            << R"(","isHidden":)" << (advertised.count(id) ? "false" : "true")
            << R"(,"facing":")" << facingToString(facing)
            << R"(","hardwareLevel":")" << hwLevelToString(hwLevel)
            << R"(","activeArray":")" << activeW << "x" << activeH
            << R"(","rawFormats":{"raw16":)" << (hasRaw16 ? "true" : "false")
            << R"(,"raw10":)" << (hasRaw10 ? "true" : "false")
            << R"(,"raw12":)" << (hasRaw12 ? "true" : "false")
            << R"(,"raw14":)" << (hasRaw14 ? "true" : "false")
            << R"(},"maxRawSize":")" << maxRawW << "x" << maxRawH
            << R"(","oisDataModeOn":)" << (supportsOisSamples ? "true" : "false")
            << "}";

        ACameraMetadata_free(meta);
    }

    oss << "]}";
    ACameraManager_delete(mgr);
    return oss.str();
}

std::string runNdkStreamBenchmark(
    const std::string& cameraId,
    int32_t imageFormat,
    int32_t width,
    int32_t height,
    int32_t durationMs,
    bool fireSilentStill,
    int32_t targetFps) {
    ACameraManager* mgr = ACameraManager_create();
    if (!mgr) return R"({"ok":false,"error":"ACameraManager_create failed"})";

    ACameraDevice* device = nullptr;
    ACameraDevice_StateCallbacks devCb{};
    devCb.onDisconnected = onDeviceDisconnected;
    devCb.onError = onDeviceError;
    camera_status_t st = ACameraManager_openCamera(mgr, cameraId.c_str(), &devCb, &device);
    if (st != ACAMERA_OK || !device) {
        ACameraManager_delete(mgr);
        return R"({"ok":false,"error":"ACameraManager_openCamera failed","status":)" + std::to_string(st) + "}";
    }

    AImageReader* reader = nullptr;
    uint64_t usage = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN;
    media_status_t mst = AImageReader_newWithUsage(width, height, imageFormat, usage, 8, &reader);
    if (mst != AMEDIA_OK || !reader) {
        // Fallback without GPU_SAMPLED_IMAGE for RAW HALs that forbid direct GPU sampling
        usage = AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN;
        mst = AImageReader_newWithUsage(width, height, imageFormat, usage, 8, &reader);
    }
    if (mst != AMEDIA_OK || !reader) {
        ACameraDevice_close(device);
        ACameraManager_delete(mgr);
        return R"({"ok":false,"error":"AImageReader_newWithUsage failed","mediaStatus":)" + std::to_string(mst) + "}";
    }

    StreamContext ctx;
    AImageReader_ImageListener listener{&ctx, onImageAvailable};
    AImageReader_setImageListener(reader, &listener);

    ANativeWindow* window = nullptr;
    AImageReader_getWindow(reader, &window);

    ACaptureSessionOutputContainer* outputs = nullptr;
    ACaptureSessionOutput* output = nullptr;
    ACaptureSessionOutputContainer_create(&outputs);
    ACaptureSessionOutput_create(window, &output);
    ACaptureSessionOutputContainer_add(outputs, output);

    SessionState sessionState;
    ACameraCaptureSession_stateCallbacks sessionCb{
        &sessionState, onSessionClosed, onSessionReady, onSessionActive
    };
    ACameraCaptureSession* session = nullptr;
    st = ACameraDevice_createCaptureSession(device, outputs, &sessionCb, &session);

    if (st != ACAMERA_OK || !session) {
        ACaptureSessionOutput_free(output);
        ACaptureSessionOutputContainer_free(outputs);
        AImageReader_delete(reader);
        ACameraDevice_close(device);
        ACameraManager_delete(mgr);
        return R"({"ok":false,"error":"createCaptureSession failed","status":)" + std::to_string(st) + "}";
    }

    ACameraOutputTarget* target = nullptr;
    ACameraOutputTarget_create(window, &target);

    ACaptureRequest* req = nullptr;
    ACameraDevice_createCaptureRequest(device, TEMPLATE_RECORD, &req);
    ACaptureRequest_addTarget(req, target);

    // Request OIS data reporting + explicit target FPS range when requested (e.g. 60fps RAW10 test)
    uint8_t oisDataOn = ACAMERA_STATISTICS_OIS_DATA_MODE_ON;
    ACaptureRequest_setEntry_u8(req, ACAMERA_STATISTICS_OIS_DATA_MODE, 1, &oisDataOn);
    if (targetFps > 0) {
        int32_t fpsRange[2] = {targetFps, targetFps};
        ACaptureRequest_setEntry_i32(req, ACAMERA_CONTROL_AE_TARGET_FPS_RANGE, 2, fpsRange);
    }

    ACameraCaptureSession_captureCallbacks capCb{};
    capCb.context = &ctx;
    capCb.onCaptureCompleted = onCaptureCompleted;

    auto t0 = std::chrono::steady_clock::now();
    int seqId = 0;
    st = ACameraCaptureSession_setRepeatingRequest(session, &capCb, 1, &req, &seqId);

    bool silentStillFired = false;
    int stillSeqId = 0;
    if (st == ACAMERA_OK) {
        std::this_thread::sleep_for(std::chrono::milliseconds(std::max(300, durationMs)));
        if (fireSilentStill) {
            ACaptureRequest* stillReq = nullptr;
            if (ACameraDevice_createCaptureRequest(device, TEMPLATE_STILL_CAPTURE, &stillReq) == ACAMERA_OK && stillReq) {
                ACaptureRequest_addTarget(stillReq, target);
                if (ACameraCaptureSession_capture(session, &capCb, 1, &stillReq, &stillSeqId) == ACAMERA_OK) {
                    silentStillFired = true;
                    std::this_thread::sleep_for(std::chrono::milliseconds(250));
                }
                ACaptureRequest_free(stillReq);
            }
        }
        ACameraCaptureSession_stopRepeating(session);
        ACameraCaptureSession_abortCaptures(session);
    }
    auto t1 = std::chrono::steady_clock::now();
    double wallSec = std::chrono::duration<double>(t1 - t0).count();

    // Clean teardown
    ACameraCaptureSession_close(session);
    ACaptureRequest_free(req);
    ACameraOutputTarget_free(target);
    ACaptureSessionOutput_free(output);
    ACaptureSessionOutputContainer_free(outputs);
    AImageReader_delete(reader);
    ACameraDevice_close(device);
    ACameraManager_delete(mgr);

    int32_t frames = ctx.frameCount.load();
    double measuredFps = 0.0;
    if (frames >= 2 && ctx.lastTimestampNs.load() > ctx.firstTimestampNs.load()) {
        double sensorSpanSec = static_cast<double>(ctx.lastTimestampNs.load() - ctx.firstTimestampNs.load()) / 1e9;
        if (sensorSpanSec > 0.05) {
            measuredFps = static_cast<double>(frames - 1) / sensorSpanSec;
        }
    } else if (wallSec > 0.0) {
        measuredFps = static_cast<double>(frames) / wallSec;
    }

    double avgDeltaMs = 0.0, p95DeltaMs = 0.0;
    {
        std::lock_guard<std::mutex> lock(ctx.deltaMutex);
        if (!ctx.frameDeltasMs.empty()) {
            std::sort(ctx.frameDeltasMs.begin(), ctx.frameDeltasMs.end());
            double sum = 0.0;
            for (double v : ctx.frameDeltasMs) sum += v;
            avgDeltaMs = sum / static_cast<double>(ctx.frameDeltasMs.size());
            size_t idx95 = std::min(ctx.frameDeltasMs.size() - 1, (ctx.frameDeltasMs.size() * 95) / 100);
            p95DeltaMs = ctx.frameDeltasMs[idx95];
        }
    }

    double skewMs = static_cast<double>(ctx.rollingShutterSkewNs.load()) / 1e6;
    std::ostringstream oss;
    oss << std::fixed << std::setprecision(2)
        << R"({"ok":)" << (st == ACAMERA_OK ? "true" : "false")
        << R"(,"cameraId":")" << jsonEscape(cameraId)
        << R"(","format":")" << formatToName(imageFormat)
        << R"(","size":")" << width << "x" << height
        << R"(","gpuSampledUsage":)" << ((usage & AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE) ? "true" : "false")
        << R"(,"framesCaptured":)" << frames
        << R"(,"ahbZeroCopyAcquired":)" << ctx.ahbSuccessCount.load()
        << R"(,"plane0Bytes":)" << ctx.rawPlaneBytes.load()
        << R"(,"measuredFps":)" << measuredFps
        << R"(,"avgFrameDeltaMs":)" << avgDeltaMs
        << R"(,"p95FrameDeltaMs":)" << p95DeltaMs
        << R"(,"rollingShutterSkewMs":)" << skewMs
        << R"(,"oisBatchesObserved":)" << ctx.oisSampleBatches.load()
        << R"(,"silentStillFired":)" << (silentStillFired ? "true" : "false")
        << "}";
    return oss.str();
}

std::string fireSilentNdkStill(
    const std::string& cameraId,
    int32_t imageFormat,
    int32_t width,
    int32_t height) {
    return runNdkStreamBenchmark(cameraId, imageFormat, width, height, 350, true);
}

} // namespace bista
