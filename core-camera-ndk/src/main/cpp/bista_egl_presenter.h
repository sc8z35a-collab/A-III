#pragma once

#include <android/hardware_buffer.h>
#include <android/native_window.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>

#include <atomic>
#include <cstdint>
#include <string>

namespace bista {

/**
 * Zero-Bug Hardened EGL / GLES 3.0 MediaCodec Encoder Presenter (GPU worker thread only).
 *
 * Key guarantees:
 *  - Dedicated matched EGLContext per EGLConfig (context8_ <-> config8_, context10_ <-> config10_)
 *    so EGL_BAD_MATCH is physically impossible on 10-bit BISTA-Log / HLG10 surfaces!
 *  - Immediate eglMakeCurrent validation on attach with automatic 8-bit fallback.
 *  - Built-in 3-point GPU readback self-test (verifyCleanAhbReadback) to prove full-frame
 *    Vulkan->EGL AHardwareBuffer transfer at startup, plus GL_TEXTURE_2D upload fallback.
 */
class BistaEglPresenter {
public:
    BistaEglPresenter();
    ~BistaEglPresenter();

    bool init();
    void shutdown();

    bool bindCleanAhb(AHardwareBuffer* cleanAhb, int32_t width, int32_t height);
    void releaseCleanAhb();

    // Startup 3-point self-test: draws cleanAhb into a 16x16 FBO and checks top/mid/bottom pixels.
    bool verifyCleanAhbReadback(float expR, float expG, float expB);

    // Tier-3 guaranteed fallback path: upload RGBA8 bytes directly into GL_TEXTURE_2D.
    void enableCpuTextureFallback(int32_t width, int32_t height);
    void uploadFallbackRgbaPixels(const void* rgbaData, int32_t width, int32_t height);

    void setEncoderWindow(ANativeWindow* window, bool prefer10Bit);
    bool hasEncoderSurface() const { return encoderSurface_ != EGL_NO_SURFACE; }

    bool presentEncoder(int64_t frameTimestampNs);

    uint64_t encoderFramesPresented() const { return encoderFramesPresented_.load(); }
    uint64_t encoderErrorCount() const { return encoderErrors_.load(); }
    std::string lastError() const { return lastError_; }

private:
    struct ContextResources {
        EGLConfig config = nullptr;
        EGLContext context = EGL_NO_CONTEXT;
        EGLSurface pbuffer = EGL_NO_SURFACE;
        GLuint progExt = 0;
        GLuint prog2d = 0;
        GLuint vao = 0;
        GLint locTexExt = -1;
        GLint locTex2d = -1;
        GLuint texExt = 0;
        GLuint tex2d = 0;
    };

    bool initContextResources(ContextResources& r, EGLConfig cfg);
    void destroyContextResources(ContextResources& r);
    bool compileProgramsForCurrentContext(ContextResources& r);
    void attachEglImageToContext(ContextResources& r, EGLImageKHR img);
    void uploadFallbackToContext(ContextResources& r, const void* rgbaData, int32_t width, int32_t height);
    void drawEncoderQuad(ContextResources& r, int32_t dstW, int32_t dstH);

    EGLDisplay display_ = EGL_NO_DISPLAY;
    ContextResources ctx8_{};
    ContextResources ctx10_{};

    EGLSurface encoderSurface_ = EGL_NO_SURFACE;
    ANativeWindow* encoderWindow_ = nullptr;
    bool encoderUses10Bit_ = false;

    EGLImageKHR cleanEglImg_ = EGL_NO_IMAGE_KHR;
    int32_t cleanW_ = 0;
    int32_t cleanH_ = 0;
    bool use2dFallback_ = false;

    std::atomic<uint64_t> encoderFramesPresented_{0};
    std::atomic<uint64_t> encoderErrors_{0};
    std::string lastError_;

    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC pfnGetNativeClientBuffer_ = nullptr;
    PFNEGLCREATEIMAGEKHRPROC pfnCreateImageKHR_ = nullptr;
    PFNEGLDESTROYIMAGEKHRPROC pfnDestroyImageKHR_ = nullptr;
    PFNEGLPRESENTATIONTIMEANDROIDPROC pfnPresentationTimeANDROID_ = nullptr;
    PFNGLEGLIMAGETARGETTEXTURE2DOESPROC pfnImageTargetTexture2DOES_ = nullptr;
};

} // namespace bista
