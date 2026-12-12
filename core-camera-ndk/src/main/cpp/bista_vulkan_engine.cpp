#include "bista_vulkan_engine.h"
#include "bista_isp_raw_spv.h"
#include "bista_isp_yuv_spv.h"
#include "bista_present_frag_spv.h"
#include "bista_present_vert_spv.h"

#include <android/log.h>
#include <fcntl.h>
#include <sys/syscall.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <sstream>

#define ENG_TAG "BISTA_VK_ENGINE"
#define ENG_LOGI(...) __android_log_print(ANDROID_LOG_INFO, ENG_TAG, __VA_ARGS__)
#define ENG_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, ENG_TAG, __VA_ARGS__)

namespace bista {

namespace {

std::mutex gDiagMu;
std::string gDiagPath;

struct alignas(16) IspPushConstants {
    uint32_t outWidth;
    uint32_t outHeight;
    uint32_t inWidth;
    uint32_t inHeight;
    float zoomFactor;
    float cropScale;
    float focalNorm;
    float taaWeight;
    uint32_t colorMode;
    uint32_t flags;
    float peakingStrength;
    float zebraThreshold;
    float evGain;
    float wbTemp;
    float wbTint;
    uint32_t frameIndex;
};
static_assert(sizeof(IspPushConstants) == 64, "Push constants must match GLSL 64-byte layout");

struct alignas(16) PresentPushConstants {
    float sx;
    float sy;
    int32_t rotMode;
    int32_t mirrorH;
};
static_assert(sizeof(PresentPushConstants) == 16, "PresentPushConstants must be 16 bytes");

struct alignas(16) UnifiedIspUbo {
    float stripRows[48 * 4]; // 16 x 3 vec4s
    float ccmRow0[4];
    float ccmRow1[4];
    float ccmRow2[4];
    float wbAndBlack[4];     // r, g, b, blackLevel
    float rawMeta[4];        // invWhiteRange, rowStridePixels, cfaPattern, maxRawWords
};

constexpr size_t kScopeBytes = (2048 + 8) * sizeof(uint32_t);
constexpr size_t kInitialRawStagingBytes = 32 * 1024 * 1024;
constexpr size_t kMaxRawStagingBytes = 64 * 1024 * 1024;
constexpr uint64_t kFenceTimeoutNs = 2000000000ULL; // 2s bounded wait (never deadlock!)

pid_t getCurrentTid() {
    return static_cast<pid_t>(syscall(SYS_gettid));
}

float finiteOr(float v, float fallback) {
    return std::isfinite(v) ? v : fallback;
}

} // namespace

void BistaVulkanEngine::setDiagnosticPath(const std::string& path) {
    std::lock_guard<std::mutex> lock(gDiagMu);
    gDiagPath = path;
}

void BistaVulkanEngine::writeBreadcrumb(const char* stage) {
    if (!stage) return;
    ENG_LOGI("STAGE: %s", stage);
    std::string path;
    {
        std::lock_guard<std::mutex> lock(gDiagMu);
        path = gDiagPath;
    }
    if (path.empty()) return;
    int fd = open(path.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd >= 0) {
        (void)write(fd, stage, std::strlen(stage));
        (void)fsync(fd);
        close(fd);
    }
}

std::string BistaVulkanEngine::lastError() const {
    std::lock_guard<std::mutex> lock(errMu_);
    if (!lastError_.empty()) return lastError_;
    return presenter_.lastError();
}

std::string BistaVulkanEngine::diagnosticsSummary() const {
    const char* tierName = "NONE";
    switch (encoderTier_) {
        case EncoderTransferTier::AHB_LINEAR_NON_UBWC: tierName = "T1_LIN_AHB"; break;
        case EncoderTransferTier::AHB_VULKAN_EXPORT:   tierName = "T2_VK_EXP"; break;
        case EncoderTransferTier::CPU_STAGING_TEX2D:   tierName = "T3_STG_2D"; break;
        default: break;
    }
    std::ostringstream oss;
    oss << "VK_SWAP " << swapchainExtent_.width << "x" << swapchainExtent_.height
        << " | ENC:" << tierName
        << " | EncF:" << presenter_.encoderFramesPresented()
        << " | EncErr:" << presenter_.encoderErrorCount();
    return oss.str();
}

BistaVulkanEngine::BistaVulkanEngine(int32_t outW, int32_t outH, int32_t /*previewW*/, int32_t /*previewH*/)
    : outW_(std::max(320, outW)),
      outH_(std::max(240, outH)),
      previewW_(std::max(320, outW)),
      previewH_(std::max(240, outH)) {}

BistaVulkanEngine::~BistaVulkanEngine() {
    shutdown();
}

bool BistaVulkanEngine::start() {
    if (gpuThread_.joinable()) return initialized_;
    stopThread_.store(false);
    gpuThread_ = std::thread(&BistaVulkanEngine::gpuThreadMain, this);

    bool ok = false;
    runOnGpuThreadSync([&]() {
        writeBreadcrumb("1:init_vulkan");
        ok = initVulkanOnThread();
        if (ok) {
            writeBreadcrumb("2:create_targets");
            ok = createWorkingTargetsOnThread();
        }
        if (ok) {
            writeBreadcrumb("3:create_raw_pipe");
            ok = createRawPipelineOnThread();
        }
        if (ok) {
            writeBreadcrumb("4:create_present_pipe");
            ok = createPresentResourcesOnThread();
        }
        if (ok) {
            writeBreadcrumb("5:init_egl_encoder");
            ok = presenter_.init();
        }
        if (ok) {
            writeBreadcrumb("6:verify_encoder_bridge");
            ok = initCleanEncoderBridgeOnThread();
        }
        if (ok) {
            writeBreadcrumb("7:init_adpf_and_gimbal");
            APerformanceHintManager* hm = APerformanceHint_getManager();
            if (hm) {
                int32_t tid = static_cast<int32_t>(getCurrentTid());
                adpfSession_ = APerformanceHint_createSession(hm, &tid, 1, 16666666LL);
            }
            gimbal_.start();
            initialized_ = true;
            writeBreadcrumb("7:engine_ready");
            ENG_LOGI("BistaVulkanEngine ready: out=%dx%d GPU=%s encTier=%d",
                     outW_, outH_, devProps_.deviceName, static_cast<int>(encoderTier_));
        } else {
            ENG_LOGE("BistaVulkanEngine initialization failed: %s", lastError().c_str());
            writeBreadcrumb("ERR:engine_init_failed");
            destroyCleanBridgeOnThread();
            presenter_.shutdown();
            destroyVulkanOnThread();
        }
    });
    if (!ok) {
        {
            std::lock_guard<std::mutex> lock(qMu_);
            stopThread_.store(true);
        }
        qCv_.notify_all();
        if (gpuThread_.joinable()) gpuThread_.join();
    }
    return ok;
}

void BistaVulkanEngine::shutdown() {
    if (!gpuThread_.joinable()) return;
    runOnGpuThreadSync([&]() {
        gimbal_.stop();
        if (adpfSession_) {
            APerformanceHint_closeSession(adpfSession_);
            adpfSession_ = nullptr;
        }
        destroySwapchainOnThread(true);
        if (previewWindow_) {
            ANativeWindow_release(previewWindow_);
            previewWindow_ = nullptr;
        }
        destroyCleanBridgeOnThread();
        presenter_.shutdown();
        destroyVulkanOnThread();
        initialized_ = false;
        writeBreadcrumb("99:clean_shutdown");
    });

    {
        std::lock_guard<std::mutex> lock(qMu_);
        stopThread_.store(true);
    }
    qCv_.notify_all();
    gpuThread_.join();
}

void BistaVulkanEngine::gpuThreadMain() {
    while (true) {
        std::function<void()> task;
        {
            std::unique_lock<std::mutex> lock(qMu_);
            qCv_.wait(lock, [&]() { return stopThread_.load() || !tasks_.empty(); });
            if (stopThread_.load() && tasks_.empty()) break;
            task = std::move(tasks_.front());
            tasks_.pop();
        }
        if (task) task();
    }
}

void BistaVulkanEngine::runOnGpuThreadSync(std::function<void()> task) {
    if (!gpuThread_.joinable() || stopThread_.load()) return;
    // Prevent re-entrant self-deadlock if already executing on GPU worker thread
    if (std::this_thread::get_id() == gpuThread_.get_id()) {
        task();
        return;
    }
    std::mutex doneMu;
    std::condition_variable doneCv;
    bool done = false;
    {
        std::lock_guard<std::mutex> lock(qMu_);
        if (stopThread_.load()) return;
        tasks_.push([&]() {
            task();
            {
                std::lock_guard<std::mutex> dl(doneMu);
                done = true;
            }
            doneCv.notify_one();
        });
    }
    qCv_.notify_one();
    std::unique_lock<std::mutex> dl(doneMu);
    doneCv.wait(dl, [&]() { return done; });
}

void BistaVulkanEngine::setPreviewSurface(ANativeWindow* window, int32_t rotationDeg, bool mirrorH) {
    runOnGpuThreadSync([&]() {
        previewRotDeg_ = ((rotationDeg % 360) + 360) % 360;
        previewMirrorH_ = mirrorH;

        if (!initialized_) {
            if (window) ANativeWindow_release(window);
            return;
        }

        // Fast-path: exact same ANativeWindow already attached -> only rebuild swapchain if resized
        if (window && window == previewWindow_ && swapchain_ != VK_NULL_HANDLE) {
            int32_t w = ANativeWindow_getWidth(window);
            int32_t h = ANativeWindow_getHeight(window);
            ANativeWindow_release(window);
            if (w > 0 && h > 0 &&
                (static_cast<uint32_t>(w) != swapchainExtent_.width ||
                 static_cast<uint32_t>(h) != swapchainExtent_.height)) {
                recreateSwapchainOnThread();
            }
            return;
        }

        destroySwapchainOnThread(true);
        if (previewWindow_) {
            ANativeWindow_release(previewWindow_);
            previewWindow_ = nullptr;
        }

        if (!window) return;
        if (ANativeWindow_getWidth(window) <= 0 || ANativeWindow_getHeight(window) <= 0) {
            ENG_LOGE("Ignoring preview window with non-positive dimensions");
            ANativeWindow_release(window);
            return;
        }

        previewWindow_ = window;
        VkAndroidSurfaceCreateInfoKHR sCi{};
        sCi.sType = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR;
        sCi.window = previewWindow_;
        VkResult sr = vkCreateAndroidSurfaceKHR(instance_, &sCi, nullptr, &vkSurface_);
        if (sr != VK_SUCCESS) {
            ENG_LOGE("vkCreateAndroidSurfaceKHR failed: %d", sr);
            ANativeWindow_release(previewWindow_);
            previewWindow_ = nullptr;
            return;
        }

        VkBool32 presentOk = VK_FALSE;
        vkGetPhysicalDeviceSurfaceSupportKHR(physDevice_, queueFamily_, vkSurface_, &presentOk);
        if (!presentOk) {
            ENG_LOGE("Queue family %u does not support Vulkan surface presentation", queueFamily_);
            destroySwapchainOnThread(true);
            ANativeWindow_release(previewWindow_);
            previewWindow_ = nullptr;
            return;
        }

        if (!recreateSwapchainOnThread()) {
            ENG_LOGE("Initial Vulkan Swapchain creation failed");
            destroySwapchainOnThread(true);
            ANativeWindow_release(previewWindow_);
            previewWindow_ = nullptr;
        }
    });
}

void BistaVulkanEngine::setEncoderSurface(ANativeWindow* window, bool prefer10Bit) {
    runOnGpuThreadSync([&]() {
        if (!initialized_) {
            if (window) ANativeWindow_release(window);
            return;
        }
        presenter_.setEncoderWindow(window, prefer10Bit);
    });
}

void BistaVulkanEngine::updateParams(const EngineIspParams& params) {
    std::lock_guard<std::mutex> lock(paramMu_);
    if (params.colorMode != params_.colorMode ||
        params.isFrontCamera != params_.isFrontCamera ||
        params.inputIsHlg != params_.inputIsHlg ||
        std::fabs(params.zoomFactor - params_.zoomFactor) > 0.08f) {
        resetHistoryRequested_.store(true);
    }
    params_ = params;
}

void BistaVulkanEngine::resetStabilizer() {
    runOnGpuThreadSync([&]() {
        gimbal_.resetFilter();
        historyPrimed_ = false;
    });
}

void BistaVulkanEngine::clearCameraCache() {
    runOnGpuThreadSync([&]() {
        evictAllCameraAhbs();
        historyPrimed_ = false;
        std::lock_guard<std::mutex> sl(scopeMu_);
        std::memset(latestWaveform_, 0, sizeof(latestWaveform_));
        hasWaveform_ = false;
    });
}

bool BistaVulkanEngine::copyWaveformScope(int32_t* outBins2048) {
    if (!outBins2048) return false;
    std::lock_guard<std::mutex> lock(scopeMu_);
    if (!hasWaveform_) return false;
    std::memcpy(outBins2048, latestWaveform_, sizeof(latestWaveform_));
    return true;
}

uint32_t BistaVulkanEngine::findMemType(uint32_t typeBits, VkMemoryPropertyFlags required) const {
    for (uint32_t i = 0; i < memProps_.memoryTypeCount; ++i) {
        if ((typeBits & (1u << i)) && ((memProps_.memoryTypes[i].propertyFlags & required) == required)) {
            return i;
        }
    }
    return UINT32_MAX;
}

void BistaVulkanEngine::recordImageBarrier(
    VkCommandBuffer cmd, VkImage img,
    VkImageLayout oldL, VkImageLayout newL,
    VkAccessFlags srcA, VkAccessFlags dstA,
    VkPipelineStageFlags srcS, VkPipelineStageFlags dstS,
    uint32_t srcQueueFamily, uint32_t dstQueueFamily) {
    VkImageMemoryBarrier b{};
    b.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    b.srcAccessMask = srcA;
    b.dstAccessMask = dstA;
    b.oldLayout = oldL;
    b.newLayout = newL;
    b.srcQueueFamilyIndex = srcQueueFamily;
    b.dstQueueFamilyIndex = dstQueueFamily;
    b.image = img;
    b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    vkCmdPipelineBarrier(cmd, srcS, dstS, 0, 0, nullptr, 0, nullptr, 1, &b);
}

bool BistaVulkanEngine::initVulkanOnThread() {
    VkApplicationInfo appInfo{};
    appInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    appInfo.pApplicationName = "BISTA_CINEMA";
    appInfo.applicationVersion = VK_MAKE_VERSION(0, 3, 0);
    appInfo.pEngineName = "BISTA_VULKAN_13";
    appInfo.engineVersion = VK_MAKE_VERSION(0, 3, 0);
    appInfo.apiVersion = VK_API_VERSION_1_3;

    const char* instExts[] = {
        VK_KHR_SURFACE_EXTENSION_NAME,
        VK_KHR_ANDROID_SURFACE_EXTENSION_NAME
    };
    VkInstanceCreateInfo instCi{};
    instCi.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    instCi.pApplicationInfo = &appInfo;
    instCi.enabledExtensionCount = 2;
    instCi.ppEnabledExtensionNames = instExts;
    if (vkCreateInstance(&instCi, nullptr, &instance_) != VK_SUCCESS) {
        std::lock_guard<std::mutex> el(errMu_);
        lastError_ = "vkCreateInstance failed";
        return false;
    }

    uint32_t gpuCount = 0;
    vkEnumeratePhysicalDevices(instance_, &gpuCount, nullptr);
    if (gpuCount == 0) return false;
    std::vector<VkPhysicalDevice> gpus(gpuCount);
    vkEnumeratePhysicalDevices(instance_, &gpuCount, gpus.data());
    physDevice_ = gpus[0];

    vkGetPhysicalDeviceProperties(physDevice_, &devProps_);
    vkGetPhysicalDeviceMemoryProperties(physDevice_, &memProps_);

    uint32_t qCount = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(physDevice_, &qCount, nullptr);
    std::vector<VkQueueFamilyProperties> qProps(qCount);
    vkGetPhysicalDeviceQueueFamilyProperties(physDevice_, &qCount, qProps.data());
    for (uint32_t i = 0; i < qCount; ++i) {
        if ((qProps[i].queueFlags & (VK_QUEUE_COMPUTE_BIT | VK_QUEUE_GRAPHICS_BIT)) ==
            (VK_QUEUE_COMPUTE_BIT | VK_QUEUE_GRAPHICS_BIT)) {
            queueFamily_ = i;
            break;
        }
    }
    if (queueFamily_ == UINT32_MAX) return false;

    uint32_t extCount = 0;
    vkEnumerateDeviceExtensionProperties(physDevice_, nullptr, &extCount, nullptr);
    std::vector<VkExtensionProperties> exts(extCount);
    vkEnumerateDeviceExtensionProperties(physDevice_, nullptr, &extCount, exts.data());
    bool hasAhb = false;
    bool hasSwapchain = false;
    for (const auto& e : exts) {
        if (std::strcmp(e.extensionName, VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME) == 0) {
            hasAhb = true;
        } else if (std::strcmp(e.extensionName, VK_KHR_SWAPCHAIN_EXTENSION_NAME) == 0) {
            hasSwapchain = true;
        } else if (std::strcmp(e.extensionName, VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME) == 0) {
            hasQueueForeign_ = true;
        }
    }
    if (!hasAhb || !hasSwapchain) {
        std::lock_guard<std::mutex> el(errMu_);
        lastError_ = "Missing required Vulkan AHB or Swapchain device extension";
        return false;
    }

    std::vector<const char*> devExts = {
        VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME,
        VK_KHR_SWAPCHAIN_EXTENSION_NAME
    };
    if (hasQueueForeign_) {
        devExts.push_back(VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME);
    }

    VkPhysicalDeviceSamplerYcbcrConversionFeatures ycbcrFeat{};
    ycbcrFeat.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SAMPLER_YCBCR_CONVERSION_FEATURES;
    ycbcrFeat.samplerYcbcrConversion = VK_TRUE;

    float prio = 1.0f;
    VkDeviceQueueCreateInfo qCi{};
    qCi.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
    qCi.queueFamilyIndex = queueFamily_;
    qCi.queueCount = 1;
    qCi.pQueuePriorities = &prio;

    VkDeviceCreateInfo devCi{};
    devCi.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
    devCi.pNext = &ycbcrFeat;
    devCi.queueCreateInfoCount = 1;
    devCi.pQueueCreateInfos = &qCi;
    devCi.enabledExtensionCount = static_cast<uint32_t>(devExts.size());
    devCi.ppEnabledExtensionNames = devExts.data();

    if (vkCreateDevice(physDevice_, &devCi, nullptr, &device_) != VK_SUCCESS) {
        std::lock_guard<std::mutex> el(errMu_);
        lastError_ = "vkCreateDevice failed";
        return false;
    }
    vkGetDeviceQueue(device_, queueFamily_, 0, &queue_);

    pfnGetAhbProps_ = reinterpret_cast<PFN_vkGetAndroidHardwareBufferPropertiesANDROID>(
        vkGetDeviceProcAddr(device_, "vkGetAndroidHardwareBufferPropertiesANDROID"));
    pfnGetMemAhb_ = reinterpret_cast<PFN_vkGetMemoryAndroidHardwareBufferANDROID>(
        vkGetDeviceProcAddr(device_, "vkGetMemoryAndroidHardwareBufferANDROID"));
    if (!pfnGetAhbProps_) {
        std::lock_guard<std::mutex> el(errMu_);
        lastError_ = "vkGetAndroidHardwareBufferPropertiesANDROID missing";
        return false;
    }

    VkCommandPoolCreateInfo cpCi{};
    cpCi.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    cpCi.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    cpCi.queueFamilyIndex = queueFamily_;
    if (vkCreateCommandPool(device_, &cpCi, nullptr, &cmdPool_) != VK_SUCCESS) return false;

    VkCommandBufferAllocateInfo cbAi{};
    cbAi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    cbAi.commandPool = cmdPool_;
    cbAi.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cbAi.commandBufferCount = 1;
    if (vkAllocateCommandBuffers(device_, &cbAi, &cmdBuf_) != VK_SUCCESS) return false;

    VkFenceCreateInfo fCi{};
    fCi.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
    if (vkCreateFence(device_, &fCi, nullptr, &fence_) != VK_SUCCESS) return false;

    VkSemaphoreCreateInfo sCi{};
    sCi.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
    if (vkCreateSemaphore(device_, &sCi, nullptr, &imgAvailSem_) != VK_SUCCESS) return false;

    VkQueryPoolCreateInfo qpCi{};
    qpCi.sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO;
    qpCi.queryType = VK_QUERY_TYPE_TIMESTAMP;
    qpCi.queryCount = 2;
    vkCreateQueryPool(device_, &qpCi, nullptr, &tsQueryPool_);

    auto makeShader = [&](const uint32_t* code, size_t sizeBytes, VkShaderModule& mod) -> bool {
        VkShaderModuleCreateInfo ci{};
        ci.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
        ci.codeSize = sizeBytes;
        ci.pCode = code;
        return vkCreateShaderModule(device_, &ci, nullptr, &mod) == VK_SUCCESS;
    };
    if (!makeShader(kBistaIspYuvSpv, sizeof(kBistaIspYuvSpv), yuvShaderMod_)) return false;
    if (!makeShader(kBistaIspRawSpv, sizeof(kBistaIspRawSpv), rawShaderMod_)) return false;
    if (!makeShader(kBistaPresentVertSpv, sizeof(kBistaPresentVertSpv), presentVertMod_)) return false;
    if (!makeShader(kBistaPresentFragSpv, sizeof(kBistaPresentFragSpv), presentFragMod_)) return false;

    VkSamplerCreateInfo sampCi{};
    sampCi.sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO;
    sampCi.magFilter = VK_FILTER_LINEAR;
    sampCi.minFilter = VK_FILTER_LINEAR;
    sampCi.mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST;
    sampCi.addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    sampCi.addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    sampCi.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    if (vkCreateSampler(device_, &sampCi, nullptr, &linearSampler_) != VK_SUCCESS) return false;

    return true;
}

bool BistaVulkanEngine::createWorkingTargetsOnThread() {
    auto createDeviceImage = [&](int32_t w, int32_t h, VkImage& img, VkDeviceMemory& mem, VkImageView& view) -> bool {
        VkImageCreateInfo ci{};
        ci.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
        ci.imageType = VK_IMAGE_TYPE_2D;
        ci.format = VK_FORMAT_R8G8B8A8_UNORM;
        ci.extent = {static_cast<uint32_t>(w), static_cast<uint32_t>(h), 1};
        ci.mipLevels = 1;
        ci.arrayLayers = 1;
        ci.samples = VK_SAMPLE_COUNT_1_BIT;
        ci.tiling = VK_IMAGE_TILING_OPTIMAL;
        ci.usage = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT |
                   VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        ci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        ci.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        if (vkCreateImage(device_, &ci, nullptr, &img) != VK_SUCCESS) return false;

        VkMemoryRequirements mr{};
        vkGetImageMemoryRequirements(device_, img, &mr);
        uint32_t mt = findMemType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        if (mt == UINT32_MAX) mt = findMemType(mr.memoryTypeBits, 0);
        VkMemoryAllocateInfo ai{};
        ai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
        ai.allocationSize = mr.size;
        ai.memoryTypeIndex = mt;
        if (vkAllocateMemory(device_, &ai, nullptr, &mem) != VK_SUCCESS) return false;
        if (vkBindImageMemory(device_, img, mem, 0) != VK_SUCCESS) return false;

        VkImageViewCreateInfo vi{};
        vi.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
        vi.image = img;
        vi.viewType = VK_IMAGE_VIEW_TYPE_2D;
        vi.format = VK_FORMAT_R8G8B8A8_UNORM;
        vi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        return vkCreateImageView(device_, &vi, nullptr, &view) == VK_SUCCESS;
    };

    if (!createDeviceImage(outW_, outH_, cleanWorkImg_[0], cleanWorkMem_[0], cleanWorkView_[0])) return false;
    if (!createDeviceImage(outW_, outH_, cleanWorkImg_[1], cleanWorkMem_[1], cleanWorkView_[1])) return false;
    if (!createDeviceImage(outW_, outH_, previewWorkImg_, previewWorkMem_, previewWorkView_)) return false;

    auto createHostBuffer = [&](VkDeviceSize sz, VkBufferUsageFlags usage, VkBuffer& buf, VkDeviceMemory& mem, void** mapped) -> bool {
        VkBufferCreateInfo ci{};
        ci.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
        ci.size = sz;
        ci.usage = usage;
        ci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        if (vkCreateBuffer(device_, &ci, nullptr, &buf) != VK_SUCCESS) return false;

        VkMemoryRequirements mr{};
        vkGetBufferMemoryRequirements(device_, buf, &mr);
        uint32_t mt = findMemType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        if (mt == UINT32_MAX) mt = findMemType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);
        if (mt == UINT32_MAX) return false;

        VkMemoryAllocateInfo ai{};
        ai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
        ai.allocationSize = mr.size;
        ai.memoryTypeIndex = mt;
        if (vkAllocateMemory(device_, &ai, nullptr, &mem) != VK_SUCCESS) return false;
        if (vkBindBufferMemory(device_, buf, mem, 0) != VK_SUCCESS) return false;
        return vkMapMemory(device_, mem, 0, sz, 0, mapped) == VK_SUCCESS;
    };

    if (!createHostBuffer(sizeof(UnifiedIspUbo), VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT, uboBuf_, uboMem_, &uboMapped_)) {
        return false;
    }
    void* scopePtr = nullptr;
    if (!createHostBuffer(kScopeBytes, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                          scopeBuf_, scopeMem_, &scopePtr)) {
        return false;
    }
    scopeMapped_ = static_cast<uint32_t*>(scopePtr);

    rawStagingBytes_ = kInitialRawStagingBytes;
    if (!createHostBuffer(rawStagingBytes_, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                          rawStagingBuf_, rawStagingMem_, &rawStagingMapped_)) {
        return false;
    }

    // Prime initial image layouts cleanly
    VkCommandBufferBeginInfo bi{};
    bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkResetCommandBuffer(cmdBuf_, 0);
    vkBeginCommandBuffer(cmdBuf_, &bi);
    recordImageBarrier(cmdBuf_, cleanWorkImg_[0], VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                       0, VK_ACCESS_SHADER_READ_BIT, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    recordImageBarrier(cmdBuf_, cleanWorkImg_[1], VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                       0, VK_ACCESS_SHADER_READ_BIT, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    recordImageBarrier(cmdBuf_, previewWorkImg_, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                       0, VK_ACCESS_SHADER_READ_BIT, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT);
    vkEndCommandBuffer(cmdBuf_);

    vkResetFences(device_, 1, &fence_);
    VkSubmitInfo si{};
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &cmdBuf_;
    vkQueueSubmit(queue_, 1, &si, fence_);
    vkWaitForFences(device_, 1, &fence_, VK_TRUE, kFenceTimeoutNs);
    return true;
}

bool BistaVulkanEngine::ensureRawStagingCapacityOnThread(size_t requiredBytes) {
    if (requiredBytes <= rawStagingBytes_) return true;
    if (requiredBytes > kMaxRawStagingBytes) return false;

    vkDeviceWaitIdle(device_);
    if (rawStagingBuf_) { vkDestroyBuffer(device_, rawStagingBuf_, nullptr); rawStagingBuf_ = VK_NULL_HANDLE; }
    if (rawStagingMem_) { vkFreeMemory(device_, rawStagingMem_, nullptr); rawStagingMem_ = VK_NULL_HANDLE; }
    rawStagingMapped_ = nullptr;
    rawStagingBytes_ = 0;

    VkBufferCreateInfo ci{};
    ci.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
    ci.size = requiredBytes;
    ci.usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
    ci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    if (vkCreateBuffer(device_, &ci, nullptr, &rawStagingBuf_) != VK_SUCCESS) return false;

    VkMemoryRequirements mr{};
    vkGetBufferMemoryRequirements(device_, rawStagingBuf_, &mr);
    uint32_t mt = findMemType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    if (mt == UINT32_MAX) mt = findMemType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);
    if (mt == UINT32_MAX) return false;

    VkMemoryAllocateInfo ai{};
    ai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    ai.allocationSize = mr.size;
    ai.memoryTypeIndex = mt;
    if (vkAllocateMemory(device_, &ai, nullptr, &rawStagingMem_) != VK_SUCCESS) return false;
    if (vkBindBufferMemory(device_, rawStagingBuf_, rawStagingMem_, 0) != VK_SUCCESS) return false;
    if (vkMapMemory(device_, rawStagingMem_, 0, requiredBytes, 0, &rawStagingMapped_) != VK_SUCCESS) return false;
    rawStagingBytes_ = requiredBytes;
    updateRawDescriptorSets();
    return true;
}

bool BistaVulkanEngine::createRawPipelineOnThread() {
    VkDescriptorSetLayoutBinding bindings[6]{};
    bindings[0] = {0, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
    bindings[1] = {1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
    bindings[2] = {2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
    bindings[3] = {3, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
    bindings[4] = {4, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
    bindings[5] = {5, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};

    VkDescriptorSetLayoutCreateInfo dslCi{};
    dslCi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
    dslCi.bindingCount = 6;
    dslCi.pBindings = bindings;
    if (vkCreateDescriptorSetLayout(device_, &dslCi, nullptr, &rawDescLayout_) != VK_SUCCESS) return false;

    VkPushConstantRange pcr{VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(IspPushConstants)};
    VkPipelineLayoutCreateInfo plCi{};
    plCi.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
    plCi.setLayoutCount = 1;
    plCi.pSetLayouts = &rawDescLayout_;
    plCi.pushConstantRangeCount = 1;
    plCi.pPushConstantRanges = &pcr;
    if (vkCreatePipelineLayout(device_, &plCi, nullptr, &rawPipeLayout_) != VK_SUCCESS) return false;

    VkComputePipelineCreateInfo cpCi{};
    cpCi.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO;
    cpCi.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    cpCi.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
    cpCi.stage.module = rawShaderMod_;
    cpCi.stage.pName = "main";
    cpCi.layout = rawPipeLayout_;
    if (vkCreateComputePipelines(device_, VK_NULL_HANDLE, 1, &cpCi, nullptr, &rawPipeline_) != VK_SUCCESS) return false;

    VkDescriptorPoolSize sizes[] = {
        {VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 4},
        {VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 2},
        {VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 4},
        {VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 2}
    };
    VkDescriptorPoolCreateInfo dpCi{};
    dpCi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
    dpCi.maxSets = 2;
    dpCi.poolSizeCount = 4;
    dpCi.pPoolSizes = sizes;
    if (vkCreateDescriptorPool(device_, &dpCi, nullptr, &rawDescPool_) != VK_SUCCESS) return false;

    VkDescriptorSetLayout layouts[2] = {rawDescLayout_, rawDescLayout_};
    VkDescriptorSetAllocateInfo dsAi{};
    dsAi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsAi.descriptorPool = rawDescPool_;
    dsAi.descriptorSetCount = 2;
    dsAi.pSetLayouts = layouts;
    if (vkAllocateDescriptorSets(device_, &dsAi, rawDescSet_) != VK_SUCCESS) return false;

    updateRawDescriptorSets();
    return true;
}

void BistaVulkanEngine::updateRawDescriptorSets() {
    for (uint32_t p = 0; p < 2; ++p) {
        VkDescriptorBufferInfo rawBi{rawStagingBuf_, 0, rawStagingBytes_};
        VkDescriptorImageInfo histIi{linearSampler_, cleanWorkView_[1 - p], VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
        VkDescriptorImageInfo cleanIi{VK_NULL_HANDLE, cleanWorkView_[p], VK_IMAGE_LAYOUT_GENERAL};
        VkDescriptorImageInfo prevIi{VK_NULL_HANDLE, previewWorkView_, VK_IMAGE_LAYOUT_GENERAL};
        VkDescriptorBufferInfo scopeBi{scopeBuf_, 0, kScopeBytes};
        VkDescriptorBufferInfo uboBi{uboBuf_, 0, sizeof(UnifiedIspUbo)};

        VkWriteDescriptorSet writes[6]{};
        writes[0] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, rawDescSet_[p], 0, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, nullptr, &rawBi, nullptr};
        writes[1] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, rawDescSet_[p], 1, 0, 1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, &histIi, nullptr, nullptr};
        writes[2] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, rawDescSet_[p], 2, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, &cleanIi, nullptr, nullptr};
        writes[3] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, rawDescSet_[p], 3, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, &prevIi, nullptr, nullptr};
        writes[4] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, rawDescSet_[p], 4, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, nullptr, &scopeBi, nullptr};
        writes[5] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, rawDescSet_[p], 5, 0, 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, nullptr, &uboBi, nullptr};
        vkUpdateDescriptorSets(device_, 6, writes, 0, nullptr);
    }
}

bool BistaVulkanEngine::createPresentResourcesOnThread() {
    VkDescriptorSetLayoutBinding b{};
    b.binding = 0;
    b.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    b.descriptorCount = 1;
    b.stageFlags = VK_SHADER_STAGE_FRAGMENT_BIT;

    VkDescriptorSetLayoutCreateInfo dslCi{};
    dslCi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
    dslCi.bindingCount = 1;
    dslCi.pBindings = &b;
    if (vkCreateDescriptorSetLayout(device_, &dslCi, nullptr, &presentDescLayout_) != VK_SUCCESS) return false;

    VkPushConstantRange pcr{VK_SHADER_STAGE_VERTEX_BIT, 0, sizeof(PresentPushConstants)};
    VkPipelineLayoutCreateInfo plCi{};
    plCi.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
    plCi.setLayoutCount = 1;
    plCi.pSetLayouts = &presentDescLayout_;
    plCi.pushConstantRangeCount = 1;
    plCi.pPushConstantRanges = &pcr;
    if (vkCreatePipelineLayout(device_, &plCi, nullptr, &presentPipeLayout_) != VK_SUCCESS) return false;

    VkDescriptorPoolSize poolSz{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1};
    VkDescriptorPoolCreateInfo dpCi{};
    dpCi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
    dpCi.maxSets = 1;
    dpCi.poolSizeCount = 1;
    dpCi.pPoolSizes = &poolSz;
    if (vkCreateDescriptorPool(device_, &dpCi, nullptr, &presentDescPool_) != VK_SUCCESS) return false;

    VkDescriptorSetAllocateInfo dsAi{};
    dsAi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsAi.descriptorPool = presentDescPool_;
    dsAi.descriptorSetCount = 1;
    dsAi.pSetLayouts = &presentDescLayout_;
    if (vkAllocateDescriptorSets(device_, &dsAi, &presentDescSet_) != VK_SUCCESS) return false;

    VkDescriptorImageInfo prevIi{linearSampler_, previewWorkView_, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
    VkWriteDescriptorSet w{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, presentDescSet_, 0, 0, 1,
                           VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, &prevIi, nullptr, nullptr};
    vkUpdateDescriptorSets(device_, 1, &w, 0, nullptr);
    return true;
}

bool BistaVulkanEngine::recreateSwapchainOnThread() {
    if (vkSurface_ == VK_NULL_HANDLE || !previewWindow_) return false;
    vkDeviceWaitIdle(device_);
    destroySwapchainOnThread(false);

    VkSurfaceCapabilitiesKHR caps{};
    if (vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physDevice_, vkSurface_, &caps) != VK_SUCCESS) return false;

    uint32_t fmtCount = 0;
    vkGetPhysicalDeviceSurfaceFormatsKHR(physDevice_, vkSurface_, &fmtCount, nullptr);
    if (fmtCount == 0) return false;
    std::vector<VkSurfaceFormatKHR> fmts(fmtCount);
    vkGetPhysicalDeviceSurfaceFormatsKHR(physDevice_, vkSurface_, &fmtCount, fmts.data());

    VkSurfaceFormatKHR chosenFmt = fmts[0];
    for (const auto& f : fmts) {
        if (f.format == VK_FORMAT_R8G8B8A8_UNORM && f.colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
            chosenFmt = f;
            break;
        }
    }
    swapchainFormat_ = chosenFmt.format;

    VkExtent2D extent = caps.currentExtent;
    if (extent.width == 0xFFFFFFFFu || extent.height == 0xFFFFFFFFu || extent.width == 0 || extent.height == 0) {
        int32_t w = std::max(1, ANativeWindow_getWidth(previewWindow_));
        int32_t h = std::max(1, ANativeWindow_getHeight(previewWindow_));
        extent.width = std::clamp(static_cast<uint32_t>(w), caps.minImageExtent.width, caps.maxImageExtent.width);
        extent.height = std::clamp(static_cast<uint32_t>(h), caps.minImageExtent.height, caps.maxImageExtent.height);
    }
    if (extent.width == 0 || extent.height == 0) return false;
    swapchainExtent_ = extent;

    uint32_t imgCount = std::max(caps.minImageCount + 1, 3u);
    if (caps.maxImageCount > 0 && imgCount > caps.maxImageCount) {
        imgCount = caps.maxImageCount;
    }

    VkCompositeAlphaFlagBitsKHR compAlpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
    if (!(caps.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR)) {
        if (caps.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR) {
            compAlpha = VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
        } else if (caps.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR) {
            compAlpha = VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR;
        }
    }

    // Prefer IDENTITY preTransform so SurfaceFlinger handles display orientation cleanly without double-rotating our UVs
    VkSurfaceTransformFlagBitsKHR preTransform =
        (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR)
            ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR
            : caps.currentTransform;

    uint32_t pmCount = 0;
    vkGetPhysicalDeviceSurfacePresentModesKHR(physDevice_, vkSurface_, &pmCount, nullptr);
    std::vector<VkPresentModeKHR> pms(pmCount);
    if (pmCount > 0) vkGetPhysicalDeviceSurfacePresentModesKHR(physDevice_, vkSurface_, &pmCount, pms.data());
    VkPresentModeKHR presentMode = VK_PRESENT_MODE_FIFO_KHR;
    for (auto pm : pms) {
        if (pm == VK_PRESENT_MODE_MAILBOX_KHR) {
            presentMode = VK_PRESENT_MODE_MAILBOX_KHR;
            break;
        }
    }

    VkSwapchainCreateInfoKHR swCi{};
    swCi.sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR;
    swCi.surface = vkSurface_;
    swCi.minImageCount = imgCount;
    swCi.imageFormat = chosenFmt.format;
    swCi.imageColorSpace = chosenFmt.colorSpace;
    swCi.imageExtent = swapchainExtent_;
    swCi.imageArrayLayers = 1;
    swCi.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
    swCi.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
    swCi.preTransform = preTransform;
    swCi.compositeAlpha = compAlpha;
    swCi.presentMode = presentMode;
    swCi.clipped = VK_TRUE;

    VkResult res = vkCreateSwapchainKHR(device_, &swCi, nullptr, &swapchain_);
    if (res != VK_SUCCESS) {
        ENG_LOGE("vkCreateSwapchainKHR failed: %d", res);
        return false;
    }

    uint32_t actualImgs = 0;
    vkGetSwapchainImagesKHR(device_, swapchain_, &actualImgs, nullptr);
    swapchainImages_.resize(actualImgs);
    vkGetSwapchainImagesKHR(device_, swapchain_, &actualImgs, swapchainImages_.data());

    // RenderPass clearing letterbox bars to OLED pitch black
    VkAttachmentDescription colorAtt{};
    colorAtt.format = swapchainFormat_;
    colorAtt.samples = VK_SAMPLE_COUNT_1_BIT;
    colorAtt.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
    colorAtt.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    colorAtt.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    colorAtt.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    colorAtt.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    colorAtt.finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;

    VkAttachmentReference colorRef{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription subpass{};
    subpass.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    subpass.colorAttachmentCount = 1;
    subpass.pColorAttachments = &colorRef;

    VkSubpassDependency dep{};
    dep.srcSubpass = VK_SUBPASS_EXTERNAL;
    dep.dstSubpass = 0;
    dep.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dep.dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dep.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;

    VkRenderPassCreateInfo rpCi{};
    rpCi.sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO;
    rpCi.attachmentCount = 1;
    rpCi.pAttachments = &colorAtt;
    rpCi.subpassCount = 1;
    rpCi.pSubpasses = &subpass;
    rpCi.dependencyCount = 1;
    rpCi.pDependencies = &dep;
    if (vkCreateRenderPass(device_, &rpCi, nullptr, &presentRenderPass_) != VK_SUCCESS) {
        destroySwapchainOnThread(false);
        return false;
    }

    // Fullscreen-quad graphics pipeline
    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
    stages[0].module = presentVertMod_;
    stages[0].pName = "main";
    stages[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
    stages[1].module = presentFragMod_;
    stages[1].pName = "main";

    VkPipelineVertexInputStateCreateInfo vi{};
    vi.sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;

    VkPipelineInputAssemblyStateCreateInfo ia{};
    ia.sType = VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO;
    ia.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;

    VkPipelineViewportStateCreateInfo vp{};
    vp.sType = VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO;
    vp.viewportCount = 1;
    vp.scissorCount = 1;

    VkPipelineRasterizationStateCreateInfo rs{};
    rs.sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO;
    rs.polygonMode = VK_POLYGON_MODE_FILL;
    rs.cullMode = VK_CULL_MODE_NONE;
    rs.frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE;
    rs.lineWidth = 1.0f;

    VkPipelineMultisampleStateCreateInfo ms{};
    ms.sType = VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO;
    ms.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;

    VkPipelineColorBlendAttachmentState cbAtt{};
    cbAtt.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT |
                           VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT;
    VkPipelineColorBlendStateCreateInfo cb{};
    cb.sType = VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO;
    cb.attachmentCount = 1;
    cb.pAttachments = &cbAtt;

    VkDynamicState dynStates[2] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo dyn{};
    dyn.sType = VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO;
    dyn.dynamicStateCount = 2;
    dyn.pDynamicStates = dynStates;

    VkGraphicsPipelineCreateInfo gpCi{};
    gpCi.sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
    gpCi.stageCount = 2;
    gpCi.pStages = stages;
    gpCi.pVertexInputState = &vi;
    gpCi.pInputAssemblyState = &ia;
    gpCi.pViewportState = &vp;
    gpCi.pRasterizationState = &rs;
    gpCi.pMultisampleState = &ms;
    gpCi.pColorBlendState = &cb;
    gpCi.pDynamicState = &dyn;
    gpCi.layout = presentPipeLayout_;
    gpCi.renderPass = presentRenderPass_;
    gpCi.subpass = 0;

    if (vkCreateGraphicsPipelines(device_, VK_NULL_HANDLE, 1, &gpCi, nullptr, &presentPipeline_) != VK_SUCCESS) {
        destroySwapchainOnThread(false);
        return false;
    }

    swapchainViews_.resize(actualImgs, VK_NULL_HANDLE);
    swapchainFramebuffers_.resize(actualImgs, VK_NULL_HANDLE);
    renderDoneSems_.resize(actualImgs, VK_NULL_HANDLE);
    VkSemaphoreCreateInfo semCi{};
    semCi.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
    for (uint32_t i = 0; i < actualImgs; ++i) {
        if (vkCreateSemaphore(device_, &semCi, nullptr, &renderDoneSems_[i]) != VK_SUCCESS) {
            destroySwapchainOnThread(false);
            return false;
        }
        VkImageViewCreateInfo viewCi{};
        viewCi.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
        viewCi.image = swapchainImages_[i];
        viewCi.viewType = VK_IMAGE_VIEW_TYPE_2D;
        viewCi.format = swapchainFormat_;
        viewCi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        if (vkCreateImageView(device_, &viewCi, nullptr, &swapchainViews_[i]) != VK_SUCCESS) {
            destroySwapchainOnThread(false);
            return false;
        }
        VkFramebufferCreateInfo fbCi{};
        fbCi.sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO;
        fbCi.renderPass = presentRenderPass_;
        fbCi.attachmentCount = 1;
        fbCi.pAttachments = &swapchainViews_[i];
        fbCi.width = swapchainExtent_.width;
        fbCi.height = swapchainExtent_.height;
        fbCi.layers = 1;
        if (vkCreateFramebuffer(device_, &fbCi, nullptr, &swapchainFramebuffers_[i]) != VK_SUCCESS) {
            destroySwapchainOnThread(false);
            return false;
        }
    }

    ENG_LOGI("Pure Vulkan Viewfinder Swapchain ready: %ux%u (%u images, fmt=%d, pm=%d)",
             swapchainExtent_.width, swapchainExtent_.height, actualImgs,
             static_cast<int>(swapchainFormat_), static_cast<int>(presentMode));
    return true;
}

void BistaVulkanEngine::destroySwapchainOnThread(bool destroySurface) {
    if (device_ != VK_NULL_HANDLE) {
        vkDeviceWaitIdle(device_);
        for (auto sem : renderDoneSems_) {
            if (sem) vkDestroySemaphore(device_, sem, nullptr);
        }
        renderDoneSems_.clear();
        for (auto fb : swapchainFramebuffers_) {
            if (fb) vkDestroyFramebuffer(device_, fb, nullptr);
        }
        for (auto v : swapchainViews_) {
            if (v) vkDestroyImageView(device_, v, nullptr);
        }
        swapchainFramebuffers_.clear();
        swapchainViews_.clear();
        swapchainImages_.clear();

        if (presentPipeline_) { vkDestroyPipeline(device_, presentPipeline_, nullptr); presentPipeline_ = VK_NULL_HANDLE; }
        if (presentRenderPass_) { vkDestroyRenderPass(device_, presentRenderPass_, nullptr); presentRenderPass_ = VK_NULL_HANDLE; }
        if (swapchain_) { vkDestroySwapchainKHR(device_, swapchain_, nullptr); swapchain_ = VK_NULL_HANDLE; }
        swapchainExtent_ = {0, 0};
    }
    if (destroySurface && vkSurface_ != VK_NULL_HANDLE && instance_ != VK_NULL_HANDLE) {
        vkDestroySurfaceKHR(instance_, vkSurface_, nullptr);
        vkSurface_ = VK_NULL_HANDLE;
    }
}

// =============================================================================
// Self-Verifying 3-Tier Vulkan -> EGL -> MediaCodec Encoder Bridge
// =============================================================================

bool BistaVulkanEngine::runEncoderBridgeSelfTest(VkImage dstAhbImg) {
    // Fill cleanWorkImg_[0] with known solid RGB=(0.5, 0.75, 0.25), copy into dstAhbImg with
    // exact production barriers, then verify TOP / MID / BOT pixels via EGL glReadPixels!
    VkCommandBufferBeginInfo bi{};
    bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkResetCommandBuffer(cmdBuf_, 0);
    vkBeginCommandBuffer(cmdBuf_, &bi);

    recordImageBarrier(cmdBuf_, cleanWorkImg_[0],
                       VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                       0, VK_ACCESS_TRANSFER_WRITE_BIT,
                       VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
    VkClearColorValue testColor{{0.5f, 0.75f, 0.25f, 1.0f}};
    VkImageSubresourceRange rng{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    vkCmdClearColorImage(cmdBuf_, cleanWorkImg_[0], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &testColor, 1, &rng);
    recordImageBarrier(cmdBuf_, cleanWorkImg_[0],
                       VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                       VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                       VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);

    recordImageBarrier(cmdBuf_, dstAhbImg,
                       VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                       0, VK_ACCESS_TRANSFER_WRITE_BIT,
                       VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
    VkImageCopy cp{};
    cp.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    cp.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    cp.extent = {static_cast<uint32_t>(outW_), static_cast<uint32_t>(outH_), 1};
    vkCmdCopyImage(cmdBuf_, cleanWorkImg_[0], VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                   dstAhbImg, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &cp);

    if (hasQueueForeign_) {
        recordImageBarrier(cmdBuf_, dstAhbImg,
                           VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL,
                           VK_ACCESS_TRANSFER_WRITE_BIT, 0,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                           queueFamily_, VK_QUEUE_FAMILY_FOREIGN_EXT);
        cleanOutAhbReleasedToForeign_ = true;
    } else {
        recordImageBarrier(cmdBuf_, dstAhbImg,
                           VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL,
                           VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_MEMORY_READ_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
    }

    // Restore cleanWorkImg_[0] to SHADER_READ_ONLY_OPTIMAL for Frame 0 history binding
    recordImageBarrier(cmdBuf_, cleanWorkImg_[0],
                       VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                       VK_ACCESS_TRANSFER_READ_BIT, VK_ACCESS_SHADER_READ_BIT,
                       VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    vkEndCommandBuffer(cmdBuf_);

    vkResetFences(device_, 1, &fence_);
    VkSubmitInfo si{};
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &cmdBuf_;
    if (vkQueueSubmit(queue_, 1, &si, fence_) != VK_SUCCESS) return false;
    if (vkWaitForFences(device_, 1, &fence_, VK_TRUE, kFenceTimeoutNs) != VK_SUCCESS) return false;

    return presenter_.verifyCleanAhbReadback(0.5f, 0.75f, 0.25f);
}

bool BistaVulkanEngine::tryInitTier1LinearAhb() {
    destroyCleanBridgeOnThread();
    // Force LINEAR non-UBWC layout on Qualcomm Gralloc4 (CPU_WRITE_OFTEN + NO GPU_COLOR_OUTPUT!)
    AHardwareBuffer_Desc desc{};
    desc.width = static_cast<uint32_t>(outW_);
    desc.height = static_cast<uint32_t>(outH_);
    desc.layers = 1;
    desc.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
    desc.usage = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE |
                 AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN |
                 AHARDWAREBUFFER_USAGE_CPU_READ_RARELY;
    if (AHardwareBuffer_allocate(&desc, &cleanOutAhb_) != 0 || !cleanOutAhb_) {
        ENG_LOGI("Tier 1 Linear AHB allocate declined");
        return false;
    }

    VkAndroidHardwareBufferFormatPropertiesANDROID fmtProps{};
    fmtProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID;
    VkAndroidHardwareBufferPropertiesANDROID ahbProps{};
    ahbProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID;
    ahbProps.pNext = &fmtProps;
    if (pfnGetAhbProps_(device_, cleanOutAhb_, &ahbProps) != VK_SUCCESS) {
        destroyCleanBridgeOnThread();
        return false;
    }

    VkExternalMemoryImageCreateInfo extImg{};
    extImg.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
    extImg.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;

    VkImageCreateInfo ci{};
    ci.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    ci.pNext = &extImg;
    ci.imageType = VK_IMAGE_TYPE_2D;
    ci.format = (fmtProps.format != VK_FORMAT_UNDEFINED) ? fmtProps.format : VK_FORMAT_R8G8B8A8_UNORM;
    ci.extent = {static_cast<uint32_t>(outW_), static_cast<uint32_t>(outH_), 1};
    ci.mipLevels = 1;
    ci.arrayLayers = 1;
    ci.samples = VK_SAMPLE_COUNT_1_BIT;
    ci.tiling = VK_IMAGE_TILING_OPTIMAL;
    ci.usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    ci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    ci.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    if (vkCreateImage(device_, &ci, nullptr, &cleanOutAhbImg_) != VK_SUCCESS) {
        destroyCleanBridgeOnThread();
        return false;
    }

    VkImportAndroidHardwareBufferInfoANDROID importInfo{};
    importInfo.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
    importInfo.buffer = cleanOutAhb_;

    VkMemoryDedicatedAllocateInfo ded{};
    ded.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
    ded.pNext = &importInfo;
    ded.image = cleanOutAhbImg_;

    VkMemoryAllocateInfo ai{};
    ai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    ai.pNext = &ded;
    ai.allocationSize = ahbProps.allocationSize;
    ai.memoryTypeIndex = findMemType(ahbProps.memoryTypeBits, 0);
    if (ai.memoryTypeIndex == UINT32_MAX ||
        vkAllocateMemory(device_, &ai, nullptr, &cleanOutAhbMem_) != VK_SUCCESS ||
        vkBindImageMemory(device_, cleanOutAhbImg_, cleanOutAhbMem_, 0) != VK_SUCCESS) {
        destroyCleanBridgeOnThread();
        return false;
    }

    if (!presenter_.bindCleanAhb(cleanOutAhb_, outW_, outH_)) {
        destroyCleanBridgeOnThread();
        return false;
    }

    if (!runEncoderBridgeSelfTest(cleanOutAhbImg_)) {
        ENG_LOGE("Tier 1 Linear AHB FAILED 3-point EGL readback self-test; escalating to Tier 2!");
        destroyCleanBridgeOnThread();
        return false;
    }
    encoderTier_ = EncoderTransferTier::AHB_LINEAR_NON_UBWC;
    ENG_LOGI("Tier 1 Linear Non-UBWC AHB PASSED 3-point EGL readback self-test!");
    return true;
}

bool BistaVulkanEngine::tryInitTier2VulkanExportAhb() {
    destroyCleanBridgeOnThread();
    if (!pfnGetMemAhb_) return false;

    VkExternalMemoryImageCreateInfo extImg{};
    extImg.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
    extImg.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;

    VkImageCreateInfo ci{};
    ci.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    ci.pNext = &extImg;
    ci.imageType = VK_IMAGE_TYPE_2D;
    ci.format = VK_FORMAT_R8G8B8A8_UNORM;
    ci.extent = {static_cast<uint32_t>(outW_), static_cast<uint32_t>(outH_), 1};
    ci.mipLevels = 1;
    ci.arrayLayers = 1;
    ci.samples = VK_SAMPLE_COUNT_1_BIT;
    ci.tiling = VK_IMAGE_TILING_OPTIMAL;
    ci.usage = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    ci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    ci.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    if (vkCreateImage(device_, &ci, nullptr, &cleanOutAhbImg_) != VK_SUCCESS) {
        destroyCleanBridgeOnThread();
        return false;
    }

    VkMemoryRequirements mr{};
    vkGetImageMemoryRequirements(device_, cleanOutAhbImg_, &mr);
    uint32_t mt = findMemType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if (mt == UINT32_MAX) mt = findMemType(mr.memoryTypeBits, 0);

    VkExportMemoryAllocateInfo expInfo{};
    expInfo.sType = VK_STRUCTURE_TYPE_EXPORT_MEMORY_ALLOCATE_INFO;
    expInfo.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;

    VkMemoryDedicatedAllocateInfo ded{};
    ded.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
    ded.pNext = &expInfo;
    ded.image = cleanOutAhbImg_;

    VkMemoryAllocateInfo ai{};
    ai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    ai.pNext = &ded;
    ai.allocationSize = 0; // Per Vulkan AHB export spec, allocationSize must be 0 for dedicated image export!
    ai.memoryTypeIndex = mt;
    if (mt == UINT32_MAX ||
        vkAllocateMemory(device_, &ai, nullptr, &cleanOutAhbMem_) != VK_SUCCESS ||
        vkBindImageMemory(device_, cleanOutAhbImg_, cleanOutAhbMem_, 0) != VK_SUCCESS) {
        destroyCleanBridgeOnThread();
        return false;
    }

    VkMemoryGetAndroidHardwareBufferInfoANDROID getAhb{};
    getAhb.sType = VK_STRUCTURE_TYPE_MEMORY_GET_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
    getAhb.memory = cleanOutAhbMem_;
    if (pfnGetMemAhb_(device_, &getAhb, &cleanOutAhb_) != VK_SUCCESS || !cleanOutAhb_) {
        destroyCleanBridgeOnThread();
        return false;
    }

    if (!presenter_.bindCleanAhb(cleanOutAhb_, outW_, outH_)) {
        destroyCleanBridgeOnThread();
        return false;
    }

    if (!runEncoderBridgeSelfTest(cleanOutAhbImg_)) {
        ENG_LOGE("Tier 2 Vulkan-Export AHB FAILED 3-point EGL readback self-test; escalating to Tier 3!");
        destroyCleanBridgeOnThread();
        return false;
    }
    encoderTier_ = EncoderTransferTier::AHB_VULKAN_EXPORT;
    ENG_LOGI("Tier 2 Vulkan-Export AHB PASSED 3-point EGL readback self-test!");
    return true;
}

bool BistaVulkanEngine::tryInitTier3StagingBuffer() {
    destroyCleanBridgeOnThread();
    cleanStagingBytes_ = static_cast<size_t>(outW_) * static_cast<size_t>(outH_) * 4u;

    VkBufferCreateInfo ci{};
    ci.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
    ci.size = cleanStagingBytes_;
    ci.usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT;
    ci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    if (vkCreateBuffer(device_, &ci, nullptr, &cleanStagingBuf_) != VK_SUCCESS) return false;

    VkMemoryRequirements mr{};
    vkGetBufferMemoryRequirements(device_, cleanStagingBuf_, &mr);
    uint32_t mt = findMemType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    if (mt == UINT32_MAX) mt = findMemType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);
    if (mt == UINT32_MAX) return false;

    VkMemoryAllocateInfo ai{};
    ai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    ai.allocationSize = mr.size;
    ai.memoryTypeIndex = mt;
    if (vkAllocateMemory(device_, &ai, nullptr, &cleanStagingMem_) != VK_SUCCESS ||
        vkBindBufferMemory(device_, cleanStagingBuf_, cleanStagingMem_, 0) != VK_SUCCESS ||
        vkMapMemory(device_, cleanStagingMem_, 0, cleanStagingBytes_, 0, &cleanStagingMapped_) != VK_SUCCESS) {
        destroyCleanBridgeOnThread();
        return false;
    }

    presenter_.enableCpuTextureFallback(outW_, outH_);
    encoderTier_ = EncoderTransferTier::CPU_STAGING_TEX2D;
    ENG_LOGI("Tier 3 Staging->GL_TEXTURE_2D Encoder Bridge initialized cleanly!");
    return true;
}

bool BistaVulkanEngine::initCleanEncoderBridgeOnThread() {
    if (tryInitTier1LinearAhb()) return true;
    if (tryInitTier2VulkanExportAhb()) return true;
    return tryInitTier3StagingBuffer();
}

void BistaVulkanEngine::destroyCleanBridgeOnThread() {
    presenter_.releaseCleanAhb();
    if (device_ != VK_NULL_HANDLE) {
        if (cleanOutAhbImg_) { vkDestroyImage(device_, cleanOutAhbImg_, nullptr); cleanOutAhbImg_ = VK_NULL_HANDLE; }
        if (cleanOutAhbMem_) { vkFreeMemory(device_, cleanOutAhbMem_, nullptr); cleanOutAhbMem_ = VK_NULL_HANDLE; }
        if (cleanStagingBuf_) { vkDestroyBuffer(device_, cleanStagingBuf_, nullptr); cleanStagingBuf_ = VK_NULL_HANDLE; }
        if (cleanStagingMem_) { vkFreeMemory(device_, cleanStagingMem_, nullptr); cleanStagingMem_ = VK_NULL_HANDLE; }
    }
    if (cleanOutAhb_) {
        AHardwareBuffer_release(cleanOutAhb_);
        cleanOutAhb_ = nullptr;
    }
    cleanStagingMapped_ = nullptr;
    cleanStagingBytes_ = 0;
    cleanOutAhbReleasedToForeign_ = false;
    encoderTier_ = EncoderTransferTier::NONE;
}

// =============================================================================
// Camera YUV AHB Import & Pipeline Cache
// =============================================================================

BistaVulkanEngine::CachedYuvPipeline* BistaVulkanEngine::getOrCreateYuvPipeline(
    const VkAndroidHardwareBufferFormatPropertiesANDROID& fmtProps) {
    const uint64_t key = (fmtProps.format == VK_FORMAT_UNDEFINED)
        ? (fmtProps.externalFormat | (1ULL << 63))
        : static_cast<uint64_t>(fmtProps.format);

    auto it = yuvPipes_.find(key);
    if (it != yuvPipes_.end()) return it->second.get();

    auto pipe = std::make_unique<CachedYuvPipeline>();
    auto cleanupPartial = [&]() {
        if (pipe->descPool) vkDestroyDescriptorPool(device_, pipe->descPool, nullptr);
        if (pipe->pipeline) vkDestroyPipeline(device_, pipe->pipeline, nullptr);
        if (pipe->pipeLayout) vkDestroyPipelineLayout(device_, pipe->pipeLayout, nullptr);
        if (pipe->descLayout) vkDestroyDescriptorSetLayout(device_, pipe->descLayout, nullptr);
        if (pipe->immutableSampler) vkDestroySampler(device_, pipe->immutableSampler, nullptr);
        if (pipe->ycbcrConv) vkDestroySamplerYcbcrConversion(device_, pipe->ycbcrConv, nullptr);
    };

    const bool useExternalFmt = (fmtProps.format == VK_FORMAT_UNDEFINED);
    const bool linearOk = (fmtProps.formatFeatures & VK_FORMAT_FEATURE_SAMPLED_IMAGE_YCBCR_CONVERSION_LINEAR_FILTER_BIT) != 0;
    const VkFilter filter = linearOk ? VK_FILTER_LINEAR : VK_FILTER_NEAREST;

    VkExternalFormatANDROID extFmt{};
    extFmt.sType = VK_STRUCTURE_TYPE_EXTERNAL_FORMAT_ANDROID;
    extFmt.externalFormat = useExternalFmt ? fmtProps.externalFormat : 0;

    if (useExternalFmt) {
        VkSamplerYcbcrConversionCreateInfo convCi{};
        convCi.sType = VK_STRUCTURE_TYPE_SAMPLER_YCBCR_CONVERSION_CREATE_INFO;
        convCi.pNext = &extFmt;
        convCi.format = VK_FORMAT_UNDEFINED;
        convCi.ycbcrModel = fmtProps.suggestedYcbcrModel;
        convCi.ycbcrRange = fmtProps.suggestedYcbcrRange;
        convCi.components = fmtProps.samplerYcbcrConversionComponents;
        convCi.xChromaOffset = fmtProps.suggestedXChromaOffset;
        convCi.yChromaOffset = fmtProps.suggestedYChromaOffset;
        convCi.chromaFilter = filter;
        convCi.forceExplicitReconstruction = VK_FALSE;
        if (vkCreateSamplerYcbcrConversion(device_, &convCi, nullptr, &pipe->ycbcrConv) != VK_SUCCESS) {
            ENG_LOGE("vkCreateSamplerYcbcrConversion failed for extFmt=%llu",
                     static_cast<unsigned long long>(fmtProps.externalFormat));
            return nullptr;
        }
    }

    VkSamplerYcbcrConversionInfo convInfo{};
    convInfo.sType = VK_STRUCTURE_TYPE_SAMPLER_YCBCR_CONVERSION_INFO;
    convInfo.conversion = pipe->ycbcrConv;

    VkSamplerCreateInfo sCi{};
    sCi.sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO;
    sCi.pNext = useExternalFmt ? &convInfo : nullptr;
    sCi.magFilter = filter;
    sCi.minFilter = filter;
    sCi.mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST;
    sCi.addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    sCi.addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    sCi.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    if (vkCreateSampler(device_, &sCi, nullptr, &pipe->immutableSampler) != VK_SUCCESS) {
        cleanupPartial();
        return nullptr;
    }

    VkDescriptorSetLayoutBinding bindings[6]{};
    bindings[0] = {0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, &pipe->immutableSampler};
    bindings[1] = {1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
    bindings[2] = {2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
    bindings[3] = {3, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
    bindings[4] = {4, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
    bindings[5] = {5, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};

    VkDescriptorSetLayoutCreateInfo dslCi{};
    dslCi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
    dslCi.bindingCount = 6;
    dslCi.pBindings = bindings;
    if (vkCreateDescriptorSetLayout(device_, &dslCi, nullptr, &pipe->descLayout) != VK_SUCCESS) {
        cleanupPartial();
        return nullptr;
    }

    VkPushConstantRange pcr{VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(IspPushConstants)};
    VkPipelineLayoutCreateInfo plCi{};
    plCi.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
    plCi.setLayoutCount = 1;
    plCi.pSetLayouts = &pipe->descLayout;
    plCi.pushConstantRangeCount = 1;
    plCi.pPushConstantRanges = &pcr;
    if (vkCreatePipelineLayout(device_, &plCi, nullptr, &pipe->pipeLayout) != VK_SUCCESS) {
        cleanupPartial();
        return nullptr;
    }

    VkComputePipelineCreateInfo cpCi{};
    cpCi.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO;
    cpCi.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    cpCi.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
    cpCi.stage.module = yuvShaderMod_;
    cpCi.stage.pName = "main";
    cpCi.layout = pipe->pipeLayout;
    if (vkCreateComputePipelines(device_, VK_NULL_HANDLE, 1, &cpCi, nullptr, &pipe->pipeline) != VK_SUCCESS) {
        cleanupPartial();
        return nullptr;
    }

    VkDescriptorPoolSize poolSizes[] = {
        {VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 64},
        {VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 64},
        {VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 32},
        {VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 32}
    };
    VkDescriptorPoolCreateInfo dpCi{};
    dpCi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
    dpCi.flags = VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT;
    dpCi.maxSets = 32;
    dpCi.poolSizeCount = 4;
    dpCi.pPoolSizes = poolSizes;
    if (vkCreateDescriptorPool(device_, &dpCi, nullptr, &pipe->descPool) != VK_SUCCESS) {
        cleanupPartial();
        return nullptr;
    }

    ENG_LOGI("Created zero-copy YUV Vulkan pipeline (extFmt=%llu, vkFmt=%d, linear=%d)",
             static_cast<unsigned long long>(fmtProps.externalFormat),
             static_cast<int>(fmtProps.format), linearOk ? 1 : 0);

    auto* rawPtr = pipe.get();
    yuvPipes_[key] = std::move(pipe);
    return rawPtr;
}

BistaVulkanEngine::CachedCameraAhb* BistaVulkanEngine::getOrImportCameraAhb(
    AHardwareBuffer* ahb,
    int32_t width,
    int32_t height,
    const VkAndroidHardwareBufferPropertiesANDROID& ahbProps,
    const VkAndroidHardwareBufferFormatPropertiesANDROID& fmtProps,
    CachedYuvPipeline* pipe) {

    uint64_t ahbId = 0;
    if (AHardwareBuffer_getId(ahb, &ahbId) != 0 || ahbId == 0) {
        ahbId = reinterpret_cast<uint64_t>(ahb);
    }

    auto it = cameraAhbCache_.find(ahbId);
    if (it != cameraAhbCache_.end()) {
        if (it->second->width == width && it->second->height == height &&
            it->second->externalFormat == fmtProps.externalFormat &&
            it->second->vkFormat == fmtProps.format) {
            it->second->lastUsedFrame = frameCounter_;
            return it->second.get();
        }
        evictAllCameraAhbs();
    }

    if (cameraAhbCache_.size() >= 14) {
        evictAllCameraAhbs();
    }

    auto entry = std::make_unique<CachedCameraAhb>();
    entry->ahbId = ahbId;
    entry->externalFormat = fmtProps.externalFormat;
    entry->vkFormat = fmtProps.format;
    entry->width = width;
    entry->height = height;
    entry->lastUsedFrame = frameCounter_;

    const bool useExtFmt = (fmtProps.format == VK_FORMAT_UNDEFINED);
    VkExternalFormatANDROID extFmt{};
    extFmt.sType = VK_STRUCTURE_TYPE_EXTERNAL_FORMAT_ANDROID;
    extFmt.externalFormat = useExtFmt ? fmtProps.externalFormat : 0;

    VkExternalMemoryImageCreateInfo extImg{};
    extImg.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
    extImg.pNext = useExtFmt ? &extFmt : nullptr;
    extImg.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;

    VkImageCreateInfo imgCi{};
    imgCi.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    imgCi.pNext = &extImg;
    imgCi.imageType = VK_IMAGE_TYPE_2D;
    imgCi.format = fmtProps.format;
    imgCi.extent = {static_cast<uint32_t>(width), static_cast<uint32_t>(height), 1};
    imgCi.mipLevels = 1;
    imgCi.arrayLayers = 1;
    imgCi.samples = VK_SAMPLE_COUNT_1_BIT;
    imgCi.tiling = VK_IMAGE_TILING_OPTIMAL;
    imgCi.usage = VK_IMAGE_USAGE_SAMPLED_BIT;
    imgCi.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    imgCi.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;

    if (vkCreateImage(device_, &imgCi, nullptr, &entry->image) != VK_SUCCESS) {
        ENG_LOGE("Failed to create zero-copy camera VkImage");
        return nullptr;
    }

    VkImportAndroidHardwareBufferInfoANDROID importInfo{};
    importInfo.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
    importInfo.buffer = ahb;

    VkMemoryDedicatedAllocateInfo ded{};
    ded.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
    ded.pNext = &importInfo;
    ded.image = entry->image;

    VkMemoryAllocateInfo alloc{};
    alloc.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    alloc.pNext = &ded;
    alloc.allocationSize = ahbProps.allocationSize;
    alloc.memoryTypeIndex = findMemType(ahbProps.memoryTypeBits, 0);
    if (alloc.memoryTypeIndex == UINT32_MAX ||
        vkAllocateMemory(device_, &alloc, nullptr, &entry->memory) != VK_SUCCESS ||
        vkBindImageMemory(device_, entry->image, entry->memory, 0) != VK_SUCCESS) {
        if (entry->memory) vkFreeMemory(device_, entry->memory, nullptr);
        vkDestroyImage(device_, entry->image, nullptr);
        return nullptr;
    }

    VkSamplerYcbcrConversionInfo convInfo{};
    convInfo.sType = VK_STRUCTURE_TYPE_SAMPLER_YCBCR_CONVERSION_INFO;
    convInfo.conversion = pipe->ycbcrConv;

    VkImageViewCreateInfo viewCi{};
    viewCi.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
    viewCi.pNext = useExtFmt ? &convInfo : nullptr;
    viewCi.image = entry->image;
    viewCi.viewType = VK_IMAGE_VIEW_TYPE_2D;
    viewCi.format = fmtProps.format;
    viewCi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    if (vkCreateImageView(device_, &viewCi, nullptr, &entry->view) != VK_SUCCESS) {
        vkFreeMemory(device_, entry->memory, nullptr);
        vkDestroyImage(device_, entry->image, nullptr);
        return nullptr;
    }

    VkDescriptorSetAllocateInfo dsAi{};
    dsAi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsAi.descriptorPool = pipe->descPool;
    dsAi.descriptorSetCount = 1;
    dsAi.pSetLayouts = &pipe->descLayout;
    if (vkAllocateDescriptorSets(device_, &dsAi, &entry->descSet) != VK_SUCCESS) {
        vkDestroyImageView(device_, entry->view, nullptr);
        vkFreeMemory(device_, entry->memory, nullptr);
        vkDestroyImage(device_, entry->image, nullptr);
        return nullptr;
    }

    AHardwareBuffer_acquire(ahb);
    entry->ahb = ahb;

    auto* rawPtr = entry.get();
    cameraAhbCache_[ahbId] = std::move(entry);
    return rawPtr;
}

void BistaVulkanEngine::updateYuvDescriptorSet(CachedCameraAhb* entry, uint32_t ping) {
    VkDescriptorImageInfo camIi{VK_NULL_HANDLE, entry->view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
    VkDescriptorImageInfo histIi{linearSampler_, cleanWorkView_[1 - ping], VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
    VkDescriptorImageInfo cleanIi{VK_NULL_HANDLE, cleanWorkView_[ping], VK_IMAGE_LAYOUT_GENERAL};
    VkDescriptorImageInfo prevIi{VK_NULL_HANDLE, previewWorkView_, VK_IMAGE_LAYOUT_GENERAL};
    VkDescriptorBufferInfo scopeBi{scopeBuf_, 0, kScopeBytes};
    VkDescriptorBufferInfo uboBi{uboBuf_, 0, sizeof(UnifiedIspUbo)};

    VkWriteDescriptorSet writes[6]{};
    writes[0] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, entry->descSet, 0, 0, 1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, &camIi, nullptr, nullptr};
    writes[1] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, entry->descSet, 1, 0, 1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, &histIi, nullptr, nullptr};
    writes[2] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, entry->descSet, 2, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, &cleanIi, nullptr, nullptr};
    writes[3] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, entry->descSet, 3, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, &prevIi, nullptr, nullptr};
    writes[4] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, entry->descSet, 4, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, nullptr, &scopeBi, nullptr};
    writes[5] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, entry->descSet, 5, 0, 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, nullptr, &uboBi, nullptr};
    vkUpdateDescriptorSets(device_, 6, writes, 0, nullptr);
}

void BistaVulkanEngine::evictAllCameraAhbs() {
    if (device_ == VK_NULL_HANDLE) return;
    vkDeviceWaitIdle(device_);
    for (auto& kv : cameraAhbCache_) {
        auto& e = kv.second;
        if (e->view) vkDestroyImageView(device_, e->view, nullptr);
        if (e->image) vkDestroyImage(device_, e->image, nullptr);
        if (e->memory) vkFreeMemory(device_, e->memory, nullptr);
        if (e->ahb) AHardwareBuffer_release(e->ahb);
    }
    cameraAhbCache_.clear();
    for (auto& kv : yuvPipes_) {
        if (kv.second->descPool) {
            vkResetDescriptorPool(device_, kv.second->descPool, 0);
        }
    }
}

// =============================================================================
// Per-Frame Helpers: Clean Encoder Copy & Pure Vulkan Swapchain Present
// =============================================================================

void BistaVulkanEngine::recordCleanEncoderCopy(VkCommandBuffer cmd, VkImage srcCleanImg) {
    if (!presenter_.hasEncoderSurface()) return;

    if (encoderTier_ == EncoderTransferTier::CPU_STAGING_TEX2D) {
        if (cleanStagingBuf_ == VK_NULL_HANDLE) return;
        VkBufferImageCopy bic{};
        bic.bufferOffset = 0;
        bic.bufferRowLength = 0;
        bic.bufferImageHeight = 0;
        bic.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        bic.imageExtent = {static_cast<uint32_t>(outW_), static_cast<uint32_t>(outH_), 1};
        vkCmdCopyImageToBuffer(cmd, srcCleanImg, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                               cleanStagingBuf_, 1, &bic);
        VkBufferMemoryBarrier bmb{};
        bmb.sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER;
        bmb.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        bmb.dstAccessMask = VK_ACCESS_HOST_READ_BIT;
        bmb.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        bmb.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        bmb.buffer = cleanStagingBuf_;
        bmb.offset = 0;
        bmb.size = cleanStagingBytes_;
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT,
                             0, 0, nullptr, 1, &bmb, 0, nullptr);
        return;
    }

    if (cleanOutAhbImg_ == VK_NULL_HANDLE) return;

    // Acquire ownership from FOREIGN queue if previously released to EGL
    if (hasQueueForeign_ && cleanOutAhbReleasedToForeign_) {
        recordImageBarrier(cmd, cleanOutAhbImg_,
                           VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                           0, VK_ACCESS_TRANSFER_WRITE_BIT,
                           VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                           VK_QUEUE_FAMILY_FOREIGN_EXT, queueFamily_);
        cleanOutAhbReleasedToForeign_ = false;
    } else {
        recordImageBarrier(cmd, cleanOutAhbImg_,
                           VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                           0, VK_ACCESS_TRANSFER_WRITE_BIT,
                           VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
    }

    VkImageCopy cp{};
    cp.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    cp.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    cp.extent = {static_cast<uint32_t>(outW_), static_cast<uint32_t>(outH_), 1};
    vkCmdCopyImage(cmd, srcCleanImg, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                   cleanOutAhbImg_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &cp);

    // Release ownership cleanly to VK_QUEUE_FAMILY_FOREIGN_EXT so Adreno flushes caches to EGL!
    if (hasQueueForeign_) {
        recordImageBarrier(cmd, cleanOutAhbImg_,
                           VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL,
                           VK_ACCESS_TRANSFER_WRITE_BIT, 0,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                           queueFamily_, VK_QUEUE_FAMILY_FOREIGN_EXT);
        cleanOutAhbReleasedToForeign_ = true;
    } else {
        recordImageBarrier(cmd, cleanOutAhbImg_,
                           VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL,
                           VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_MEMORY_READ_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
    }
}

void BistaVulkanEngine::recordPreviewPresentPass(VkCommandBuffer cmd, uint32_t swapIdx) {
    recordImageBarrier(cmd, previewWorkImg_,
                       VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                       VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT,
                       VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT);

    VkClearValue clearVal{};
    clearVal.color = {{0.0f, 0.0f, 0.0f, 1.0f}};

    VkRenderPassBeginInfo rpBi{};
    rpBi.sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO;
    rpBi.renderPass = presentRenderPass_;
    rpBi.framebuffer = swapchainFramebuffers_[swapIdx];
    rpBi.renderArea.offset = {0, 0};
    rpBi.renderArea.extent = swapchainExtent_;
    rpBi.clearValueCount = 1;
    rpBi.pClearValues = &clearVal;

    vkCmdBeginRenderPass(cmd, &rpBi, VK_SUBPASS_CONTENTS_INLINE);
    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, presentPipeline_);

    VkViewport vp{};
    vp.x = 0.0f;
    vp.y = 0.0f;
    vp.width = static_cast<float>(swapchainExtent_.width);
    vp.height = static_cast<float>(swapchainExtent_.height);
    vp.minDepth = 0.0f;
    vp.maxDepth = 1.0f;
    vkCmdSetViewport(cmd, 0, 1, &vp);

    VkRect2D scissor{{0, 0}, swapchainExtent_};
    vkCmdSetScissor(cmd, 0, 1, &scissor);

    int32_t rotMode = 0;
    if (previewRotDeg_ == 90) rotMode = 1;
    else if (previewRotDeg_ == 180) rotMode = 2;
    else if (previewRotDeg_ == 270) rotMode = 3;

    float effSrcW = (rotMode == 1 || rotMode == 3) ? static_cast<float>(previewH_) : static_cast<float>(previewW_);
    float effSrcH = (rotMode == 1 || rotMode == 3) ? static_cast<float>(previewW_) : static_cast<float>(previewH_);
    float srcAspect = effSrcW / std::max(1.0f, effSrcH);
    float dstAspect = static_cast<float>(swapchainExtent_.width) / std::max(1.0f, static_cast<float>(swapchainExtent_.height));

    float sx = 1.0f, sy = 1.0f;
    if (srcAspect > dstAspect) {
        sy = dstAspect / srcAspect;
    } else {
        sx = srcAspect / dstAspect;
    }

    PresentPushConstants ppc{sx, sy, rotMode, previewMirrorH_ ? 1 : 0};
    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, presentPipeLayout_, 0, 1, &presentDescSet_, 0, nullptr);
    vkCmdPushConstants(cmd, presentPipeLayout_, VK_SHADER_STAGE_VERTEX_BIT, 0, sizeof(ppc), &ppc);
    vkCmdDraw(cmd, 4, 1, 0, 0);
    vkCmdEndRenderPass(cmd);
}

void BistaVulkanEngine::submitAndPresentFrame(
    bool hasSwapImg, uint32_t swapIdx, int64_t tsNs,
    FrameTelemetryOut& tel, std::chrono::steady_clock::time_point workStart) {

    vkResetFences(device_, 1, &fence_);
    VkPipelineStageFlags waitStage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    VkSubmitInfo si{};
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &cmdBuf_;
    VkSemaphore renderSem = (hasSwapImg && swapIdx < renderDoneSems_.size())
        ? renderDoneSems_[swapIdx]
        : VK_NULL_HANDLE;
    if (hasSwapImg && renderSem != VK_NULL_HANDLE) {
        si.waitSemaphoreCount = 1;
        si.pWaitSemaphores = &imgAvailSem_;
        si.pWaitDstStageMask = &waitStage;
        si.signalSemaphoreCount = 1;
        si.pSignalSemaphores = &renderSem;
    }

    auto gpuSubmitStart = std::chrono::steady_clock::now();
    VkResult subRes = vkQueueSubmit(queue_, 1, &si, fence_);
    if (subRes == VK_SUCCESS) {
        if (hasSwapImg && renderSem != VK_NULL_HANDLE && swapchain_ != VK_NULL_HANDLE) {
            VkPresentInfoKHR pi{};
            pi.sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR;
            pi.waitSemaphoreCount = 1;
            pi.pWaitSemaphores = &renderSem;
            pi.swapchainCount = 1;
            pi.pSwapchains = &swapchain_;
            pi.pImageIndices = &swapIdx;
            VkResult pr = vkQueuePresentKHR(queue_, &pi);
            if (pr == VK_ERROR_OUT_OF_DATE_KHR || pr == VK_SUBOPTIMAL_KHR) {
                vkWaitForFences(device_, 1, &fence_, VK_TRUE, kFenceTimeoutNs);
                recreateSwapchainOnThread();
            }
        }
        VkResult waitRes = vkWaitForFences(device_, 1, &fence_, VK_TRUE, kFenceTimeoutNs);
        if (waitRes != VK_SUCCESS) {
            ENG_LOGE("vkWaitForFences timeout/error: %d", waitRes);
        }
    } else {
        ENG_LOGE("vkQueueSubmit failed: %d", subRes);
    }

    // Read GPU hardware timestamps (with safe wall-clock fallback)
    bool gotGpuTs = false;
    if (tsQueryPool_ && devProps_.limits.timestampPeriod > 0.0f) {
        uint64_t ts[2] = {0, 0};
        if (vkGetQueryPoolResults(device_, tsQueryPool_, 0, 2, sizeof(ts), ts, sizeof(uint64_t),
                                  VK_QUERY_RESULT_64_BIT) == VK_SUCCESS && ts[1] > ts[0]) {
            double ms = static_cast<double>(ts[1] - ts[0]) * devProps_.limits.timestampPeriod / 1e6;
            if (std::isfinite(ms) && ms > 0.0 && ms < 500.0) {
                tel.gpuMs = static_cast<float>(ms);
                gotGpuTs = true;
            }
        }
    }
    if (!gotGpuTs) {
        auto gpuUs = std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now() - gpuSubmitStart).count();
        tel.gpuMs = static_cast<float>(gpuUs) / 1000.0f;
    }

    // Copy GPU Luma Waveform scope & stats
    {
        std::lock_guard<std::mutex> lock(scopeMu_);
        for (int i = 0; i < 2048; ++i) {
            latestWaveform_[i] = static_cast<int32_t>(scopeMapped_[i]);
        }
        hasWaveform_ = true;
    }
    uint32_t sampleCount = scopeMapped_[2048 + 1];
    if (sampleCount > 0) {
        tel.avgLuma = std::clamp(
            static_cast<float>(scopeMapped_[2048 + 0]) / (255.0f * static_cast<float>(sampleCount)),
            0.0f, 1.0f);
        tel.clippedPct = std::clamp(
            100.0f * static_cast<float>(scopeMapped_[2048 + 2]) / static_cast<float>(sampleCount),
            0.0f, 100.0f);
    }

    // Present Clean Encoder frame via self-verified EGL bridge with exact hardware PTS!
    if (presenter_.hasEncoderSurface()) {
        if (encoderTier_ == EncoderTransferTier::CPU_STAGING_TEX2D && cleanStagingMapped_) {
            presenter_.uploadFallbackRgbaPixels(cleanStagingMapped_, outW_, outH_);
        }
        presenter_.presentEncoder(tsNs);
    }

    historyPrimed_ = true;
    ping_ ^= 1u;
    frameCounter_++;

    if (adpfSession_) {
        auto workNs = std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now() - workStart).count();
        APerformanceHint_reportActualWorkDuration(adpfSession_, workNs);
    }
}

// =============================================================================
// Public Frame Processing Entry Points
// =============================================================================

FrameTelemetryOut BistaVulkanEngine::processYuvHardwareBuffer(
    AHardwareBuffer* ahb, int64_t timestampNs, int64_t rollingShutterSkewNs, int64_t exposureNs) {
    FrameTelemetryOut out{};
    if (!ahb) return out;
    AHardwareBuffer_acquire(ahb);
    runOnGpuThreadSync([&]() {
        if (initialized_) {
            out = processYuvOnThread(ahb, timestampNs, rollingShutterSkewNs, exposureNs);
        }
        AHardwareBuffer_release(ahb);
    });
    return out;
}

FrameTelemetryOut BistaVulkanEngine::processRaw16Buffer(
    const uint8_t* rawData, size_t rawBytes, int32_t rowStrideBytes,
    int32_t rawWidth, int32_t rawHeight,
    int64_t timestampNs, int64_t rollingShutterSkewNs, int64_t exposureNs) {
    FrameTelemetryOut out{};
    if (!rawData || rawBytes == 0) return out;
    runOnGpuThreadSync([&]() {
        if (initialized_) {
            out = processRaw16OnThread(rawData, rawBytes, rowStrideBytes, rawWidth, rawHeight,
                                       timestampNs, rollingShutterSkewNs, exposureNs);
        }
    });
    return out;
}

FrameTelemetryOut BistaVulkanEngine::processYuvOnThread(
    AHardwareBuffer* ahb, int64_t tsNs, int64_t skewNs, int64_t expNs) {
    FrameTelemetryOut tel{};
    auto workStart = std::chrono::steady_clock::now();
    const bool trace = (frameCounter_ < 2);
    if (trace) writeBreadcrumb("10:yuv_describe");

    if (resetHistoryRequested_.exchange(false)) {
        historyPrimed_ = false;
    }

    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(ahb, &desc);
    const int32_t inW = static_cast<int32_t>(desc.width);
    const int32_t inH = static_cast<int32_t>(desc.height);
    if (inW <= 0 || inH <= 0) return tel;

    VkAndroidHardwareBufferFormatPropertiesANDROID fmtProps{};
    fmtProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID;
    VkAndroidHardwareBufferPropertiesANDROID ahbProps{};
    ahbProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID;
    ahbProps.pNext = &fmtProps;
    if (pfnGetAhbProps_(device_, ahb, &ahbProps) != VK_SUCCESS) return tel;

    CachedYuvPipeline* pipe = getOrCreateYuvPipeline(fmtProps);
    if (!pipe) return tel;

    CachedCameraAhb* camEntry = getOrImportCameraAhb(ahb, inW, inH, ahbProps, fmtProps, pipe);
    if (!camEntry) return tel;

    EngineIspParams p;
    {
        std::lock_guard<std::mutex> lock(paramMu_);
        p = params_;
    }

    GimbalFrameResult gRes = gimbal_.computeFrameStrips(
        tsNs, skewNs, expNs, p.gimbalMode, p.isFrontCamera, p.sensorOrientationDeg);
    tel.horizonRollDeg = gRes.horizonRollDeg;
    tel.gyroHz = gRes.measuredGyroHz;
    tel.cropScale = gRes.cropScale;

    auto* ubo = static_cast<UnifiedIspUbo*>(uboMapped_);
    std::memcpy(ubo->stripRows, gRes.stripRows, sizeof(gRes.stripRows));

    updateYuvDescriptorSet(camEntry, ping_);

    IspPushConstants pc{};
    pc.outWidth = static_cast<uint32_t>(outW_);
    pc.outHeight = static_cast<uint32_t>(outH_);
    pc.inWidth = static_cast<uint32_t>(inW);
    pc.inHeight = static_cast<uint32_t>(inH);
    pc.zoomFactor = std::clamp(finiteOr(p.zoomFactor, 1.0f), 1.0f, 4.0f);
    pc.cropScale = std::clamp(finiteOr(gRes.cropScale, 1.0f), 1.0f, 2.0f);
    pc.focalNorm = std::clamp(finiteOr(p.focalNorm, 0.85f), 0.35f, 2.5f);
    float autoTaa = (inW < outW_ || p.zoomFactor > 1.2f) ? 0.35f : 0.0f;
    pc.taaWeight = historyPrimed_ ? std::clamp(std::max(p.taaWeight, autoTaa), 0.0f, 0.65f) : 0.0f;
    pc.colorMode = static_cast<uint32_t>(std::clamp(p.colorMode, 0, 2));
    pc.flags = (p.previewLutOn ? 1u : 0u) | (p.peakingOn ? 2u : 0u) | (p.zebraOn ? 4u : 0u) | (p.inputIsHlg ? 8u : 0u);
    pc.peakingStrength = std::clamp(finiteOr(p.peakingStrength, 0.55f), 0.0f, 1.0f);
    pc.zebraThreshold = std::clamp(finiteOr(p.zebraThreshold, 0.94f), 0.80f, 0.99f);
    pc.evGain = std::pow(2.0f, std::clamp(finiteOr(p.evComp, 0.0f), -3.0f, 3.0f));
    pc.wbTemp = std::clamp(finiteOr(p.wbTemp, 0.0f), -1.0f, 1.0f);
    pc.wbTint = std::clamp(finiteOr(p.wbTint, 0.0f), -1.0f, 1.0f);
    pc.frameIndex = static_cast<uint32_t>(frameCounter_);

    // Acquire next Vulkan Viewfinder Swapchain image if Preview surface is attached
    bool hasSwapImg = false;
    uint32_t swapIdx = 0;
    if (previewWindow_ && swapchain_ != VK_NULL_HANDLE) {
        int32_t curW = ANativeWindow_getWidth(previewWindow_);
        int32_t curH = ANativeWindow_getHeight(previewWindow_);
        if (curW > 0 && curH > 0 &&
            (static_cast<uint32_t>(curW) != swapchainExtent_.width ||
             static_cast<uint32_t>(curH) != swapchainExtent_.height)) {
            recreateSwapchainOnThread();
        }
        if (swapchain_ != VK_NULL_HANDLE) {
            VkResult acq = vkAcquireNextImageKHR(device_, swapchain_, 100000000ULL, imgAvailSem_, VK_NULL_HANDLE, &swapIdx);
            if (acq == VK_ERROR_OUT_OF_DATE_KHR) {
                if (recreateSwapchainOnThread()) {
                    acq = vkAcquireNextImageKHR(device_, swapchain_, 100000000ULL, imgAvailSem_, VK_NULL_HANDLE, &swapIdx);
                }
            }
            if (acq == VK_SUCCESS || acq == VK_SUBOPTIMAL_KHR) {
                hasSwapImg = true;
            }
        }
    }

    if (trace) writeBreadcrumb("15:yuv_record_cmd");
    vkResetCommandBuffer(cmdBuf_, 0);
    VkCommandBufferBeginInfo bi{};
    bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkBeginCommandBuffer(cmdBuf_, &bi);

    if (tsQueryPool_) {
        vkCmdResetQueryPool(cmdBuf_, tsQueryPool_, 0, 2);
        vkCmdWriteTimestamp(cmdBuf_, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, tsQueryPool_, 0);
    }

    vkCmdFillBuffer(cmdBuf_, scopeBuf_, 0, kScopeBytes, 0);
    VkBufferMemoryBarrier scopeZeroBar{};
    scopeZeroBar.sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER;
    scopeZeroBar.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    scopeZeroBar.dstAccessMask = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT;
    scopeZeroBar.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    scopeZeroBar.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    scopeZeroBar.buffer = scopeBuf_;
    scopeZeroBar.offset = 0;
    scopeZeroBar.size = kScopeBytes;
    vkCmdPipelineBarrier(cmdBuf_, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                         0, 0, nullptr, 1, &scopeZeroBar, 0, nullptr);

    // Acquire incoming Camera2 AHB cleanly from FOREIGN queue
    if (hasQueueForeign_) {
        recordImageBarrier(cmdBuf_, camEntry->image,
                           VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                           0, VK_ACCESS_SHADER_READ_BIT,
                           VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                           VK_QUEUE_FAMILY_FOREIGN_EXT, queueFamily_);
    } else {
        recordImageBarrier(cmdBuf_, camEntry->image,
                           VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                           0, VK_ACCESS_SHADER_READ_BIT,
                           VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    }

    recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                       VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
                       0, VK_ACCESS_SHADER_WRITE_BIT,
                       VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    recordImageBarrier(cmdBuf_, previewWorkImg_,
                       VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
                       0, VK_ACCESS_SHADER_WRITE_BIT,
                       VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);

    vkCmdBindPipeline(cmdBuf_, VK_PIPELINE_BIND_POINT_COMPUTE, pipe->pipeline);
    vkCmdBindDescriptorSets(cmdBuf_, VK_PIPELINE_BIND_POINT_COMPUTE, pipe->pipeLayout, 0, 1, &camEntry->descSet, 0, nullptr);
    vkCmdPushConstants(cmdBuf_, pipe->pipeLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(pc), &pc);
    vkCmdDispatch(cmdBuf_, (static_cast<uint32_t>(outW_) + 15u) / 16u, (static_cast<uint32_t>(outH_) + 15u) / 16u, 1);

    // Copy cleanWorkImg_[ping_] to self-verified Encoder Bridge if recording/pre-recording
    if (presenter_.hasEncoderSurface()) {
        recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                           VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                           VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                           VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        recordCleanEncoderCopy(cmdBuf_, cleanWorkImg_[ping_]);
        recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                           VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                           VK_ACCESS_TRANSFER_READ_BIT, VK_ACCESS_SHADER_READ_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    } else {
        recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                           VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                           VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT,
                           VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    }

    // Pure Vulkan Swapchain Graphics Pass for Viewfinder (ZERO AHB / ZERO EGL / ZERO UBWC hazard!)
    if (hasSwapImg) {
        recordPreviewPresentPass(cmdBuf_, swapIdx);
    }

    if (tsQueryPool_) {
        vkCmdWriteTimestamp(cmdBuf_, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, tsQueryPool_, 1);
    }
    vkEndCommandBuffer(cmdBuf_);

    if (trace) writeBreadcrumb("16:submit_present");
    submitAndPresentFrame(hasSwapImg, swapIdx, tsNs, tel, workStart);
    if (trace) writeBreadcrumb("18:frame_ok");

    return tel;
}

FrameTelemetryOut BistaVulkanEngine::processRaw16OnThread(
    const uint8_t* rawData, size_t rawBytes, int32_t rowStrideBytes,
    int32_t rawW, int32_t rawH, int64_t tsNs, int64_t skewNs, int64_t expNs) {
    FrameTelemetryOut tel{};
    auto workStart = std::chrono::steady_clock::now();
    const bool trace = (frameCounter_ < 2);

    if (resetHistoryRequested_.exchange(false)) {
        historyPrimed_ = false;
    }

    if (rawW <= 0 || rawH <= 0 || rawBytes == 0) return tel;
    if (!ensureRawStagingCapacityOnThread(rawBytes)) return tel;

    std::memcpy(rawStagingMapped_, rawData, rawBytes);

    EngineIspParams p;
    {
        std::lock_guard<std::mutex> lock(paramMu_);
        p = params_;
    }

    GimbalFrameResult gRes = gimbal_.computeFrameStrips(
        tsNs, skewNs, expNs, p.gimbalMode, p.isFrontCamera, p.sensorOrientationDeg);
    tel.horizonRollDeg = gRes.horizonRollDeg;
    tel.gyroHz = gRes.measuredGyroHz;
    tel.cropScale = gRes.cropScale;

    auto* ubo = static_cast<UnifiedIspUbo*>(uboMapped_);
    std::memcpy(ubo->stripRows, gRes.stripRows, sizeof(gRes.stripRows));
    ubo->ccmRow0[0] = finiteOr(p.ccm[0], 1.52f); ubo->ccmRow0[1] = finiteOr(p.ccm[1], -0.38f); ubo->ccmRow0[2] = finiteOr(p.ccm[2], -0.14f); ubo->ccmRow0[3] = 0.0f;
    ubo->ccmRow1[0] = finiteOr(p.ccm[3], -0.18f); ubo->ccmRow1[1] = finiteOr(p.ccm[4], 1.34f); ubo->ccmRow1[2] = finiteOr(p.ccm[5], -0.16f); ubo->ccmRow1[3] = 0.0f;
    ubo->ccmRow2[0] = finiteOr(p.ccm[6], 0.02f); ubo->ccmRow2[1] = finiteOr(p.ccm[7], -0.30f); ubo->ccmRow2[2] = finiteOr(p.ccm[8], 1.28f); ubo->ccmRow2[3] = 0.0f;
    ubo->wbAndBlack[0] = std::clamp(finiteOr(p.wbGainR, 1.85f), 0.25f, 8.0f);
    ubo->wbAndBlack[1] = std::clamp(finiteOr(p.wbGainG, 1.00f), 0.25f, 4.0f);
    ubo->wbAndBlack[2] = std::clamp(finiteOr(p.wbGainB, 1.65f), 0.25f, 8.0f);
    float bl = std::clamp(finiteOr(p.blackLevel, 64.0f), 0.0f, 4096.0f);
    float wl = std::max(bl + 64.0f, finiteOr(p.whiteLevel, 1023.0f));
    ubo->wbAndBlack[3] = bl;
    ubo->rawMeta[0] = 1.0f / (wl - bl);
    ubo->rawMeta[1] = static_cast<float>(std::max(rawW, rowStrideBytes / 2));
    ubo->rawMeta[2] = static_cast<float>(std::clamp(p.cfaPattern, 0, 3));
    ubo->rawMeta[3] = static_cast<float>(rawBytes / 4u); // maxRawWords SSBO guard

    IspPushConstants pc{};
    pc.outWidth = static_cast<uint32_t>(outW_);
    pc.outHeight = static_cast<uint32_t>(outH_);
    pc.inWidth = static_cast<uint32_t>(rawW);
    pc.inHeight = static_cast<uint32_t>(rawH);
    pc.zoomFactor = std::clamp(finiteOr(p.zoomFactor, 1.0f), 1.0f, 4.0f);
    pc.cropScale = std::clamp(finiteOr(gRes.cropScale, 1.0f), 1.0f, 2.0f);
    pc.focalNorm = std::clamp(finiteOr(p.focalNorm, 0.85f), 0.35f, 2.5f);
    float autoTaa = (rawW < outW_ || p.zoomFactor > 1.2f) ? 0.38f : 0.15f;
    pc.taaWeight = historyPrimed_ ? std::clamp(std::max(p.taaWeight, autoTaa), 0.0f, 0.65f) : 0.0f;
    pc.colorMode = static_cast<uint32_t>(std::clamp(p.colorMode, 0, 2));
    pc.flags = (p.previewLutOn ? 1u : 0u) | (p.peakingOn ? 2u : 0u) | (p.zebraOn ? 4u : 0u);
    pc.peakingStrength = std::clamp(finiteOr(p.peakingStrength, 0.55f), 0.0f, 1.0f);
    pc.zebraThreshold = std::clamp(finiteOr(p.zebraThreshold, 0.94f), 0.80f, 0.99f);
    pc.evGain = std::pow(2.0f, std::clamp(finiteOr(p.evComp, 0.0f), -3.0f, 3.0f));
    pc.wbTemp = std::clamp(finiteOr(p.wbTemp, 0.0f), -1.0f, 1.0f);
    pc.wbTint = std::clamp(finiteOr(p.wbTint, 0.0f), -1.0f, 1.0f);
    pc.frameIndex = static_cast<uint32_t>(frameCounter_);

    bool hasSwapImg = false;
    uint32_t swapIdx = 0;
    if (previewWindow_ && swapchain_ != VK_NULL_HANDLE) {
        int32_t curW = ANativeWindow_getWidth(previewWindow_);
        int32_t curH = ANativeWindow_getHeight(previewWindow_);
        if (curW > 0 && curH > 0 &&
            (static_cast<uint32_t>(curW) != swapchainExtent_.width ||
             static_cast<uint32_t>(curH) != swapchainExtent_.height)) {
            recreateSwapchainOnThread();
        }
        if (swapchain_ != VK_NULL_HANDLE) {
            VkResult acq = vkAcquireNextImageKHR(device_, swapchain_, 100000000ULL, imgAvailSem_, VK_NULL_HANDLE, &swapIdx);
            if (acq == VK_ERROR_OUT_OF_DATE_KHR && recreateSwapchainOnThread()) {
                acq = vkAcquireNextImageKHR(device_, swapchain_, 100000000ULL, imgAvailSem_, VK_NULL_HANDLE, &swapIdx);
            }
            if (acq == VK_SUCCESS || acq == VK_SUBOPTIMAL_KHR) {
                hasSwapImg = true;
            }
        }
    }

    vkResetCommandBuffer(cmdBuf_, 0);
    VkCommandBufferBeginInfo bi{};
    bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkBeginCommandBuffer(cmdBuf_, &bi);

    if (tsQueryPool_) {
        vkCmdResetQueryPool(cmdBuf_, tsQueryPool_, 0, 2);
        vkCmdWriteTimestamp(cmdBuf_, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, tsQueryPool_, 0);
    }

    vkCmdFillBuffer(cmdBuf_, scopeBuf_, 0, kScopeBytes, 0);
    VkBufferMemoryBarrier scopeZeroBar{};
    scopeZeroBar.sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER;
    scopeZeroBar.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    scopeZeroBar.dstAccessMask = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT;
    scopeZeroBar.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    scopeZeroBar.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    scopeZeroBar.buffer = scopeBuf_;
    scopeZeroBar.offset = 0;
    scopeZeroBar.size = kScopeBytes;
    vkCmdPipelineBarrier(cmdBuf_, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                         0, 0, nullptr, 1, &scopeZeroBar, 0, nullptr);

    recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                       VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
                       0, VK_ACCESS_SHADER_WRITE_BIT,
                       VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    recordImageBarrier(cmdBuf_, previewWorkImg_,
                       VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
                       0, VK_ACCESS_SHADER_WRITE_BIT,
                       VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);

    vkCmdBindPipeline(cmdBuf_, VK_PIPELINE_BIND_POINT_COMPUTE, rawPipeline_);
    vkCmdBindDescriptorSets(cmdBuf_, VK_PIPELINE_BIND_POINT_COMPUTE, rawPipeLayout_, 0, 1, &rawDescSet_[ping_], 0, nullptr);
    vkCmdPushConstants(cmdBuf_, rawPipeLayout_, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(pc), &pc);
    vkCmdDispatch(cmdBuf_, (static_cast<uint32_t>(outW_) + 15u) / 16u, (static_cast<uint32_t>(outH_) + 15u) / 16u, 1);

    if (presenter_.hasEncoderSurface()) {
        recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                           VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                           VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                           VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        recordCleanEncoderCopy(cmdBuf_, cleanWorkImg_[ping_]);
        recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                           VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                           VK_ACCESS_TRANSFER_READ_BIT, VK_ACCESS_SHADER_READ_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    } else {
        recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                           VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                           VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT,
                           VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    }

    if (hasSwapImg) {
        recordPreviewPresentPass(cmdBuf_, swapIdx);
    }

    if (tsQueryPool_) {
        vkCmdWriteTimestamp(cmdBuf_, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, tsQueryPool_, 1);
    }
    vkEndCommandBuffer(cmdBuf_);

    submitAndPresentFrame(hasSwapImg, swapIdx, tsNs, tel, workStart);
    if (trace) writeBreadcrumb("18:frame_ok");

    return tel;
}

void BistaVulkanEngine::destroyVulkanOnThread() {
    if (device_ == VK_NULL_HANDLE) {
        if (instance_) { vkDestroyInstance(instance_, nullptr); instance_ = VK_NULL_HANDLE; }
        return;
    }
    vkDeviceWaitIdle(device_);
    destroySwapchainOnThread(true);
    evictAllCameraAhbs();

    for (auto& kv : yuvPipes_) {
        auto& p = kv.second;
        if (p->descPool) vkDestroyDescriptorPool(device_, p->descPool, nullptr);
        if (p->pipeline) vkDestroyPipeline(device_, p->pipeline, nullptr);
        if (p->pipeLayout) vkDestroyPipelineLayout(device_, p->pipeLayout, nullptr);
        if (p->descLayout) vkDestroyDescriptorSetLayout(device_, p->descLayout, nullptr);
        if (p->immutableSampler) vkDestroySampler(device_, p->immutableSampler, nullptr);
        if (p->ycbcrConv) vkDestroySamplerYcbcrConversion(device_, p->ycbcrConv, nullptr);
    }
    yuvPipes_.clear();

    if (presentDescPool_) { vkDestroyDescriptorPool(device_, presentDescPool_, nullptr); presentDescPool_ = VK_NULL_HANDLE; }
    if (presentPipeLayout_) { vkDestroyPipelineLayout(device_, presentPipeLayout_, nullptr); presentPipeLayout_ = VK_NULL_HANDLE; }
    if (presentDescLayout_) { vkDestroyDescriptorSetLayout(device_, presentDescLayout_, nullptr); presentDescLayout_ = VK_NULL_HANDLE; }

    if (rawDescPool_) { vkDestroyDescriptorPool(device_, rawDescPool_, nullptr); rawDescPool_ = VK_NULL_HANDLE; }
    if (rawPipeline_) { vkDestroyPipeline(device_, rawPipeline_, nullptr); rawPipeline_ = VK_NULL_HANDLE; }
    if (rawPipeLayout_) { vkDestroyPipelineLayout(device_, rawPipeLayout_, nullptr); rawPipeLayout_ = VK_NULL_HANDLE; }
    if (rawDescLayout_) { vkDestroyDescriptorSetLayout(device_, rawDescLayout_, nullptr); rawDescLayout_ = VK_NULL_HANDLE; }

    auto destroyBuf = [&](VkBuffer& b, VkDeviceMemory& m) {
        if (b) { vkDestroyBuffer(device_, b, nullptr); b = VK_NULL_HANDLE; }
        if (m) { vkFreeMemory(device_, m, nullptr); m = VK_NULL_HANDLE; }
    };
    destroyBuf(rawStagingBuf_, rawStagingMem_);
    destroyBuf(scopeBuf_, scopeMem_);
    destroyBuf(uboBuf_, uboMem_);
    uboMapped_ = nullptr;
    scopeMapped_ = nullptr;
    rawStagingMapped_ = nullptr;

    destroyCleanBridgeOnThread();

    if (previewWorkView_) { vkDestroyImageView(device_, previewWorkView_, nullptr); previewWorkView_ = VK_NULL_HANDLE; }
    if (previewWorkImg_) { vkDestroyImage(device_, previewWorkImg_, nullptr); previewWorkImg_ = VK_NULL_HANDLE; }
    if (previewWorkMem_) { vkFreeMemory(device_, previewWorkMem_, nullptr); previewWorkMem_ = VK_NULL_HANDLE; }

    for (int i = 0; i < 2; ++i) {
        if (cleanWorkView_[i]) { vkDestroyImageView(device_, cleanWorkView_[i], nullptr); cleanWorkView_[i] = VK_NULL_HANDLE; }
        if (cleanWorkImg_[i]) { vkDestroyImage(device_, cleanWorkImg_[i], nullptr); cleanWorkImg_[i] = VK_NULL_HANDLE; }
        if (cleanWorkMem_[i]) { vkFreeMemory(device_, cleanWorkMem_[i], nullptr); cleanWorkMem_[i] = VK_NULL_HANDLE; }
    }

    if (linearSampler_) { vkDestroySampler(device_, linearSampler_, nullptr); linearSampler_ = VK_NULL_HANDLE; }
    if (presentFragMod_) { vkDestroyShaderModule(device_, presentFragMod_, nullptr); presentFragMod_ = VK_NULL_HANDLE; }
    if (presentVertMod_) { vkDestroyShaderModule(device_, presentVertMod_, nullptr); presentVertMod_ = VK_NULL_HANDLE; }
    if (rawShaderMod_) { vkDestroyShaderModule(device_, rawShaderMod_, nullptr); rawShaderMod_ = VK_NULL_HANDLE; }
    if (yuvShaderMod_) { vkDestroyShaderModule(device_, yuvShaderMod_, nullptr); yuvShaderMod_ = VK_NULL_HANDLE; }
    if (tsQueryPool_) { vkDestroyQueryPool(device_, tsQueryPool_, nullptr); tsQueryPool_ = VK_NULL_HANDLE; }
    if (imgAvailSem_) { vkDestroySemaphore(device_, imgAvailSem_, nullptr); imgAvailSem_ = VK_NULL_HANDLE; }
    if (fence_) { vkDestroyFence(device_, fence_, nullptr); fence_ = VK_NULL_HANDLE; }
    if (cmdPool_) { vkDestroyCommandPool(device_, cmdPool_, nullptr); cmdPool_ = VK_NULL_HANDLE; }

    vkDestroyDevice(device_, nullptr);
    device_ = VK_NULL_HANDLE;
    if (instance_) {
        vkDestroyInstance(instance_, nullptr);
        instance_ = VK_NULL_HANDLE;
    }
}

} // namespace bista
