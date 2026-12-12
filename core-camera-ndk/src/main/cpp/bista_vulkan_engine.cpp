#include "bista_vulkan_engine.h"
#include "bista_isp_raw_spv.h"
#include "bista_isp_yuv_spv.h"

#include <android/log.h>
#include <fcntl.h>
#include <sys/syscall.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>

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

struct alignas(16) UnifiedIspUbo {
    float stripRows[48 * 4]; // 16 x 3 vec4s
    float ccmRow0[4];
    float ccmRow1[4];
    float ccmRow2[4];
    float wbAndBlack[4];     // r, g, b, blackLevel
    float rawMeta[4];        // invWhiteRange, rowStridePixels, cfaPattern, 0
};

constexpr size_t kScopeBytes = (2048 + 8) * sizeof(uint32_t);
constexpr size_t kMaxRawStagingBytes = 32 * 1024 * 1024; // 32 MB covers 4096x3072x2 + stride

pid_t getCurrentTid() {
    return static_cast<pid_t>(syscall(SYS_gettid));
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
    return lastError_;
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
            writeBreadcrumb("4:init_egl");
            ok = presenter_.init();
        }
        if (ok) {
            writeBreadcrumb("5:bind_output_ahbs");
            ok = presenter_.bindOutputAhbs(cleanOutAhb_, outW_, outH_, previewOutAhb_, previewW_, previewH_);
        }
        if (ok) {
            writeBreadcrumb("6:init_adpf_and_gimbal");
            APerformanceHintManager* hm = APerformanceHint_getManager();
            if (hm) {
                int32_t tid = static_cast<int32_t>(getCurrentTid());
                adpfSession_ = APerformanceHint_createSession(hm, &tid, 1, 16666666LL);
            }
            gimbal_.start();
            initialized_ = true;
            writeBreadcrumb("7:engine_ready");
            ENG_LOGI("BistaVulkanEngine started: out=%dx%d GPU=%s",
                     outW_, outH_, devProps_.deviceName);
        } else {
            ENG_LOGE("BistaVulkanEngine initialization failed");
            writeBreadcrumb("ERR:engine_init_failed");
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
        presenter_.shutdown();
        destroyVulkanOnThread();
        initialized_ = false;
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
    if (!gpuThread_.joinable()) return;
    std::mutex doneMu;
    std::condition_variable doneCv;
    bool done = false;
    {
        std::lock_guard<std::mutex> lock(qMu_);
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
        presenter_.setPreviewWindow(window, rotationDeg, mirrorH);
    });
}

void BistaVulkanEngine::setEncoderSurface(ANativeWindow* window, bool prefer10Bit) {
    runOnGpuThreadSync([&]() {
        presenter_.setEncoderWindow(window, prefer10Bit);
    });
}

void BistaVulkanEngine::updateParams(const EngineIspParams& params) {
    std::lock_guard<std::mutex> lock(paramMu_);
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
    VkPipelineStageFlags srcS, VkPipelineStageFlags dstS) {
    VkImageMemoryBarrier b{};
    b.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    b.srcAccessMask = srcA;
    b.dstAccessMask = dstA;
    b.oldLayout = oldL;
    b.newLayout = newL;
    b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = img;
    b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    vkCmdPipelineBarrier(cmd, srcS, dstS, 0, 0, nullptr, 0, nullptr, 1, &b);
}

bool BistaVulkanEngine::initVulkanOnThread() {
    VkApplicationInfo appInfo{};
    appInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    appInfo.pApplicationName = "BISTA_CINEMA";
    appInfo.applicationVersion = VK_MAKE_VERSION(0, 2, 0);
    appInfo.pEngineName = "BISTA_VULKAN_13";
    appInfo.engineVersion = VK_MAKE_VERSION(0, 2, 0);
    appInfo.apiVersion = VK_API_VERSION_1_3;

    VkInstanceCreateInfo instCi{};
    instCi.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    instCi.pApplicationInfo = &appInfo;
    if (vkCreateInstance(&instCi, nullptr, &instance_) != VK_SUCCESS) {
        ENG_LOGE("vkCreateInstance failed");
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
    if (queueFamily_ == UINT32_MAX) {
        for (uint32_t i = 0; i < qCount; ++i) {
            if (qProps[i].queueFlags & VK_QUEUE_COMPUTE_BIT) {
                queueFamily_ = i;
                break;
            }
        }
    }
    if (queueFamily_ == UINT32_MAX) return false;

    uint32_t extCount = 0;
    vkEnumerateDeviceExtensionProperties(physDevice_, nullptr, &extCount, nullptr);
    std::vector<VkExtensionProperties> exts(extCount);
    vkEnumerateDeviceExtensionProperties(physDevice_, nullptr, &extCount, exts.data());
    bool hasAhb = false;
    for (const auto& e : exts) {
        if (std::strcmp(e.extensionName, VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME) == 0) {
            hasAhb = true;
        }
        if (std::strcmp(e.extensionName, VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME) == 0) {
            hasQueueForeign_ = true;
        }
    }
    if (!hasAhb) {
        ENG_LOGE("Device lacks VK_ANDROID_external_memory_android_hardware_buffer");
        return false;
    }

    std::vector<const char*> devExts = {
        VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME
    };
    if (hasQueueForeign_) {
        devExts.push_back(VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME);
    }

    // Enable Vulkan 1.1 samplerYcbcrConversion (required for zero-copy Camera2 YUV AHB!)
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
        ENG_LOGE("vkCreateDevice failed");
        return false;
    }
    vkGetDeviceQueue(device_, queueFamily_, 0, &queue_);

    pfnGetAhbProps_ = reinterpret_cast<PFN_vkGetAndroidHardwareBufferPropertiesANDROID>(
        vkGetDeviceProcAddr(device_, "vkGetAndroidHardwareBufferPropertiesANDROID"));
    if (!pfnGetAhbProps_) {
        ENG_LOGE("vkGetAndroidHardwareBufferPropertiesANDROID missing");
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

    VkQueryPoolCreateInfo qpCi{};
    qpCi.sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO;
    qpCi.queryType = VK_QUERY_TYPE_TIMESTAMP;
    qpCi.queryCount = 2;
    vkCreateQueryPool(device_, &qpCi, nullptr, &tsQueryPool_);

    // Create SPIR-V shader modules (precompiled at build time via glslc)
    VkShaderModuleCreateInfo smYuv{};
    smYuv.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    smYuv.codeSize = sizeof(kBistaIspYuvSpv);
    smYuv.pCode = kBistaIspYuvSpv;
    if (vkCreateShaderModule(device_, &smYuv, nullptr, &yuvShaderMod_) != VK_SUCCESS) return false;

    VkShaderModuleCreateInfo smRaw{};
    smRaw.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    smRaw.codeSize = sizeof(kBistaIspRawSpv);
    smRaw.pCode = kBistaIspRawSpv;
    if (vkCreateShaderModule(device_, &smRaw, nullptr, &rawShaderMod_) != VK_SUCCESS) return false;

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
        ci.usage = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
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

    auto createSharedAhbImage = [&](int32_t w, int32_t h, AHardwareBuffer*& ahb, VkImage& img, VkDeviceMemory& mem) -> bool {
        AHardwareBuffer_Desc desc{};
        desc.width = static_cast<uint32_t>(w);
        desc.height = static_cast<uint32_t>(h);
        desc.layers = 1;
        desc.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
        desc.usage = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT;
        if (AHardwareBuffer_allocate(&desc, &ahb) != 0 || !ahb) return false;

        VkAndroidHardwareBufferFormatPropertiesANDROID fmtProps{};
        fmtProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID;
        VkAndroidHardwareBufferPropertiesANDROID ahbProps{};
        ahbProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID;
        ahbProps.pNext = &fmtProps;
        if (pfnGetAhbProps_(device_, ahb, &ahbProps) != VK_SUCCESS) return false;

        VkExternalMemoryImageCreateInfo extImg{};
        extImg.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
        extImg.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;

        VkImageCreateInfo ci{};
        ci.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
        ci.pNext = &extImg;
        ci.imageType = VK_IMAGE_TYPE_2D;
        ci.format = (fmtProps.format != VK_FORMAT_UNDEFINED) ? fmtProps.format : VK_FORMAT_R8G8B8A8_UNORM;
        ci.extent = {static_cast<uint32_t>(w), static_cast<uint32_t>(h), 1};
        ci.mipLevels = 1;
        ci.arrayLayers = 1;
        ci.samples = VK_SAMPLE_COUNT_1_BIT;
        ci.tiling = VK_IMAGE_TILING_OPTIMAL;
        ci.usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
        ci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        ci.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        if (vkCreateImage(device_, &ci, nullptr, &img) != VK_SUCCESS) return false;

        VkImportAndroidHardwareBufferInfoANDROID importInfo{};
        importInfo.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
        importInfo.buffer = ahb;

        VkMemoryDedicatedAllocateInfo ded{};
        ded.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
        ded.pNext = &importInfo;
        ded.image = img;

        VkMemoryAllocateInfo ai{};
        ai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
        ai.pNext = &ded;
        ai.allocationSize = ahbProps.allocationSize;
        ai.memoryTypeIndex = findMemType(ahbProps.memoryTypeBits, 0);
        if (ai.memoryTypeIndex == UINT32_MAX) return false;
        if (vkAllocateMemory(device_, &ai, nullptr, &mem) != VK_SUCCESS) return false;
        return vkBindImageMemory(device_, img, mem, 0) == VK_SUCCESS;
    };

    if (!createSharedAhbImage(outW_, outH_, cleanOutAhb_, cleanOutAhbImg_, cleanOutAhbMem_)) return false;
    if (!createSharedAhbImage(previewW_, previewH_, previewOutAhb_, previewOutAhbImg_, previewOutAhbMem_)) return false;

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

    rawStagingBytes_ = kMaxRawStagingBytes;
    if (!createHostBuffer(rawStagingBytes_, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                          rawStagingBuf_, rawStagingMem_, &rawStagingMapped_)) {
        return false;
    }

    // Prime initial image layouts on GPU
    VkCommandBufferBeginInfo bi{};
    bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkResetCommandBuffer(cmdBuf_, 0);
    vkBeginCommandBuffer(cmdBuf_, &bi);
    recordImageBarrier(cmdBuf_, cleanWorkImg_[0], VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                       0, VK_ACCESS_SHADER_READ_BIT, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    recordImageBarrier(cmdBuf_, cleanWorkImg_[1], VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                       0, VK_ACCESS_SHADER_READ_BIT, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
    vkEndCommandBuffer(cmdBuf_);

    vkResetFences(device_, 1, &fence_);
    VkSubmitInfo si{};
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &cmdBuf_;
    vkQueueSubmit(queue_, 1, &si, fence_);
    vkWaitForFences(device_, 1, &fence_, VK_TRUE, UINT64_MAX);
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
    return true;
}

BistaVulkanEngine::CachedYuvPipeline* BistaVulkanEngine::getOrCreateYuvPipeline(
    const VkAndroidHardwareBufferFormatPropertiesANDROID& fmtProps) {
    const uint64_t key = (fmtProps.format == VK_FORMAT_UNDEFINED)
        ? (fmtProps.externalFormat | (1ULL << 63))
        : static_cast<uint64_t>(fmtProps.format);

    auto it = yuvPipes_.find(key);
    if (it != yuvPipes_.end()) return it->second.get();

    auto pipe = std::make_unique<CachedYuvPipeline>();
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
    sCi.anisotropyEnable = VK_FALSE;
    sCi.compareEnable = VK_FALSE;
    sCi.unnormalizedCoordinates = VK_FALSE;
    if (vkCreateSampler(device_, &sCi, nullptr, &pipe->immutableSampler) != VK_SUCCESS) {
        if (pipe->ycbcrConv) vkDestroySamplerYcbcrConversion(device_, pipe->ycbcrConv, nullptr);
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
    if (vkCreateDescriptorSetLayout(device_, &dslCi, nullptr, &pipe->descLayout) != VK_SUCCESS) return nullptr;

    VkPushConstantRange pcr{VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(IspPushConstants)};
    VkPipelineLayoutCreateInfo plCi{};
    plCi.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
    plCi.setLayoutCount = 1;
    plCi.pSetLayouts = &pipe->descLayout;
    plCi.pushConstantRangeCount = 1;
    plCi.pPushConstantRanges = &pcr;
    if (vkCreatePipelineLayout(device_, &plCi, nullptr, &pipe->pipeLayout) != VK_SUCCESS) return nullptr;

    VkComputePipelineCreateInfo cpCi{};
    cpCi.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO;
    cpCi.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    cpCi.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
    cpCi.stage.module = yuvShaderMod_;
    cpCi.stage.pName = "main";
    cpCi.layout = pipe->pipeLayout;
    if (vkCreateComputePipelines(device_, VK_NULL_HANDLE, 1, &cpCi, nullptr, &pipe->pipeline) != VK_SUCCESS) return nullptr;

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
    if (vkCreateDescriptorPool(device_, &dpCi, nullptr, &pipe->descPool) != VK_SUCCESS) return nullptr;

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
            it->second->externalFormat == fmtProps.externalFormat) {
            it->second->lastUsedFrame = frameCounter_;
            return it->second.get();
        }
        // Dimensions/format changed for same ID -> clear cache cleanly
        evictAllCameraAhbs();
    }

    if (cameraAhbCache_.size() >= 14) {
        evictAllCameraAhbs();
    }

    auto entry = std::make_unique<CachedCameraAhb>();
    entry->ahbId = ahbId;
    entry->externalFormat = fmtProps.externalFormat;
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
        ENG_LOGE("Failed to bind zero-copy camera AHB memory");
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
    const bool trace = (frameCounter_ < 3);
    if (trace) writeBreadcrumb("10:yuv_describe");

    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(ahb, &desc);
    const int32_t inW = static_cast<int32_t>(desc.width);
    const int32_t inH = static_cast<int32_t>(desc.height);
    if (inW <= 0 || inH <= 0) return tel;

    if (trace) writeBreadcrumb("11:yuv_get_ahb_props");
    VkAndroidHardwareBufferFormatPropertiesANDROID fmtProps{};
    fmtProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID;
    VkAndroidHardwareBufferPropertiesANDROID ahbProps{};
    ahbProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID;
    ahbProps.pNext = &fmtProps;
    if (pfnGetAhbProps_(device_, ahb, &ahbProps) != VK_SUCCESS) return tel;

    if (trace) writeBreadcrumb("12:yuv_get_pipeline");
    CachedYuvPipeline* pipe = getOrCreateYuvPipeline(fmtProps);
    if (!pipe) return tel;

    if (trace) writeBreadcrumb("13:yuv_import_ahb");
    CachedCameraAhb* camEntry = getOrImportCameraAhb(ahb, inW, inH, ahbProps, fmtProps, pipe);
    if (!camEntry) return tel;

    EngineIspParams p;
    {
        std::lock_guard<std::mutex> lock(paramMu_);
        p = params_;
    }

    // Compute 16-strip per-scanline HyperGimbal matrices from 466Hz IMU
    GimbalFrameResult gRes = gimbal_.computeFrameStrips(
        tsNs, skewNs, expNs, p.gimbalMode, p.isFrontCamera, p.sensorOrientationDeg);
    tel.horizonRollDeg = gRes.horizonRollDeg;
    tel.gyroHz = gRes.measuredGyroHz;
    tel.cropScale = gRes.cropScale;

    auto* ubo = static_cast<UnifiedIspUbo*>(uboMapped_);
    std::memcpy(ubo->stripRows, gRes.stripRows, sizeof(gRes.stripRows));

    if (trace) writeBreadcrumb("14:yuv_update_desc");
    updateYuvDescriptorSet(camEntry, ping_);

    IspPushConstants pc{};
    pc.outWidth = static_cast<uint32_t>(outW_);
    pc.outHeight = static_cast<uint32_t>(outH_);
    pc.inWidth = static_cast<uint32_t>(inW);
    pc.inHeight = static_cast<uint32_t>(inH);
    pc.zoomFactor = std::clamp(p.zoomFactor, 1.0f, 4.0f);
    pc.cropScale = gRes.cropScale;
    pc.focalNorm = std::clamp(p.focalNorm, 0.35f, 2.5f);
    // Automatically boost TAA-SR when upscaling (e.g. Front 2592x1944 -> 4K) or HyperZoom > 1.2x
    float autoTaa = (inW < outW_ || p.zoomFactor > 1.2f) ? 0.35f : 0.0f;
    pc.taaWeight = historyPrimed_ ? std::max(p.taaWeight, autoTaa) : 0.0f;
    pc.colorMode = static_cast<uint32_t>(std::clamp(p.colorMode, 0, 2));
    pc.flags = (p.previewLutOn ? 1u : 0u) | (p.peakingOn ? 2u : 0u) | (p.zebraOn ? 4u : 0u) | (p.inputIsHlg ? 8u : 0u);
    pc.peakingStrength = p.peakingStrength;
    pc.zebraThreshold = p.zebraThreshold;
    pc.evGain = std::pow(2.0f, std::clamp(p.evComp, -3.0f, 3.0f));
    pc.wbTemp = std::clamp(p.wbTemp, -1.0f, 1.0f);
    pc.wbTint = std::clamp(p.wbTint, -1.0f, 1.0f);
    pc.frameIndex = static_cast<uint32_t>(frameCounter_);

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

    // Zero GPU waveform histogram buffer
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

    // Prepare images for compute pass
    recordImageBarrier(cmdBuf_, camEntry->image,
                       VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                       0, VK_ACCESS_SHADER_READ_BIT,
                       VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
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

    // Copy cleanWorkImg_[ping_] -> cleanOutAhbImg_ and previewWorkImg_ -> previewOutAhbImg_ via vkCmdCopyImage (zero blit hazard!)
    recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                       VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                       VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                       VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);

    if (presenter_.hasEncoderSurface()) {
        recordImageBarrier(cmdBuf_, cleanOutAhbImg_,
                           VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                           0, VK_ACCESS_TRANSFER_WRITE_BIT,
                           VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        VkImageCopy cp{};
        cp.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        cp.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        cp.extent = {static_cast<uint32_t>(outW_), static_cast<uint32_t>(outH_), 1};
        vkCmdCopyImage(cmdBuf_, cleanWorkImg_[ping_], VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                       cleanOutAhbImg_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &cp);
        recordImageBarrier(cmdBuf_, cleanOutAhbImg_,
                           VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL,
                           VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_MEMORY_READ_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
    }

    if (presenter_.hasPreviewSurface()) {
        recordImageBarrier(cmdBuf_, previewWorkImg_,
                           VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                           VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                           VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        recordImageBarrier(cmdBuf_, previewOutAhbImg_,
                           VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                           0, VK_ACCESS_TRANSFER_WRITE_BIT,
                           VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        VkImageCopy cp{};
        cp.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        cp.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        cp.extent = {static_cast<uint32_t>(outW_), static_cast<uint32_t>(outH_), 1};
        vkCmdCopyImage(cmdBuf_, previewWorkImg_, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                       previewOutAhbImg_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &cp);
        recordImageBarrier(cmdBuf_, previewOutAhbImg_,
                           VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL,
                           VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_MEMORY_READ_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
    }

    // Transition cleanWorkImg_[ping_] to SHADER_READ_ONLY_OPTIMAL so next frame can sample it as TAA-SR history
    recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                       VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                       VK_ACCESS_TRANSFER_READ_BIT, VK_ACCESS_SHADER_READ_BIT,
                       VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);

    if (tsQueryPool_) {
        vkCmdWriteTimestamp(cmdBuf_, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, tsQueryPool_, 1);
    }
    vkEndCommandBuffer(cmdBuf_);

    if (trace) writeBreadcrumb("16:yuv_submit_wait");
    vkResetFences(device_, 1, &fence_);
    VkSubmitInfo si{};
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &cmdBuf_;
    if (vkQueueSubmit(queue_, 1, &si, fence_) == VK_SUCCESS) {
        vkWaitForFences(device_, 1, &fence_, VK_TRUE, UINT64_MAX);
    }

    // Read GPU hardware timestamps
    if (tsQueryPool_) {
        uint64_t ts[2] = {0, 0};
        if (vkGetQueryPoolResults(device_, tsQueryPool_, 0, 2, sizeof(ts), ts, sizeof(uint64_t),
                                  VK_QUERY_RESULT_64_BIT) == VK_SUCCESS && ts[1] > ts[0]) {
            tel.gpuMs = static_cast<float>(static_cast<double>(ts[1] - ts[0]) * devProps_.limits.timestampPeriod / 1e6);
        }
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
        tel.avgLuma = static_cast<float>(scopeMapped_[2048 + 0]) / (255.0f * static_cast<float>(sampleCount));
        tel.clippedPct = 100.0f * static_cast<float>(scopeMapped_[2048 + 2]) / static_cast<float>(sampleCount);
    }

    // Present zero-copy AHB textures via EGL (Encoder with exact hardware PTS + Viewfinder)
    if (trace) writeBreadcrumb("17:yuv_egl_present");
    if (presenter_.hasEncoderSurface()) {
        presenter_.presentEncoder(tsNs);
    }
    if (presenter_.hasPreviewSurface()) {
        presenter_.presentPreview();
    }
    if (trace) writeBreadcrumb("18:yuv_frame_ok");

    historyPrimed_ = true;
    ping_ ^= 1u;
    frameCounter_++;

    // Report actual work duration to Android 17 ADPF for sustained peak clocks
    if (adpfSession_) {
        auto workNs = std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now() - workStart).count();
        APerformanceHint_reportActualWorkDuration(adpfSession_, workNs);
    }

    return tel;
}

FrameTelemetryOut BistaVulkanEngine::processRaw16OnThread(
    const uint8_t* rawData, size_t rawBytes, int32_t rowStrideBytes,
    int32_t rawW, int32_t rawH, int64_t tsNs, int64_t skewNs, int64_t expNs) {
    FrameTelemetryOut tel{};
    auto workStart = std::chrono::steady_clock::now();

    if (rawW <= 0 || rawH <= 0 || rawBytes > rawStagingBytes_) return tel;

    // Fast copy into persistently mapped Vulkan staging buffer (LPDDR5X ~1.1ms for 24MB)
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
    ubo->ccmRow0[0] = p.ccm[0]; ubo->ccmRow0[1] = p.ccm[1]; ubo->ccmRow0[2] = p.ccm[2]; ubo->ccmRow0[3] = 0.0f;
    ubo->ccmRow1[0] = p.ccm[3]; ubo->ccmRow1[1] = p.ccm[4]; ubo->ccmRow1[2] = p.ccm[5]; ubo->ccmRow1[3] = 0.0f;
    ubo->ccmRow2[0] = p.ccm[6]; ubo->ccmRow2[1] = p.ccm[7]; ubo->ccmRow2[2] = p.ccm[8]; ubo->ccmRow2[3] = 0.0f;
    ubo->wbAndBlack[0] = p.wbGainR;
    ubo->wbAndBlack[1] = p.wbGainG;
    ubo->wbAndBlack[2] = p.wbGainB;
    ubo->wbAndBlack[3] = p.blackLevel;
    float whiteRange = std::max(1.0f, p.whiteLevel - p.blackLevel);
    ubo->rawMeta[0] = 1.0f / whiteRange;
    ubo->rawMeta[1] = static_cast<float>(std::max(rawW, rowStrideBytes / 2));
    ubo->rawMeta[2] = static_cast<float>(p.cfaPattern);
    ubo->rawMeta[3] = 0.0f;

    IspPushConstants pc{};
    pc.outWidth = static_cast<uint32_t>(outW_);
    pc.outHeight = static_cast<uint32_t>(outH_);
    pc.inWidth = static_cast<uint32_t>(rawW);
    pc.inHeight = static_cast<uint32_t>(rawH);
    pc.zoomFactor = std::clamp(p.zoomFactor, 1.0f, 4.0f);
    pc.cropScale = gRes.cropScale;
    pc.focalNorm = std::clamp(p.focalNorm, 0.35f, 2.5f);
    float autoTaa = (rawW < outW_ || p.zoomFactor > 1.2f) ? 0.38f : 0.15f;
    pc.taaWeight = historyPrimed_ ? std::max(p.taaWeight, autoTaa) : 0.0f;
    pc.colorMode = static_cast<uint32_t>(std::clamp(p.colorMode, 0, 2));
    pc.flags = (p.previewLutOn ? 1u : 0u) | (p.peakingOn ? 2u : 0u) | (p.zebraOn ? 4u : 0u);
    pc.peakingStrength = p.peakingStrength;
    pc.zebraThreshold = p.zebraThreshold;
    pc.evGain = std::pow(2.0f, std::clamp(p.evComp, -3.0f, 3.0f));
    pc.wbTemp = std::clamp(p.wbTemp, -1.0f, 1.0f);
    pc.wbTint = std::clamp(p.wbTint, -1.0f, 1.0f);
    pc.frameIndex = static_cast<uint32_t>(frameCounter_);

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

    recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                       VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                       VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                       VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);

    if (presenter_.hasEncoderSurface()) {
        recordImageBarrier(cmdBuf_, cleanOutAhbImg_,
                           VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                           0, VK_ACCESS_TRANSFER_WRITE_BIT,
                           VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        VkImageCopy cp{};
        cp.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        cp.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        cp.extent = {static_cast<uint32_t>(outW_), static_cast<uint32_t>(outH_), 1};
        vkCmdCopyImage(cmdBuf_, cleanWorkImg_[ping_], VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                       cleanOutAhbImg_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &cp);
        recordImageBarrier(cmdBuf_, cleanOutAhbImg_,
                           VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL,
                           VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_MEMORY_READ_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
    }

    if (presenter_.hasPreviewSurface()) {
        recordImageBarrier(cmdBuf_, previewWorkImg_,
                           VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                           VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                           VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        recordImageBarrier(cmdBuf_, previewOutAhbImg_,
                           VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                           0, VK_ACCESS_TRANSFER_WRITE_BIT,
                           VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        VkImageCopy cp{};
        cp.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        cp.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        cp.extent = {static_cast<uint32_t>(outW_), static_cast<uint32_t>(outH_), 1};
        vkCmdCopyImage(cmdBuf_, previewWorkImg_, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                       previewOutAhbImg_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &cp);
        recordImageBarrier(cmdBuf_, previewOutAhbImg_,
                           VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL,
                           VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_MEMORY_READ_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
    }

    recordImageBarrier(cmdBuf_, cleanWorkImg_[ping_],
                       VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                       VK_ACCESS_TRANSFER_READ_BIT, VK_ACCESS_SHADER_READ_BIT,
                       VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);

    if (tsQueryPool_) {
        vkCmdWriteTimestamp(cmdBuf_, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, tsQueryPool_, 1);
    }
    vkEndCommandBuffer(cmdBuf_);

    vkResetFences(device_, 1, &fence_);
    VkSubmitInfo si{};
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &cmdBuf_;
    if (vkQueueSubmit(queue_, 1, &si, fence_) == VK_SUCCESS) {
        vkWaitForFences(device_, 1, &fence_, VK_TRUE, UINT64_MAX);
    }

    if (tsQueryPool_) {
        uint64_t ts[2] = {0, 0};
        if (vkGetQueryPoolResults(device_, tsQueryPool_, 0, 2, sizeof(ts), ts, sizeof(uint64_t),
                                  VK_QUERY_RESULT_64_BIT) == VK_SUCCESS && ts[1] > ts[0]) {
            tel.gpuMs = static_cast<float>(static_cast<double>(ts[1] - ts[0]) * devProps_.limits.timestampPeriod / 1e6);
        }
    }

    {
        std::lock_guard<std::mutex> lock(scopeMu_);
        for (int i = 0; i < 2048; ++i) {
            latestWaveform_[i] = static_cast<int32_t>(scopeMapped_[i]);
        }
        hasWaveform_ = true;
    }
    uint32_t sampleCount = scopeMapped_[2048 + 1];
    if (sampleCount > 0) {
        tel.avgLuma = static_cast<float>(scopeMapped_[2048 + 0]) / (255.0f * static_cast<float>(sampleCount));
        tel.clippedPct = 100.0f * static_cast<float>(scopeMapped_[2048 + 2]) / static_cast<float>(sampleCount);
    }

    if (presenter_.hasEncoderSurface()) {
        presenter_.presentEncoder(tsNs);
    }
    if (presenter_.hasPreviewSurface()) {
        presenter_.presentPreview();
    }

    historyPrimed_ = true;
    ping_ ^= 1u;
    frameCounter_++;

    if (adpfSession_) {
        auto workNs = std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now() - workStart).count();
        APerformanceHint_reportActualWorkDuration(adpfSession_, workNs);
    }

    return tel;
}

void BistaVulkanEngine::destroyVulkanOnThread() {
    if (device_ == VK_NULL_HANDLE) return;
    vkDeviceWaitIdle(device_);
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

    if (previewOutAhbImg_) { vkDestroyImage(device_, previewOutAhbImg_, nullptr); previewOutAhbImg_ = VK_NULL_HANDLE; }
    if (previewOutAhbMem_) { vkFreeMemory(device_, previewOutAhbMem_, nullptr); previewOutAhbMem_ = VK_NULL_HANDLE; }
    if (previewOutAhb_) { AHardwareBuffer_release(previewOutAhb_); previewOutAhb_ = nullptr; }

    if (cleanOutAhbImg_) { vkDestroyImage(device_, cleanOutAhbImg_, nullptr); cleanOutAhbImg_ = VK_NULL_HANDLE; }
    if (cleanOutAhbMem_) { vkFreeMemory(device_, cleanOutAhbMem_, nullptr); cleanOutAhbMem_ = VK_NULL_HANDLE; }
    if (cleanOutAhb_) { AHardwareBuffer_release(cleanOutAhb_); cleanOutAhb_ = nullptr; }

    if (previewWorkView_) { vkDestroyImageView(device_, previewWorkView_, nullptr); previewWorkView_ = VK_NULL_HANDLE; }
    if (previewWorkImg_) { vkDestroyImage(device_, previewWorkImg_, nullptr); previewWorkImg_ = VK_NULL_HANDLE; }
    if (previewWorkMem_) { vkFreeMemory(device_, previewWorkMem_, nullptr); previewWorkMem_ = VK_NULL_HANDLE; }

    for (int i = 0; i < 2; ++i) {
        if (cleanWorkView_[i]) { vkDestroyImageView(device_, cleanWorkView_[i], nullptr); cleanWorkView_[i] = VK_NULL_HANDLE; }
        if (cleanWorkImg_[i]) { vkDestroyImage(device_, cleanWorkImg_[i], nullptr); cleanWorkImg_[i] = VK_NULL_HANDLE; }
        if (cleanWorkMem_[i]) { vkFreeMemory(device_, cleanWorkMem_[i], nullptr); cleanWorkMem_[i] = VK_NULL_HANDLE; }
    }

    if (linearSampler_) { vkDestroySampler(device_, linearSampler_, nullptr); linearSampler_ = VK_NULL_HANDLE; }
    if (rawShaderMod_) { vkDestroyShaderModule(device_, rawShaderMod_, nullptr); rawShaderMod_ = VK_NULL_HANDLE; }
    if (yuvShaderMod_) { vkDestroyShaderModule(device_, yuvShaderMod_, nullptr); yuvShaderMod_ = VK_NULL_HANDLE; }
    if (tsQueryPool_) { vkDestroyQueryPool(device_, tsQueryPool_, nullptr); tsQueryPool_ = VK_NULL_HANDLE; }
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
