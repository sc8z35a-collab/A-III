#include "bista_native.h"

#include <jni.h>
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

} // namespace

extern "C" {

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
            fireSilentStill == JNI_TRUE));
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

} // extern "C"
