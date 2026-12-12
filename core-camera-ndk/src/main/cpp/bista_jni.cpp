#include "bista_native.h"
#include "bista_vulkan_engine.h"

#include <android/hardware_buffer_jni.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <cstring>
#include <string>

namespace {

std::string fromJString(JNIEnv* env, jstring jstr) {
    if (!jstr) return {};
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    std::string out(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

jstring toJString(JNIEnv* env, const std::string& s) {
    return env->NewStringUTF(s.c_str());
}

jfloatArray telemetryToFloatArray(JNIEnv* env, const bista::FrameTelemetryOut& t) {
    jfloat vals[6] = {
        t.gpuMs,
        t.horizonRollDeg,
        t.gyroHz,
        t.cropScale,
        t.avgLuma,
        t.clippedPct
    };
    jfloatArray arr = env->NewFloatArray(6);
    if (arr) {
        env->SetFloatArrayRegion(arr, 0, 6, vals);
    }
    return arr;
}

} // namespace

extern "C" {

// ===== Phase 0 Hardware Lab Probes =====

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_probeNdkCameras(JNIEnv* env, jobject) {
    return toJString(env, bista::probeNdkCameras());
}

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_runNdkStreamBenchmark(
    JNIEnv* env,
    jobject,
    jstring cameraId,
    jint imageFormat,
    jint width,
    jint height,
    jint durationMs,
    jboolean fireSilentStill) {
    return toJString(
        env,
        bista::runNdkStreamBenchmark(
            fromJString(env, cameraId),
            imageFormat,
            width,
            height,
            durationMs,
            fireSilentStill == JNI_TRUE,
            0));
}

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_runNdkStreamBenchmarkFps(
    JNIEnv* env,
    jobject,
    jstring cameraId,
    jint imageFormat,
    jint width,
    jint height,
    jint durationMs,
    jboolean fireSilentStill,
    jint targetFps) {
    return toJString(
        env,
        bista::runNdkStreamBenchmark(
            fromJString(env, cameraId),
            imageFormat,
            width,
            height,
            durationMs,
            fireSilentStill == JNI_TRUE,
            targetFps));
}

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_fireSilentNdkStill(
    JNIEnv* env,
    jobject,
    jstring cameraId,
    jint imageFormat,
    jint width,
    jint height) {
    return toJString(
        env,
        bista::fireSilentNdkStill(fromJString(env, cameraId), imageFormat, width, height));
}

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_probeVulkanAndZeroCopy(JNIEnv* env, jobject) {
    return toJString(env, bista::probeVulkanAndZeroCopy());
}

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_runVulkanComputeBenchmark(
    JNIEnv* env,
    jobject,
    jint width,
    jint height,
    jint iterations) {
    return toJString(env, bista::runVulkanComputeBenchmark(width, height, iterations));
}

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_probeAdpfAndCpu(JNIEnv* env, jobject) {
    return toJString(env, bista::probeAdpfAndCpu());
}

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_runNeonRawCompressionBenchmark(
    JNIEnv* env,
    jobject,
    jint width,
    jint height,
    jint frames) {
    return toJString(env, bista::runNeonRawCompressionBenchmark(width, height, frames));
}

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_runUfsStorageStressTest(
    JNIEnv* env,
    jobject,
    jstring cacheDir,
    jint totalMegabytes,
    jint chunkMegabytes) {
    return toJString(
        env,
        bista::runUfsStorageStressTest(fromJString(env, cacheDir), totalMegabytes, chunkMegabytes));
}

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_runImuRateBenchmark(
    JNIEnv* env,
    jobject,
    jint durationMs) {
    return toJString(env, bista::runImuRateBenchmark(durationMs));
}

// ===== Phase 1 Live Vulkan 1.3 + HyperGimbal + Zero-Copy EGL Engine =====

JNIEXPORT void JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineSetDiagnosticPath(
    JNIEnv* env,
    jobject,
    jstring path) {
    bista::BistaVulkanEngine::setDiagnosticPath(fromJString(env, path));
}

JNIEXPORT jlong JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineCreate(
    JNIEnv*,
    jobject,
    jint outWidth,
    jint outHeight,
    jint previewWidth,
    jint previewHeight) {
    auto* eng = new bista::BistaVulkanEngine(outWidth, outHeight, previewWidth, previewHeight);
    if (!eng->start()) {
        delete eng;
        return 0L;
    }
    return reinterpret_cast<jlong>(eng);
}

JNIEXPORT void JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineDestroy(JNIEnv*, jobject, jlong handle) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (eng) {
        eng->shutdown();
        delete eng;
    }
}

JNIEXPORT void JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineSetPreviewSurface(
    JNIEnv* env,
    jobject,
    jlong handle,
    jobject surface,
    jint rotationDeg,
    jboolean mirrorH) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (!eng) return;
    ANativeWindow* win = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    eng->setPreviewSurface(win, rotationDeg, mirrorH == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineSetEncoderSurface(
    JNIEnv* env,
    jobject,
    jlong handle,
    jobject surface,
    jboolean prefer10Bit) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (!eng) return;
    ANativeWindow* win = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    eng->setEncoderSurface(win, prefer10Bit == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineResetStabilizer(JNIEnv*, jobject, jlong handle) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (eng) eng->resetStabilizer();
}

JNIEXPORT void JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineClearCameraCache(JNIEnv*, jobject, jlong handle) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (eng) eng->clearCameraCache();
}

JNIEXPORT void JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineUpdateParams(
    JNIEnv* env,
    jobject,
    jlong handle,
    jint gimbalMode,
    jint colorMode,
    jint flags,
    jint sensorOrientationDeg,
    jint cfaPattern,
    jfloatArray floats22) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (!eng || !floats22) return;
    jsize len = env->GetArrayLength(floats22);
    if (len < 22) return;
    jfloat f[22];
    env->GetFloatArrayRegion(floats22, 0, 22, f);

    bista::EngineIspParams p{};
    p.gimbalMode = static_cast<bista::GimbalMode>(gimbalMode);
    p.colorMode = colorMode;
    p.previewLutOn = (flags & 1) != 0;
    p.peakingOn = (flags & 2) != 0;
    p.zebraOn = (flags & 4) != 0;
    p.inputIsHlg = (flags & 8) != 0;
    p.isFrontCamera = (flags & 16) != 0;
    p.sensorOrientationDeg = sensorOrientationDeg;
    p.cfaPattern = cfaPattern;

    p.zoomFactor = f[0];
    p.focalNorm = f[1];
    p.taaWeight = f[2];
    p.peakingStrength = f[3];
    p.zebraThreshold = f[4];
    p.evComp = f[5];
    p.wbTemp = f[6];
    p.wbTint = f[7];
    p.blackLevel = f[8];
    p.whiteLevel = f[9];
    p.wbGainR = f[10];
    p.wbGainG = f[11];
    p.wbGainB = f[12];
    for (int i = 0; i < 9; ++i) {
        p.ccm[i] = f[13 + i];
    }
    eng->updateParams(p);
}

JNIEXPORT jfloatArray JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineProcessYuvHardwareBuffer(
    JNIEnv* env,
    jobject,
    jlong handle,
    jobject hardwareBuffer,
    jlong timestampNs,
    jlong rollingShutterSkewNs,
    jlong exposureNs) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (!eng || !hardwareBuffer) return telemetryToFloatArray(env, {});
    AHardwareBuffer* ahb = AHardwareBuffer_fromHardwareBuffer(env, hardwareBuffer);
    if (!ahb) return telemetryToFloatArray(env, {});
    auto tel = eng->processYuvHardwareBuffer(ahb, timestampNs, rollingShutterSkewNs, exposureNs);
    return telemetryToFloatArray(env, tel);
}

JNIEXPORT jfloatArray JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineProcessRaw16Buffer(
    JNIEnv* env,
    jobject,
    jlong handle,
    jobject directByteBuffer,
    jint rowStrideBytes,
    jint rawWidth,
    jint rawHeight,
    jlong timestampNs,
    jlong rollingShutterSkewNs,
    jlong exposureNs) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (!eng || !directByteBuffer) return telemetryToFloatArray(env, {});
    const auto* ptr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(directByteBuffer));
    jlong cap = env->GetDirectBufferCapacity(directByteBuffer);
    if (!ptr || cap <= 0) return telemetryToFloatArray(env, {});
    auto tel = eng->processRaw16Buffer(
        ptr, static_cast<size_t>(cap), rowStrideBytes, rawWidth, rawHeight,
        timestampNs, rollingShutterSkewNs, exposureNs);
    return telemetryToFloatArray(env, tel);
}

JNIEXPORT jboolean JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineCopyWaveformScope(
    JNIEnv* env,
    jobject,
    jlong handle,
    jintArray outBins2048) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (!eng || !outBins2048 || env->GetArrayLength(outBins2048) < 2048) return JNI_FALSE;
    int32_t tmp[2048];
    if (!eng->copyWaveformScope(tmp)) return JNI_FALSE;
    env->SetIntArrayRegion(outBins2048, 0, 2048, tmp);
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineGetDiagnostics(
    JNIEnv* env,
    jobject,
    jlong handle) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (!eng) return toJString(env, "ENGINE_NULL");
    return toJString(env, eng->diagnosticsSummary());
}

JNIEXPORT jlong JNICALL
Java_com_bista_camera_ndk_BistaNativeBridge_engineGetEncoderFramesPresented(
    JNIEnv*,
    jobject,
    jlong handle) {
    auto* eng = reinterpret_cast<bista::BistaVulkanEngine*>(handle);
    if (!eng) return 0L;
    return static_cast<jlong>(eng->encoderFramesPresented());
}

} // extern "C"

