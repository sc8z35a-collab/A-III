#pragma once

#include "bista_egl_presenter.h"
#include "bista_hypergimbal.h"

#include <android/hardware_buffer.h>
#include <android/native_window.h>
#include <android/performance_hint.h>
#include <vulkan/vulkan.h>
#include <vulkan/vulkan_android.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <queue>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

namespace bista {

struct EngineIspParams {
    GimbalMode gimbalMode = GimbalMode::HYPERGIMBAL;
    float zoomFactor = 1.0f;
    float focalNorm = 0.85f;
    float taaWeight = 0.0f;
    int32_t colorMode = 0;       // 0=Rec.709, 1=BISTA-Log, 2=HLG10
    bool previewLutOn = true;
    bool peakingOn = false;
    bool zebraOn = false;
    bool inputIsHlg = false;
    float peakingStrength = 0.55f;
    float zebraThreshold = 0.94f;
    float evComp = 0.0f;
    float wbTemp = 0.0f;
    float wbTint = 0.0f;
    bool isFrontCamera = false;
    int32_t sensorOrientationDeg = 90;
    int32_t cfaPattern = 3;      // 3 = BGGR (POCO F7 Rear IMX882)
    float blackLevel = 64.0f;
    float whiteLevel = 1023.0f;
    float wbGainR = 1.85f;
    float wbGainG = 1.00f;
    float wbGainB = 1.65f;
    float ccm[9] = {
        1.52f, -0.38f, -0.14f,
       -0.18f,  1.34f, -0.16f,
        0.02f, -0.30f,  1.28f
    };
};

struct FrameTelemetryOut {
    float gpuMs = 0.0f;
    float horizonRollDeg = 0.0f;
    float gyroHz = 0.0f;
    float cropScale = 1.0f;
    float avgLuma = 0.0f;
    float clippedPct = 0.0f;
};

/**
 * BISTA Phase 1 Zero-Bug Hardened Native Cinema Engine (Adreno 825 Vulkan 1.3):
 *  - Viewfinder: 100% Pure Vulkan VK_KHR_android_surface + VK_KHR_swapchain + Graphics Pass
 *                (ZERO EGL/AHB/UBWC interop hazard!)
 *  - Encoder:    Self-verifying 3-tier Vulkan -> EGL -> MediaCodec handoff (tested at startup
 *                via 3-point GPU readback) with matched 8/10-bit EGL contexts & exact PTS.
 *  - Stabilizer: 466Hz zero-malloc HyperGimbal + 16-strip RS-undo + 360° Horizon Lock.
 */
class BistaVulkanEngine {
public:
    BistaVulkanEngine(int32_t outW, int32_t outH, int32_t previewW, int32_t previewH);
    ~BistaVulkanEngine();

    bool start();
    void shutdown();

    void setPreviewSurface(ANativeWindow* window, int32_t rotationDeg, bool mirrorH);
    void setEncoderSurface(ANativeWindow* window, bool prefer10Bit);
    void updateParams(const EngineIspParams& params);
    void resetStabilizer();
    void clearCameraCache();

    FrameTelemetryOut processYuvHardwareBuffer(
        AHardwareBuffer* ahb,
        int64_t timestampNs,
        int64_t rollingShutterSkewNs,
        int64_t exposureNs);

    FrameTelemetryOut processRaw16Buffer(
        const uint8_t* rawData,
        size_t rawBytes,
        int32_t rowStrideBytes,
        int32_t rawWidth,
        int32_t rawHeight,
        int64_t timestampNs,
        int64_t rollingShutterSkewNs,
        int64_t exposureNs);

    bool copyWaveformScope(int32_t* outBins2048);
    uint64_t encoderFramesPresented() const { return presenter_.encoderFramesPresented(); }
    std::string diagnosticsSummary() const;
    std::string lastError() const;

    static void setDiagnosticPath(const std::string& path);
    static void writeBreadcrumb(const char* stage);

private:
    enum class EncoderTransferTier : int32_t {
        NONE = 0,
        AHB_LINEAR_NON_UBWC = 1,
        AHB_VULKAN_EXPORT = 2,
        CPU_STAGING_TEX2D = 3
    };

    struct CachedYuvPipeline {
        VkSamplerYcbcrConversion ycbcrConv = VK_NULL_HANDLE;
        VkSampler immutableSampler = VK_NULL_HANDLE;
        VkDescriptorSetLayout descLayout = VK_NULL_HANDLE;
        VkPipelineLayout pipeLayout = VK_NULL_HANDLE;
        VkPipeline pipeline = VK_NULL_HANDLE;
        VkDescriptorPool descPool = VK_NULL_HANDLE;
    };

    struct CachedCameraAhb {
        uint64_t ahbId = 0;
        uint64_t externalFormat = 0;
        VkFormat vkFormat = VK_FORMAT_UNDEFINED;
        int32_t width = 0;
        int32_t height = 0;
        AHardwareBuffer* ahb = nullptr;
        VkImage image = VK_NULL_HANDLE;
        VkDeviceMemory memory = VK_NULL_HANDLE;
        VkImageView view = VK_NULL_HANDLE;
        VkDescriptorSet descSet = VK_NULL_HANDLE;
        uint64_t lastUsedFrame = 0;
    };

    void runOnGpuThreadSync(std::function<void()> task);
    void gpuThreadMain();

    bool initVulkanOnThread();
    bool createWorkingTargetsOnThread();
    bool createRawPipelineOnThread();
    bool createPresentResourcesOnThread();
    bool initCleanEncoderBridgeOnThread();
    bool tryInitTier1LinearAhb();
    bool tryInitTier2VulkanExportAhb();
    bool tryInitTier3StagingBuffer();
    bool runEncoderBridgeSelfTest(VkImage dstAhbImg);
    void destroyCleanBridgeOnThread();

    bool recreateSwapchainOnThread();
    void destroySwapchainOnThread(bool destroySurface);
    void destroyVulkanOnThread();
    bool ensureRawStagingCapacityOnThread(size_t requiredBytes);

    CachedYuvPipeline* getOrCreateYuvPipeline(const VkAndroidHardwareBufferFormatPropertiesANDROID& fmtProps);
    CachedCameraAhb* getOrImportCameraAhb(
        AHardwareBuffer* ahb,
        int32_t width,
        int32_t height,
        const VkAndroidHardwareBufferPropertiesANDROID& ahbProps,
        const VkAndroidHardwareBufferFormatPropertiesANDROID& fmtProps,
        CachedYuvPipeline* pipe);
    void evictAllCameraAhbs();
    void updateYuvDescriptorSet(CachedCameraAhb* entry, uint32_t ping);
    void updateRawDescriptorSets();

    uint32_t findMemType(uint32_t typeBits, VkMemoryPropertyFlags required) const;
    void recordImageBarrier(VkCommandBuffer cmd, VkImage img,
                            VkImageLayout oldL, VkImageLayout newL,
                            VkAccessFlags srcA, VkAccessFlags dstA,
                            VkPipelineStageFlags srcS, VkPipelineStageFlags dstS,
                            uint32_t srcQueueFamily = VK_QUEUE_FAMILY_IGNORED,
                            uint32_t dstQueueFamily = VK_QUEUE_FAMILY_IGNORED);
    void recordCleanEncoderCopy(VkCommandBuffer cmd, VkImage srcCleanImg);
    void recordPreviewPresentPass(VkCommandBuffer cmd, uint32_t swapIdx);

    FrameTelemetryOut processYuvOnThread(
        AHardwareBuffer* ahb, int64_t tsNs, int64_t skewNs, int64_t expNs);
    FrameTelemetryOut processRaw16OnThread(
        const uint8_t* rawData, size_t rawBytes, int32_t rowStrideBytes,
        int32_t rawW, int32_t rawH, int64_t tsNs, int64_t skewNs, int64_t expNs);
    void submitAndPresentFrame(
        bool hasSwapImg, uint32_t swapIdx, int64_t tsNs,
        FrameTelemetryOut& tel, std::chrono::steady_clock::time_point workStart);

    int32_t outW_ = 3840, outH_ = 2160;
    int32_t previewW_ = 3840, previewH_ = 2160;

    // Dedicated GPU thread queue
    std::mutex qMu_;
    std::condition_variable qCv_;
    std::queue<std::function<void()>> tasks_;
    std::atomic<bool> stopThread_{false};
    std::thread gpuThread_;
    bool initialized_ = false;

    // Parameters & scope snapshot
    std::mutex paramMu_;
    EngineIspParams params_{};
    std::atomic<bool> resetHistoryRequested_{false};

    std::mutex scopeMu_;
    int32_t latestWaveform_[2048]{};
    bool hasWaveform_ = false;

    // Native HyperGimbal + Encoder EGL Presenter + ADPF
    BistaHyperGimbal gimbal_;
    BistaEglPresenter presenter_;
    APerformanceHintSession* adpfSession_ = nullptr;

    // Vulkan core objects
    VkInstance instance_ = VK_NULL_HANDLE;
    VkPhysicalDevice physDevice_ = VK_NULL_HANDLE;
    VkDevice device_ = VK_NULL_HANDLE;
    VkQueue queue_ = VK_NULL_HANDLE;
    uint32_t queueFamily_ = UINT32_MAX;
    VkPhysicalDeviceProperties devProps_{};
    VkPhysicalDeviceMemoryProperties memProps_{};
    bool hasQueueForeign_ = false;

    PFN_vkGetAndroidHardwareBufferPropertiesANDROID pfnGetAhbProps_ = nullptr;
    PFN_vkGetMemoryAndroidHardwareBufferANDROID pfnGetMemAhb_ = nullptr;

    VkCommandPool cmdPool_ = VK_NULL_HANDLE;
    VkCommandBuffer cmdBuf_ = VK_NULL_HANDLE;
    VkFence fence_ = VK_NULL_HANDLE;
    VkSemaphore imgAvailSem_ = VK_NULL_HANDLE;
    std::vector<VkSemaphore> renderDoneSems_;
    VkQueryPool tsQueryPool_ = VK_NULL_HANDLE;

    VkShaderModule yuvShaderMod_ = VK_NULL_HANDLE;
    VkShaderModule rawShaderMod_ = VK_NULL_HANDLE;
    VkShaderModule presentVertMod_ = VK_NULL_HANDLE;
    VkShaderModule presentFragMod_ = VK_NULL_HANDLE;
    VkSampler linearSampler_ = VK_NULL_HANDLE;

    // Pure Vulkan Viewfinder Swapchain & Graphics Pipeline
    ANativeWindow* previewWindow_ = nullptr;
    int32_t previewRotDeg_ = 90;
    bool previewMirrorH_ = false;
    VkSurfaceKHR vkSurface_ = VK_NULL_HANDLE;
    VkSwapchainKHR swapchain_ = VK_NULL_HANDLE;
    VkFormat swapchainFormat_ = VK_FORMAT_R8G8B8A8_UNORM;
    VkExtent2D swapchainExtent_{0, 0};
    VkRenderPass presentRenderPass_ = VK_NULL_HANDLE;
    VkDescriptorSetLayout presentDescLayout_ = VK_NULL_HANDLE;
    VkPipelineLayout presentPipeLayout_ = VK_NULL_HANDLE;
    VkPipeline presentPipeline_ = VK_NULL_HANDLE;
    VkDescriptorPool presentDescPool_ = VK_NULL_HANDLE;
    VkDescriptorSet presentDescSet_ = VK_NULL_HANDLE;
    std::vector<VkImage> swapchainImages_;
    std::vector<VkImageView> swapchainViews_;
    std::vector<VkFramebuffer> swapchainFramebuffers_;

    // Device-local ping-pong clean targets (for TAA-SR) + preview target
    VkImage cleanWorkImg_[2] = {VK_NULL_HANDLE, VK_NULL_HANDLE};
    VkDeviceMemory cleanWorkMem_[2] = {VK_NULL_HANDLE, VK_NULL_HANDLE};
    VkImageView cleanWorkView_[2] = {VK_NULL_HANDLE, VK_NULL_HANDLE};

    VkImage previewWorkImg_ = VK_NULL_HANDLE;
    VkDeviceMemory previewWorkMem_ = VK_NULL_HANDLE;
    VkImageView previewWorkView_ = VK_NULL_HANDLE;

    // 3-Tier self-verified Clean Encoder Bridge (Vulkan -> EGL -> MediaCodec)
    EncoderTransferTier encoderTier_ = EncoderTransferTier::NONE;
    AHardwareBuffer* cleanOutAhb_ = nullptr;
    VkImage cleanOutAhbImg_ = VK_NULL_HANDLE;
    VkDeviceMemory cleanOutAhbMem_ = VK_NULL_HANDLE;
    bool cleanOutAhbReleasedToForeign_ = false;

    // Tier-3 guaranteed fallback staging buffer
    VkBuffer cleanStagingBuf_ = VK_NULL_HANDLE;
    VkDeviceMemory cleanStagingMem_ = VK_NULL_HANDLE;
    void* cleanStagingMapped_ = nullptr;
    size_t cleanStagingBytes_ = 0;

    // UBO & GPU Scope buffer
    VkBuffer uboBuf_ = VK_NULL_HANDLE;
    VkDeviceMemory uboMem_ = VK_NULL_HANDLE;
    void* uboMapped_ = nullptr;

    VkBuffer scopeBuf_ = VK_NULL_HANDLE;
    VkDeviceMemory scopeMem_ = VK_NULL_HANDLE;
    uint32_t* scopeMapped_ = nullptr;

    // Persistently mapped RAW16 staging buffer (auto-resizing up to 64 MB)
    VkBuffer rawStagingBuf_ = VK_NULL_HANDLE;
    VkDeviceMemory rawStagingMem_ = VK_NULL_HANDLE;
    void* rawStagingMapped_ = nullptr;
    size_t rawStagingBytes_ = 0;

    // RAW16 compute pipeline
    VkDescriptorSetLayout rawDescLayout_ = VK_NULL_HANDLE;
    VkPipelineLayout rawPipeLayout_ = VK_NULL_HANDLE;
    VkPipeline rawPipeline_ = VK_NULL_HANDLE;
    VkDescriptorPool rawDescPool_ = VK_NULL_HANDLE;
    VkDescriptorSet rawDescSet_[2] = {VK_NULL_HANDLE, VK_NULL_HANDLE};

    // Cached YUV pipelines & Camera AHB imports
    std::unordered_map<uint64_t, std::unique_ptr<CachedYuvPipeline>> yuvPipes_;
    std::unordered_map<uint64_t, std::unique_ptr<CachedCameraAhb>> cameraAhbCache_;

    uint64_t frameCounter_ = 0;
    uint32_t ping_ = 0;
    bool historyPrimed_ = false;
    mutable std::mutex errMu_;
    std::string lastError_;
};

} // namespace bista
