#include "bista_egl_presenter.h"

#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <cstdio>

#define EGL_TAG "BISTA_EGL_PRES"
#define EGL_LOGI(...) __android_log_print(ANDROID_LOG_INFO, EGL_TAG, __VA_ARGS__)
#define EGL_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, EGL_TAG, __VA_ARGS__)

namespace bista {

namespace {

// Fullscreen quad for MediaCodec encoder input (unrotated clean landscape; orientation is MP4 hint)
const char* kVertSrc = R"(#version 300 es
precision highp float;
out vec2 vUv;

void main() {
    vec2 pos[4] = vec2[4](
        vec2(-1.0, -1.0),
        vec2( 1.0, -1.0),
        vec2(-1.0,  1.0),
        vec2( 1.0,  1.0)
    );
    // OpenGL NDC (-1,-1)=Bottom-Left -> texture row H-1 (v=1.0), (-1,+1)=Top-Left -> row 0 (v=0.0)
    vec2 uv[4] = vec2[4](
        vec2(0.0, 1.0),
        vec2(1.0, 1.0),
        vec2(0.0, 0.0),
        vec2(1.0, 0.0)
    );
    gl_Position = vec4(pos[gl_VertexID], 0.0, 1.0);
    vUv = uv[gl_VertexID];
}
)";

const char* kFragExtSrc = R"(#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uTex;
in vec2 vUv;
out vec4 fragColor;

void main() {
    fragColor = vec4(texture(uTex, vUv).rgb, 1.0);
}
)";

const char* kFrag2dSrc = R"(#version 300 es
precision highp float;
uniform sampler2D uTex;
in vec2 vUv;
out vec4 fragColor;

void main() {
    fragColor = vec4(texture(uTex, vUv).rgb, 1.0);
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

GLuint linkProgram(const char* vsSrc, const char* fsSrc) {
    GLuint vs = compileShader(GL_VERTEX_SHADER, vsSrc);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, fsSrc);
    if (!vs || !fs) {
        if (vs) glDeleteShader(vs);
        if (fs) glDeleteShader(fs);
        return 0;
    }
    GLuint prog = glCreateProgram();
    glAttachShader(prog, vs);
    glAttachShader(prog, fs);
    glLinkProgram(prog);
    glDeleteShader(vs);
    glDeleteShader(fs);

    GLint linked = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &linked);
    if (!linked) {
        char logBuf[512];
        glGetProgramInfoLog(prog, sizeof(logBuf), nullptr, logBuf);
        EGL_LOGE("Program link failed: %s", logBuf);
        glDeleteProgram(prog);
        return 0;
    }
    return prog;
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
        lastError_ = "eglGetDisplay failed";
        EGL_LOGE("%s", lastError_.c_str());
        return false;
    }
    EGLint major = 0, minor = 0;
    if (!eglInitialize(display_, &major, &minor)) {
        lastError_ = "eglInitialize failed";
        EGL_LOGE("eglInitialize failed: 0x%x", eglGetError());
        display_ = EGL_NO_DISPLAY;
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
        lastError_ = "Missing required EGL/GLES AHB extension entry points";
        EGL_LOGE("%s", lastError_.c_str());
        shutdown();
        return false;
    }

    // 1) Mandatory 8-bit recordable config + dedicated matched context
    EGLConfig cfg8 = nullptr;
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
    if (!eglChooseConfig(display_, cfgAttrs8, &cfg8, 1, &numCfg) || numCfg < 1) {
        const EGLint fallback8[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
            EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8,
            EGL_BLUE_SIZE, 8,
            EGL_ALPHA_SIZE, 8,
            EGL_NONE
        };
        if (!eglChooseConfig(display_, fallback8, &cfg8, 1, &numCfg) || numCfg < 1) {
            lastError_ = "eglChooseConfig 8-bit failed";
            EGL_LOGE("%s", lastError_.c_str());
            shutdown();
            return false;
        }
    }

    if (!initContextResources(ctx8_, cfg8)) {
        lastError_ = "Failed to initialize 8-bit EGL context";
        shutdown();
        return false;
    }

    // 2) Optional 10-bit recordable config + its OWN matched context (eliminates EGL_BAD_MATCH!)
    EGLConfig cfg10 = nullptr;
    const EGLint cfgAttrs10[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
        EGL_RED_SIZE, 10,
        EGL_GREEN_SIZE, 10,
        EGL_BLUE_SIZE, 10,
        EGL_ALPHA_SIZE, 2,
        EGL_RECORDABLE_ANDROID, 1,
        EGL_NONE
    };
    EGLint num10 = 0;
    if (eglChooseConfig(display_, cfgAttrs10, &cfg10, 1, &num10) && num10 >= 1 && cfg10 != nullptr) {
        if (!initContextResources(ctx10_, cfg10)) {
            EGL_LOGI("10-bit EGL context init declined; will use 8-bit recordable context cleanly");
            destroyContextResources(ctx10_);
        }
    }

    eglMakeCurrent(display_, ctx8_.pbuffer, ctx8_.pbuffer, ctx8_.context);
    EGL_LOGI("EGL encoder presenter ready (EGL %d.%d, ctx8=OK, ctx10=%s)",
             major, minor, ctx10_.context != EGL_NO_CONTEXT ? "OK" : "NONE");
    return true;
}

bool BistaEglPresenter::initContextResources(ContextResources& r, EGLConfig cfg) {
    r.config = cfg;
    const EGLint ctxAttrs[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
    r.context = eglCreateContext(display_, cfg, EGL_NO_CONTEXT, ctxAttrs);
    if (r.context == EGL_NO_CONTEXT) {
        EGL_LOGE("eglCreateContext failed: 0x%x", eglGetError());
        return false;
    }
    const EGLint pbAttrs[] = { EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE };
    r.pbuffer = eglCreatePbufferSurface(display_, cfg, pbAttrs);
    if (r.pbuffer == EGL_NO_SURFACE) {
        EGL_LOGE("eglCreatePbufferSurface failed: 0x%x", eglGetError());
        return false;
    }
    if (!eglMakeCurrent(display_, r.pbuffer, r.pbuffer, r.context)) {
        EGL_LOGE("eglMakeCurrent pbuffer failed: 0x%x", eglGetError());
        return false;
    }
    if (!compileProgramsForCurrentContext(r)) {
        return false;
    }
    glGenVertexArrays(1, &r.vao);
    return true;
}

bool BistaEglPresenter::compileProgramsForCurrentContext(ContextResources& r) {
    r.progExt = linkProgram(kVertSrc, kFragExtSrc);
    r.prog2d = linkProgram(kVertSrc, kFrag2dSrc);
    if (!r.progExt || !r.prog2d) return false;
    r.locTexExt = glGetUniformLocation(r.progExt, "uTex");
    r.locTex2d = glGetUniformLocation(r.prog2d, "uTex");
    return true;
}

void BistaEglPresenter::destroyContextResources(ContextResources& r) {
    if (display_ == EGL_NO_DISPLAY) return;
    if (r.context != EGL_NO_CONTEXT && r.pbuffer != EGL_NO_SURFACE) {
        if (eglMakeCurrent(display_, r.pbuffer, r.pbuffer, r.context)) {
            if (r.texExt) { glDeleteTextures(1, &r.texExt); r.texExt = 0; }
            if (r.tex2d) { glDeleteTextures(1, &r.tex2d); r.tex2d = 0; }
            if (r.vao) { glDeleteVertexArrays(1, &r.vao); r.vao = 0; }
            if (r.progExt) { glDeleteProgram(r.progExt); r.progExt = 0; }
            if (r.prog2d) { glDeleteProgram(r.prog2d); r.prog2d = 0; }
        }
    }
    eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (r.pbuffer != EGL_NO_SURFACE) { eglDestroySurface(display_, r.pbuffer); r.pbuffer = EGL_NO_SURFACE; }
    if (r.context != EGL_NO_CONTEXT) { eglDestroyContext(display_, r.context); r.context = EGL_NO_CONTEXT; }
    r.config = nullptr;
}

void BistaEglPresenter::attachEglImageToContext(ContextResources& r, EGLImageKHR img) {
    if (r.context == EGL_NO_CONTEXT || r.pbuffer == EGL_NO_SURFACE) return;
    if (!eglMakeCurrent(display_, r.pbuffer, r.pbuffer, r.context)) return;
    if (r.texExt) {
        glDeleteTextures(1, &r.texExt);
        r.texExt = 0;
    }
    glGenTextures(1, &r.texExt);
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, r.texExt);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    pfnImageTargetTexture2DOES_(GL_TEXTURE_EXTERNAL_OES, img);
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, 0);
}

bool BistaEglPresenter::bindCleanAhb(AHardwareBuffer* cleanAhb, int32_t width, int32_t height) {
    if (display_ == EGL_NO_DISPLAY || !cleanAhb) return false;
    releaseCleanAhb();
    use2dFallback_ = false;

    const EGLint imgAttrs[] = { EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE };
    EGLClientBuffer cb = pfnGetNativeClientBuffer_(cleanAhb);
    cleanEglImg_ = pfnCreateImageKHR_(display_, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, cb, imgAttrs);
    if (cleanEglImg_ == EGL_NO_IMAGE_KHR) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "eglCreateImageKHR(cleanAhb) failed: 0x%x", eglGetError());
        lastError_ = buf;
        EGL_LOGE("%s", lastError_.c_str());
        return false;
    }

    attachEglImageToContext(ctx8_, cleanEglImg_);
    if (ctx10_.context != EGL_NO_CONTEXT) {
        attachEglImageToContext(ctx10_, cleanEglImg_);
    }
    cleanW_ = width;
    cleanH_ = height;
    eglMakeCurrent(display_, ctx8_.pbuffer, ctx8_.pbuffer, ctx8_.context);
    return true;
}

void BistaEglPresenter::releaseCleanAhb() {
    if (display_ == EGL_NO_DISPLAY) return;
    if (ctx8_.context != EGL_NO_CONTEXT && ctx8_.texExt) {
        eglMakeCurrent(display_, ctx8_.pbuffer, ctx8_.pbuffer, ctx8_.context);
        glDeleteTextures(1, &ctx8_.texExt);
        ctx8_.texExt = 0;
    }
    if (ctx10_.context != EGL_NO_CONTEXT && ctx10_.texExt) {
        eglMakeCurrent(display_, ctx10_.pbuffer, ctx10_.pbuffer, ctx10_.context);
        glDeleteTextures(1, &ctx10_.texExt);
        ctx10_.texExt = 0;
    }
    if (cleanEglImg_ != EGL_NO_IMAGE_KHR) {
        pfnDestroyImageKHR_(display_, cleanEglImg_);
        cleanEglImg_ = EGL_NO_IMAGE_KHR;
    }
}

bool BistaEglPresenter::verifyCleanAhbReadback(float expR, float expG, float expB) {
    if (display_ == EGL_NO_DISPLAY || ctx8_.context == EGL_NO_CONTEXT || ctx8_.texExt == 0) {
        return false;
    }
    if (!eglMakeCurrent(display_, ctx8_.pbuffer, ctx8_.pbuffer, ctx8_.context)) return false;

    GLuint fbo = 0, rbTex = 0;
    glGenTextures(1, &rbTex);
    glBindTexture(GL_TEXTURE_2D, rbTex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 16, 16, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);

    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, rbTex, 0);

    bool ok = false;
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
        glViewport(0, 0, 16, 16);
        glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT);
        glUseProgram(ctx8_.progExt);
        glBindVertexArray(ctx8_.vao);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, ctx8_.texExt);
        glUniform1i(ctx8_.locTexExt, 0);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glFinish();

        uint8_t pixels[16 * 16 * 4]{};
        glReadPixels(0, 0, 16, 16, GL_RGBA, GL_UNSIGNED_BYTE, pixels);

        auto checkPx = [&](int x, int y, const char* label) -> bool {
            const uint8_t* p = &pixels[(y * 16 + x) * 4];
            int dr = std::abs(static_cast<int>(p[0]) - static_cast<int>(expR * 255.0f));
            int dg = std::abs(static_cast<int>(p[1]) - static_cast<int>(expG * 255.0f));
            int db = std::abs(static_cast<int>(p[2]) - static_cast<int>(expB * 255.0f));
            bool pass = (dr <= 24 && dg <= 24 && db <= 24);
            EGL_LOGI("SelfTest [%s (%d,%d)]: got=(%u,%u,%u) exp=(%d,%d,%d) pass=%d",
                     label, x, y, p[0], p[1], p[2],
                     static_cast<int>(expR * 255.0f),
                     static_cast<int>(expG * 255.0f),
                     static_cast<int>(expB * 255.0f), pass ? 1 : 0);
            return pass;
        };

        // Check top (row ~12%), mid (50%), and bottom (row ~88% -> catches UBWC row-135 strip bug!)
        bool pTop = checkPx(8, 13, "TOP");
        bool pMid = checkPx(8, 8, "MID");
        bool pBot = checkPx(8, 2, "BOT");
        ok = pTop && pMid && pBot;
    }

    glBindTexture(GL_TEXTURE_EXTERNAL_OES, 0);
    glBindVertexArray(0);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDeleteFramebuffers(1, &fbo);
    glDeleteTextures(1, &rbTex);
    return ok;
}

void BistaEglPresenter::enableCpuTextureFallback(int32_t width, int32_t height) {
    use2dFallback_ = true;
    cleanW_ = width;
    cleanH_ = height;
    auto initTex2d = [&](ContextResources& r) {
        if (r.context == EGL_NO_CONTEXT) return;
        if (!eglMakeCurrent(display_, r.pbuffer, r.pbuffer, r.context)) return;
        if (r.tex2d) { glDeleteTextures(1, &r.tex2d); r.tex2d = 0; }
        glGenTextures(1, &r.tex2d);
        glBindTexture(GL_TEXTURE_2D, r.tex2d);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glBindTexture(GL_TEXTURE_2D, 0);
    };
    initTex2d(ctx8_);
    if (ctx10_.context != EGL_NO_CONTEXT) initTex2d(ctx10_);
    eglMakeCurrent(display_, ctx8_.pbuffer, ctx8_.pbuffer, ctx8_.context);
    EGL_LOGI("Enabled Tier-3 GL_TEXTURE_2D fallback (%dx%d)", width, height);
}

void BistaEglPresenter::uploadFallbackToContext(ContextResources& r, const void* rgbaData, int32_t width, int32_t height) {
    if (r.context == EGL_NO_CONTEXT || r.tex2d == 0 || !rgbaData) return;
    glBindTexture(GL_TEXTURE_2D, r.tex2d);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, rgbaData);
    glBindTexture(GL_TEXTURE_2D, 0);
}

void BistaEglPresenter::uploadFallbackRgbaPixels(const void* rgbaData, int32_t width, int32_t height) {
    if (!use2dFallback_ || !rgbaData || display_ == EGL_NO_DISPLAY) return;
    ContextResources& r = (encoderUses10Bit_ && ctx10_.context != EGL_NO_CONTEXT) ? ctx10_ : ctx8_;
    if (eglMakeCurrent(display_, r.pbuffer, r.pbuffer, r.context)) {
        uploadFallbackToContext(r, rgbaData, width, height);
    }
}

void BistaEglPresenter::setEncoderWindow(ANativeWindow* window, bool prefer10Bit) {
    if (display_ == EGL_NO_DISPLAY) {
        if (window) ANativeWindow_release(window);
        return;
    }

    // Detach current encoder surface cleanly
    eglMakeCurrent(display_, ctx8_.pbuffer, ctx8_.pbuffer, ctx8_.context);
    if (encoderSurface_ != EGL_NO_SURFACE) {
        eglDestroySurface(display_, encoderSurface_);
        encoderSurface_ = EGL_NO_SURFACE;
    }
    if (encoderWindow_) {
        ANativeWindow_release(encoderWindow_);
        encoderWindow_ = nullptr;
    }
    encoderUses10Bit_ = false;
    encoderFramesPresented_.store(0);
    encoderErrors_.store(0);

    if (!window) return;

    const int32_t winW = ANativeWindow_getWidth(window);
    const int32_t winH = ANativeWindow_getHeight(window);
    if (winW <= 0 || winH <= 0) {
        lastError_ = "Encoder ANativeWindow has non-positive dimensions";
        EGL_LOGE("%s (%dx%d)", lastError_.c_str(), winW, winH);
        ANativeWindow_release(window);
        return;
    }

    encoderWindow_ = window;

    // 1) Try 10-bit surface WITH MATCHED ctx10_ (never mismatch with ctx8_!)
    if (prefer10Bit && ctx10_.context != EGL_NO_CONTEXT && ctx10_.config != nullptr) {
        EGLSurface s10 = eglCreateWindowSurface(display_, ctx10_.config, encoderWindow_, nullptr);
        if (s10 != EGL_NO_SURFACE) {
            if (eglMakeCurrent(display_, s10, s10, ctx10_.context)) {
                encoderSurface_ = s10;
                encoderUses10Bit_ = true;
                eglMakeCurrent(display_, ctx10_.pbuffer, ctx10_.pbuffer, ctx10_.context);
                EGL_LOGI("Encoder EGL surface attached cleanly (10-bit matched context, %dx%d)", winW, winH);
                return;
            } else {
                EGL_LOGE("10-bit encoder eglMakeCurrent failed (0x%x); falling back cleanly to 8-bit", eglGetError());
                eglDestroySurface(display_, s10);
            }
        }
    }

    // 2) Standard 8-bit recordable surface WITH MATCHED ctx8_
    EGLSurface s8 = eglCreateWindowSurface(display_, ctx8_.config, encoderWindow_, nullptr);
    if (s8 != EGL_NO_SURFACE) {
        if (eglMakeCurrent(display_, s8, s8, ctx8_.context)) {
            encoderSurface_ = s8;
            encoderUses10Bit_ = false;
            eglMakeCurrent(display_, ctx8_.pbuffer, ctx8_.pbuffer, ctx8_.context);
            EGL_LOGI("Encoder EGL surface attached cleanly (8-bit matched context, %dx%d)", winW, winH);
            return;
        } else {
            char buf[128];
            std::snprintf(buf, sizeof(buf), "8-bit encoder eglMakeCurrent failed: 0x%x", eglGetError());
            lastError_ = buf;
            EGL_LOGE("%s", lastError_.c_str());
            eglDestroySurface(display_, s8);
        }
    } else {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "eglCreateWindowSurface(encoder) failed: 0x%x", eglGetError());
        lastError_ = buf;
        EGL_LOGE("%s", lastError_.c_str());
    }

    ANativeWindow_release(encoderWindow_);
    encoderWindow_ = nullptr;
}

void BistaEglPresenter::drawEncoderQuad(ContextResources& r, int32_t dstW, int32_t dstH) {
    glViewport(0, 0, dstW, dstH);
    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    glBindVertexArray(r.vao);
    glActiveTexture(GL_TEXTURE0);
    if (use2dFallback_) {
        glUseProgram(r.prog2d);
        glBindTexture(GL_TEXTURE_2D, r.tex2d);
        glUniform1i(r.locTex2d, 0);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glBindTexture(GL_TEXTURE_2D, 0);
    } else {
        glUseProgram(r.progExt);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, r.texExt);
        glUniform1i(r.locTexExt, 0);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, 0);
    }
    glBindVertexArray(0);
}

bool BistaEglPresenter::presentEncoder(int64_t frameTimestampNs) {
    if (encoderSurface_ == EGL_NO_SURFACE || display_ == EGL_NO_DISPLAY) return false;
    ContextResources& r = encoderUses10Bit_ ? ctx10_ : ctx8_;
    if (r.context == EGL_NO_CONTEXT) return false;
    if (!use2dFallback_ && r.texExt == 0) return false;
    if (use2dFallback_ && r.tex2d == 0) return false;

    if (!eglMakeCurrent(display_, encoderSurface_, encoderSurface_, r.context)) {
        EGLint err = eglGetError();
        encoderErrors_.fetch_add(1);
        char buf[128];
        std::snprintf(buf, sizeof(buf), "presentEncoder eglMakeCurrent failed: 0x%x (10bit=%d)", err, encoderUses10Bit_ ? 1 : 0);
        lastError_ = buf;
        EGL_LOGE("%s", lastError_.c_str());
        return false;
    }

    EGLint dstW = 0, dstH = 0;
    eglQuerySurface(display_, encoderSurface_, EGL_WIDTH, &dstW);
    eglQuerySurface(display_, encoderSurface_, EGL_HEIGHT, &dstH);
    if (dstW <= 0 || dstH <= 0) {
        encoderErrors_.fetch_add(1);
        return false;
    }

    drawEncoderQuad(r, dstW, dstH);

    if (pfnPresentationTimeANDROID_) {
        pfnPresentationTimeANDROID_(display_, encoderSurface_, static_cast<EGLnsecsANDROID>(frameTimestampNs));
    }
    if (!eglSwapBuffers(display_, encoderSurface_)) {
        EGLint err = eglGetError();
        encoderErrors_.fetch_add(1);
        char buf[128];
        std::snprintf(buf, sizeof(buf), "presentEncoder eglSwapBuffers failed: 0x%x", err);
        lastError_ = buf;
        EGL_LOGE("%s", lastError_.c_str());
        eglMakeCurrent(display_, r.pbuffer, r.pbuffer, r.context);
        return false;
    }
    glFinish();
    eglMakeCurrent(display_, r.pbuffer, r.pbuffer, r.context);
    encoderFramesPresented_.fetch_add(1);
    return true;
}

void BistaEglPresenter::shutdown() {
    if (display_ == EGL_NO_DISPLAY) return;

    setEncoderWindow(nullptr, false);
    releaseCleanAhb();
    destroyContextResources(ctx10_);
    destroyContextResources(ctx8_);

    eglTerminate(display_);
    display_ = EGL_NO_DISPLAY;
}

} // namespace bista
