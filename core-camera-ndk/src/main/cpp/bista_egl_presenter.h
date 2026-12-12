#pragma once

#include <android/hardware_buffer.h>
#include <android/native_window.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>

#include <cstdint>

namespace bista {

/**
 * Zero-copy EGL / GLES 3.0 Dual-Surface Presenter (must be used exclusively on the GPU worker thread).
 * Imports Vulkan output AHardwareBuffers as EGLImageKHR -> GL_TEXTURE_EXTERNAL_OES and presents:
 *   1) Preview AHB -> Viewfinder ANativeWindow (aspect-fit + upright rotation + front mirror)
 *   2) Clean AHB   -> MediaCodec input ANativeWindow (stamped with exact hardware PTS via eglPresentationTimeANDROID)
 */
class BistaEglPresenter {
public:
    BistaEglPresenter();
    ~BistaEglPresenter();

    bool init();
    void shutdown();

    bool bindOutputAhbs(AHardwareBuffer* cleanAhb, int32_t cleanW, int32_t cleanH,
                        AHardwareBuffer* previewAhb, int32_t previewW, int32_t previewH);
    void releaseOutputAhbs();

    void setPreviewWindow(ANativeWindow* window, int32_t rotationDeg, bool mirrorH);
    void setEncoderWindow(ANativeWindow* window, bool prefer10Bit);

    bool hasPreviewSurface() const { return previewSurface_ != EGL_NO_SURFACE; }
    bool hasEncoderSurface() const { return encoderSurface_ != EGL_NO_SURFACE; }

    void presentPreview();
    void presentEncoder(int64_t frameTimestampNs);

private:
    bool compileBlitProgram();
    void drawFullscreenTexture(GLuint texId, int32_t srcW, int32_t srcH,
                               int32_t dstW, int32_t dstH,
                               int32_t rotationDeg, bool mirrorH, bool fitAspect);

    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLConfig config8_ = nullptr;
    EGLConfig config10_ = nullptr;
    EGLContext context_ = EGL_NO_CONTEXT;
    EGLSurface pbufferSurface_ = EGL_NO_SURFACE;

    EGLSurface previewSurface_ = EGL_NO_SURFACE;
    ANativeWindow* previewWindow_ = nullptr;
    int32_t previewRotDeg_ = 90;
    bool previewMirrorH_ = false;

    EGLSurface encoderSurface_ = EGL_NO_SURFACE;
    ANativeWindow* encoderWindow_ = nullptr;

    EGLImageKHR cleanEglImg_ = EGL_NO_IMAGE_KHR;
    EGLImageKHR previewEglImg_ = EGL_NO_IMAGE_KHR;
    GLuint cleanTex_ = 0;
    GLuint previewTex_ = 0;
    int32_t cleanW_ = 0, cleanH_ = 0;
    int32_t previewW_ = 0, previewH_ = 0;

    GLuint prog_ = 0;
    GLuint vao_ = 0;
    GLint locScale_ = -1;
    GLint locRotMode_ = -1;
    GLint locMirror_ = -1;
    GLint locTex_ = -1;

    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC pfnGetNativeClientBuffer_ = nullptr;
    PFNEGLCREATEIMAGEKHRPROC pfnCreateImageKHR_ = nullptr;
    PFNEGLDESTROYIMAGEKHRPROC pfnDestroyImageKHR_ = nullptr;
    PFNEGLPRESENTATIONTIMEANDROIDPROC pfnPresentationTimeANDROID_ = nullptr;
    PFNGLEGLIMAGETARGETTEXTURE2DOESPROC pfnImageTargetTexture2DOES_ = nullptr;
};

} // namespace bista
