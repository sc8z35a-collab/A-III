#include "bista_egl_presenter.h"

#include <android/log.h>

#include <algorithm>
#include <cmath>

#define EGL_TAG "BISTA_EGL_PRES"
#define EGL_LOGI(...) __android_log_print(ANDROID_LOG_INFO, EGL_TAG, __VA_ARGS__)
#define EGL_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, EGL_TAG, __VA_ARGS__)

namespace bista {

namespace {

const char* kVertSrc = R"(#version 300 es
precision highp float;
uniform vec2 uScale;
uniform int uRotMode; // 0=0deg, 1=90cw, 2=180, 3=270cw
uniform int uMirrorH;
out vec2 vUv;

void main() {
    vec2 pos[4] = vec2[4](
        vec2(-1.0, -1.0),
        vec2( 1.0, -1.0),
        vec2(-1.0,  1.0),
        vec2( 1.0,  1.0)
    );
    vec2 uv[4] = vec2[4](
        vec2(0.0, 1.0),
        vec2(1.0, 1.0),
        vec2(0.0, 0.0),
        vec2(1.0, 0.0)
    );
    vec2 p = pos[gl_VertexID] * uScale;
    gl_Position = vec4(p, 0.0, 1.0);

    vec2 t = uv[gl_VertexID];
    if (uMirrorH != 0) {
        t.x = 1.0 - t.x;
    }
    vec2 r = t;
    if (uRotMode == 1) {        // 90 deg CW
        r = vec2(t.y, 1.0 - t.x);
    } else if (uRotMode == 2) { // 180 deg
        r = vec2(1.0 - t.x, 1.0 - t.y);
    } else if (uRotMode == 3) { // 270 deg CW
        r = vec2(1.0 - t.y, t.x);
    }
    vUv = r;
}
)";

const char* kFragSrc = R"(#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uTex;
in vec2 vUv;
out vec4 fragColor;

void main() {
    fragColor = texture(uTex, vUv);
}
)";

GLuint compileShader(GLenum type, const char* src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char logBuf[512];
        glGetShaderInfoLog(s, sizeof(logBuf), nullptr, logBuf);
        EGL_LOGE("Shader compile failed: %s", logBuf);
        glDeleteShader(s);
        return 0;
    }
    return s;
}

} // namespace

BistaEglPresenter::BistaEglPresenter() = default;

BistaEglPresenter::~BistaEglPresenter() {
    shutdown();
}

bool BistaEglPresenter::init() {
    if (display_ != EGL_NO_DISPLAY) return true;

    display_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display_ == EGL_NO_DISPLAY) {
        EGL_LOGE("eglGetDisplay failed");
        return false;
    }
    EGLint major = 0, minor = 0;
    if (!eglInitialize(display_, &major, &minor)) {
        EGL_LOGE("eglInitialize failed: 0x%x", eglGetError());
        return false;
    }

    pfnGetNativeClientBuffer_ = reinterpret_cast<PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC>(
        eglGetProcAddress("eglGetNativeClientBufferANDROID"));
    pfnCreateImageKHR_ = reinterpret_cast<PFNEGLCREATEIMAGEKHRPROC>(
        eglGetProcAddress("eglCreateImageKHR"));
    pfnDestroyImageKHR_ = reinterpret_cast<PFNEGLDESTROYIMAGEKHRPROC>(
        eglGetProcAddress("eglDestroyImageKHR"));
    pfnPresentationTimeANDROID_ = reinterpret_cast<PFNEGLPRESENTATIONTIMEANDROIDPROC>(
        eglGetProcAddress("eglPresentationTimeANDROID"));
    pfnImageTargetTexture2DOES_ = reinterpret_cast<PFNGLEGLIMAGETARGETTEXTURE2DOESPROC>(
        eglGetProcAddress("glEGLImageTargetTexture2DOES"));

    if (!pfnGetNativeClientBuffer_ || !pfnCreateImageKHR_ || !pfnDestroyImageKHR_ || !pfnImageTargetTexture2DOES_) {
        EGL_LOGE("Missing required EGL/GLES AHB extension entry points");
        shutdown();
        return false;
    }

    const EGLint cfgAttrs8[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_RECORDABLE_ANDROID, 1,
        EGL_NONE
    };
    EGLint numCfg = 0;
    if (!eglChooseConfig(display_, cfgAttrs8, &config8_, 1, &numCfg) || numCfg < 1) {
        // Retry without EGL_RECORDABLE_ANDROID if needed
        const EGLint fallback8[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
            EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8,
            EGL_BLUE_SIZE, 8,
            EGL_ALPHA_SIZE, 8,
            EGL_NONE
        };
        if (!eglChooseConfig(display_, fallback8, &config8_, 1, &numCfg) || numCfg < 1) {
            EGL_LOGE("eglChooseConfig 8-bit failed");
            shutdown();
            return false;
        }
    }

    // Optional 10-bit config for HLG10 / Main10 encoder surfaces
    const EGLint cfgAttrs10[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 10,
        EGL_GREEN_SIZE, 10,
        EGL_BLUE_SIZE, 10,
        EGL_ALPHA_SIZE, 2,
        EGL_RECORDABLE_ANDROID, 1,
        EGL_NONE
    };
    EGLint num10 = 0;
    if (!eglChooseConfig(display_, cfgAttrs10, &config10_, 1, &num10) || num10 < 1) {
        config10_ = nullptr;
    }

    const EGLint ctxAttrs[] = {
        EGL_CONTEXT_CLIENT_VERSION, 3,
        EGL_NONE
    };
    context_ = eglCreateContext(display_, config8_, EGL_NO_CONTEXT, ctxAttrs);
    if (context_ == EGL_NO_CONTEXT) {
        EGL_LOGE("eglCreateContext failed: 0x%x", eglGetError());
        shutdown();
        return false;
    }

    const EGLint pbAttrs[] = {
        EGL_WIDTH, 1,
        EGL_HEIGHT, 1,
        EGL_NONE
    };
    pbufferSurface_ = eglCreatePbufferSurface(display_, config8_, pbAttrs);
    if (pbufferSurface_ == EGL_NO_SURFACE) {
        EGL_LOGE("eglCreatePbufferSurface failed");
        shutdown();
        return false;
    }

    if (!eglMakeCurrent(display_, pbufferSurface_, pbufferSurface_, context_)) {
        EGL_LOGE("eglMakeCurrent pbuffer failed");
        shutdown();
        return false;
    }

    if (!compileBlitProgram()) {
        shutdown();
        return false;
    }

    glGenVertexArrays(1, &vao_);
    EGL_LOGI("EGL presenter initialized (EGL %d.%d, 10-bit=%d)", major, minor, config10_ != nullptr ? 1 : 0);
    return true;
}

bool BistaEglPresenter::compileBlitProgram() {
    GLuint vs = compileShader(GL_VERTEX_SHADER, kVertSrc);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, kFragSrc);
    if (!vs || !fs) {
        if (vs) glDeleteShader(vs);
        if (fs) glDeleteShader(fs);
        return false;
    }
    prog_ = glCreateProgram();
    glAttachShader(prog_, vs);
    glAttachShader(prog_, fs);
    glLinkProgram(prog_);
    glDeleteShader(vs);
    glDeleteShader(fs);

    GLint linked = 0;
    glGetProgramiv(prog_, GL_LINK_STATUS, &linked);
    if (!linked) {
        char logBuf[512];
        glGetProgramInfoLog(prog_, sizeof(logBuf), nullptr, logBuf);
        EGL_LOGE("Program link failed: %s", logBuf);
        glDeleteProgram(prog_);
        prog_ = 0;
        return false;
    }

    locScale_ = glGetUniformLocation(prog_, "uScale");
    locRotMode_ = glGetUniformLocation(prog_, "uRotMode");
    locMirror_ = glGetUniformLocation(prog_, "uMirrorH");
    locTex_ = glGetUniformLocation(prog_, "uTex");
    return true;
}

bool BistaEglPresenter::bindOutputAhbs(
    AHardwareBuffer* cleanAhb, int32_t cleanW, int32_t cleanH,
    AHardwareBuffer* previewAhb, int32_t previewW, int32_t previewH) {
    if (display_ == EGL_NO_DISPLAY) return false;
    eglMakeCurrent(display_, pbufferSurface_, pbufferSurface_, context_);
    releaseOutputAhbs();

    const EGLint imgAttrs[] = { EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE };

    if (cleanAhb) {
        EGLClientBuffer cb = pfnGetNativeClientBuffer_(cleanAhb);
        cleanEglImg_ = pfnCreateImageKHR_(display_, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, cb, imgAttrs);
        if (cleanEglImg_ == EGL_NO_IMAGE_KHR) {
            EGL_LOGE("Failed to import cleanAhb into EGLImageKHR: 0x%x", eglGetError());
            return false;
        }
        glGenTextures(1, &cleanTex_);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, cleanTex_);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        pfnImageTargetTexture2DOES_(GL_TEXTURE_EXTERNAL_OES, cleanEglImg_);
        cleanW_ = cleanW;
        cleanH_ = cleanH;
    }

    if (previewAhb) {
        EGLClientBuffer cb = pfnGetNativeClientBuffer_(previewAhb);
        previewEglImg_ = pfnCreateImageKHR_(display_, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, cb, imgAttrs);
        if (previewEglImg_ == EGL_NO_IMAGE_KHR) {
            EGL_LOGE("Failed to import previewAhb into EGLImageKHR: 0x%x", eglGetError());
            return false;
        }
        glGenTextures(1, &previewTex_);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, previewTex_);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        pfnImageTargetTexture2DOES_(GL_TEXTURE_EXTERNAL_OES, previewEglImg_);
        previewW_ = previewW;
        previewH_ = previewH;
    }

    glBindTexture(GL_TEXTURE_EXTERNAL_OES, 0);
    return true;
}

void BistaEglPresenter::releaseOutputAhbs() {
    if (display_ == EGL_NO_DISPLAY) return;
    eglMakeCurrent(display_, pbufferSurface_, pbufferSurface_, context_);
    if (cleanTex_) { glDeleteTextures(1, &cleanTex_); cleanTex_ = 0; }
    if (previewTex_) { glDeleteTextures(1, &previewTex_); previewTex_ = 0; }
    if (cleanEglImg_ != EGL_NO_IMAGE_KHR) { pfnDestroyImageKHR_(display_, cleanEglImg_); cleanEglImg_ = EGL_NO_IMAGE_KHR; }
    if (previewEglImg_ != EGL_NO_IMAGE_KHR) { pfnDestroyImageKHR_(display_, previewEglImg_); previewEglImg_ = EGL_NO_IMAGE_KHR; }
}

void BistaEglPresenter::setPreviewWindow(ANativeWindow* window, int32_t rotationDeg, bool mirrorH) {
    if (display_ == EGL_NO_DISPLAY) {
        if (window) ANativeWindow_release(window);
        return;
    }
    previewRotDeg_ = ((rotationDeg % 360) + 360) % 360;
    previewMirrorH_ = mirrorH;

    // Fast-path: avoid disconnecting/reconnecting EGLSurface if the exact same ANativeWindow is already active
    if (window && window == previewWindow_ && previewSurface_ != EGL_NO_SURFACE) {
        ANativeWindow_release(window);
        return;
    }

    eglMakeCurrent(display_, pbufferSurface_, pbufferSurface_, context_);
    if (previewSurface_ != EGL_NO_SURFACE) {
        eglDestroySurface(display_, previewSurface_);
        previewSurface_ = EGL_NO_SURFACE;
    }
    if (previewWindow_) {
        ANativeWindow_release(previewWindow_);
        previewWindow_ = nullptr;
    }

    if (window) {
        if (ANativeWindow_getWidth(window) <= 0 || ANativeWindow_getHeight(window) <= 0) {
            EGL_LOGE("Ignoring preview window with non-positive dimensions");
            ANativeWindow_release(window);
            return;
        }
        previewWindow_ = window;
        previewSurface_ = eglCreateWindowSurface(display_, config8_, previewWindow_, nullptr);
        if (previewSurface_ == EGL_NO_SURFACE) {
            EGL_LOGE("eglCreateWindowSurface(preview) failed: 0x%x", eglGetError());
            ANativeWindow_release(previewWindow_);
            previewWindow_ = nullptr;
        }
    }
}

void BistaEglPresenter::setEncoderWindow(ANativeWindow* window, bool prefer10Bit) {
    if (display_ == EGL_NO_DISPLAY) {
        if (window) ANativeWindow_release(window);
        return;
    }
    eglMakeCurrent(display_, pbufferSurface_, pbufferSurface_, context_);
    if (encoderSurface_ != EGL_NO_SURFACE) {
        eglDestroySurface(display_, encoderSurface_);
        encoderSurface_ = EGL_NO_SURFACE;
    }
    if (encoderWindow_) {
        ANativeWindow_release(encoderWindow_);
        encoderWindow_ = nullptr;
    }

    if (window) {
        encoderWindow_ = window;
        EGLConfig chosen = (prefer10Bit && config10_ != nullptr) ? config10_ : config8_;
        encoderSurface_ = eglCreateWindowSurface(display_, chosen, encoderWindow_, nullptr);
        if (encoderSurface_ == EGL_NO_SURFACE && chosen != config8_) {
            encoderSurface_ = eglCreateWindowSurface(display_, config8_, encoderWindow_, nullptr);
        }
        if (encoderSurface_ == EGL_NO_SURFACE) {
            EGL_LOGE("eglCreateWindowSurface(encoder) failed: 0x%x", eglGetError());
            ANativeWindow_release(encoderWindow_);
            encoderWindow_ = nullptr;
        } else {
            EGL_LOGI("Encoder EGL surface attached (10-bit=%d)", (chosen == config10_) ? 1 : 0);
        }
    }
}

void BistaEglPresenter::drawFullscreenTexture(
    GLuint texId, int32_t srcW, int32_t srcH,
    int32_t dstW, int32_t dstH,
    int32_t rotationDeg, bool mirrorH, bool fitAspect) {

    glViewport(0, 0, dstW, dstH);
    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    int rotMode = 0;
    if (rotationDeg == 90) rotMode = 1;
    else if (rotationDeg == 180) rotMode = 2;
    else if (rotationDeg == 270) rotMode = 3;

    float sx = 1.0f, sy = 1.0f;
    if (fitAspect && srcW > 0 && srcH > 0 && dstW > 0 && dstH > 0) {
        float effSrcW = (rotMode == 1 || rotMode == 3) ? static_cast<float>(srcH) : static_cast<float>(srcW);
        float effSrcH = (rotMode == 1 || rotMode == 3) ? static_cast<float>(srcW) : static_cast<float>(srcH);
        float srcAspect = effSrcW / effSrcH;
        float dstAspect = static_cast<float>(dstW) / static_cast<float>(dstH);
        if (srcAspect > dstAspect) {
            sy = dstAspect / srcAspect;
        } else {
            sx = srcAspect / dstAspect;
        }
    }

    glUseProgram(prog_);
    glBindVertexArray(vao_);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, texId);
    glUniform1i(locTex_, 0);
    glUniform2f(locScale_, sx, sy);
    glUniform1i(locRotMode_, rotMode);
    glUniform1i(locMirror_, mirrorH ? 1 : 0);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, 0);
    glBindVertexArray(0);
}

void BistaEglPresenter::presentPreview() {
    if (previewSurface_ == EGL_NO_SURFACE || previewTex_ == 0) return;
    if (!eglMakeCurrent(display_, previewSurface_, previewSurface_, context_)) return;

    EGLint dstW = 0, dstH = 0;
    eglQuerySurface(display_, previewSurface_, EGL_WIDTH, &dstW);
    eglQuerySurface(display_, previewSurface_, EGL_HEIGHT, &dstH);
    if (dstW <= 0 || dstH <= 0) return;

    drawFullscreenTexture(previewTex_, previewW_, previewH_, dstW, dstH,
                          previewRotDeg_, previewMirrorH_, true);
    eglSwapBuffers(display_, previewSurface_);
    glFinish();
}

void BistaEglPresenter::presentEncoder(int64_t frameTimestampNs) {
    if (encoderSurface_ == EGL_NO_SURFACE || cleanTex_ == 0) return;
    if (!eglMakeCurrent(display_, encoderSurface_, encoderSurface_, context_)) return;

    EGLint dstW = 0, dstH = 0;
    eglQuerySurface(display_, encoderSurface_, EGL_WIDTH, &dstW);
    eglQuerySurface(display_, encoderSurface_, EGL_HEIGHT, &dstH);
    if (dstW <= 0 || dstH <= 0) return;

    // Encoder always receives clean unrotated sensor landscape (orientation stored cleanly in MP4 muxer hint)
    drawFullscreenTexture(cleanTex_, cleanW_, cleanH_, dstW, dstH, 0, false, false);
    if (pfnPresentationTimeANDROID_) {
        pfnPresentationTimeANDROID_(display_, encoderSurface_, static_cast<EGLnsecsANDROID>(frameTimestampNs));
    }
    eglSwapBuffers(display_, encoderSurface_);
    glFinish();
}

void BistaEglPresenter::shutdown() {
    if (display_ == EGL_NO_DISPLAY) return;

    setPreviewWindow(nullptr, 0, false);
    setEncoderWindow(nullptr, false);
    releaseOutputAhbs();

    eglMakeCurrent(display_, pbufferSurface_, pbufferSurface_, context_);
    if (vao_) { glDeleteVertexArrays(1, &vao_); vao_ = 0; }
    if (prog_) { glDeleteProgram(prog_); prog_ = 0; }

    eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (pbufferSurface_ != EGL_NO_SURFACE) { eglDestroySurface(display_, pbufferSurface_); pbufferSurface_ = EGL_NO_SURFACE; }
    if (context_ != EGL_NO_CONTEXT) { eglDestroyContext(display_, context_); context_ = EGL_NO_CONTEXT; }
    eglTerminate(display_);
    display_ = EGL_NO_DISPLAY;
}

} // namespace bista
