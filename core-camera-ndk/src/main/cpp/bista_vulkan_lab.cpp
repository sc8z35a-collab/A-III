#include "bista_native.h"
#include "bista_isp_bench_spv.h"

#include <android/hardware_buffer.h>
#include <android/log.h>
#include <vulkan/vulkan.h>
#include <vulkan/vulkan_android.h>

#include <algorithm>
#include <chrono>
#include <cstring>
#include <iomanip>
#include <sstream>
#include <string>
#include <vector>

#define LOG_TAG "BISTA_VULKAN"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace bista {

namespace {

struct VulkanContext {
    VkInstance instance = VK_NULL_HANDLE;
    VkPhysicalDevice physDevice = VK_NULL_HANDLE;
    VkDevice device = VK_NULL_HANDLE;
    VkQueue computeQueue = VK_NULL_HANDLE;
    uint32_t computeFamily = UINT32_MAX;
    VkPhysicalDeviceProperties props{};
    VkPhysicalDeviceMemoryProperties memProps{};
    bool hasAhbExt = false;
    bool hasFloat16 = false;
    uint32_t subgroupSize = 0;
    uint32_t subgroupOps = 0;

    ~VulkanContext() {
        if (device != VK_NULL_HANDLE) vkDestroyDevice(device, nullptr);
        if (instance != VK_NULL_HANDLE) vkDestroyInstance(instance, nullptr);
    }
};

uint32_t findMemoryType(
    const VkPhysicalDeviceMemoryProperties& memProps,
    uint32_t typeBits,
    VkMemoryPropertyFlags required) {
    for (uint32_t i = 0; i < memProps.memoryTypeCount; ++i) {
        if ((typeBits & (1u << i)) && (memProps.memoryTypes[i].propertyFlags & required) == required) {
            return i;
        }
    }
    return UINT32_MAX;
}

bool initVulkan(VulkanContext& vk, std::string& err) {
    VkApplicationInfo appInfo{};
    appInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    appInfo.pApplicationName = "BISTA_APEX_LAB";
    appInfo.applicationVersion = VK_MAKE_VERSION(0, 1, 0);
    appInfo.pEngineName = "BISTA_VULKAN_ISP";
    appInfo.engineVersion = VK_MAKE_VERSION(0, 1, 0);
    appInfo.apiVersion = VK_API_VERSION_1_3;

    VkInstanceCreateInfo instCi{};
    instCi.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    instCi.pApplicationInfo = &appInfo;

    VkResult res = vkCreateInstance(&instCi, nullptr, &vk.instance);
    if (res != VK_SUCCESS) {
        err = "vkCreateInstance failed: " + std::to_string(res);
        return false;
    }

    uint32_t gpuCount = 0;
    vkEnumeratePhysicalDevices(vk.instance, &gpuCount, nullptr);
    if (gpuCount == 0) {
        err = "No Vulkan physical devices";
        return false;
    }
    std::vector<VkPhysicalDevice> gpus(gpuCount);
    vkEnumeratePhysicalDevices(vk.instance, &gpuCount, gpus.data());
    vk.physDevice = gpus[0];

    vkGetPhysicalDeviceProperties(vk.physDevice, &vk.props);
    vkGetPhysicalDeviceMemoryProperties(vk.physDevice, &vk.memProps);

    // Query Vulkan 1.1+ subgroup & FP16 properties/features
    VkPhysicalDeviceSubgroupProperties subgroupProps{};
    subgroupProps.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES;
    VkPhysicalDeviceProperties2 props2{};
    props2.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2;
    props2.pNext = &subgroupProps;
    vkGetPhysicalDeviceProperties2(vk.physDevice, &props2);
    vk.subgroupSize = subgroupProps.subgroupSize;
    vk.subgroupOps = subgroupProps.supportedOperations;

    VkPhysicalDeviceVulkan12Features feat12{};
    feat12.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES;
    VkPhysicalDeviceFeatures2 feat2{};
    feat2.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2;
    feat2.pNext = &feat12;
    vkGetPhysicalDeviceFeatures2(vk.physDevice, &feat2);
    vk.hasFloat16 = (feat12.shaderFloat16 == VK_TRUE);

    // Find compute queue family
    uint32_t qCount = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(vk.physDevice, &qCount, nullptr);
    std::vector<VkQueueFamilyProperties> qProps(qCount);
    vkGetPhysicalDeviceQueueFamilyProperties(vk.physDevice, &qCount, qProps.data());
    for (uint32_t i = 0; i < qCount; ++i) {
        if (qProps[i].queueFlags & VK_QUEUE_COMPUTE_BIT) {
            vk.computeFamily = i;
            break;
        }
    }
    if (vk.computeFamily == UINT32_MAX) {
        err = "No compute queue family";
        return false;
    }

    // Check device extensions
    uint32_t extCount = 0;
    vkEnumerateDeviceExtensionProperties(vk.physDevice, nullptr, &extCount, nullptr);
    std::vector<VkExtensionProperties> exts(extCount);
    vkEnumerateDeviceExtensionProperties(vk.physDevice, nullptr, &extCount, exts.data());
    bool hasQueueForeign = false;
    for (const auto& e : exts) {
        if (std::strcmp(e.extensionName, VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME) == 0) {
            vk.hasAhbExt = true;
        }
        if (std::strcmp(e.extensionName, VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME) == 0) {
            hasQueueForeign = true;
        }
    }

    std::vector<const char*> enabledExts;
    if (vk.hasAhbExt) {
        enabledExts.push_back(VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME);
        if (hasQueueForeign) {
            enabledExts.push_back(VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME);
        }
    }

    float prio = 1.0f;
    VkDeviceQueueCreateInfo qCi{};
    qCi.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
    qCi.queueFamilyIndex = vk.computeFamily;
    qCi.queueCount = 1;
    qCi.pQueuePriorities = &prio;

    VkDeviceCreateInfo devCi{};
    devCi.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
    devCi.queueCreateInfoCount = 1;
    devCi.pQueueCreateInfos = &qCi;
    devCi.enabledExtensionCount = static_cast<uint32_t>(enabledExts.size());
    devCi.ppEnabledExtensionNames = enabledExts.empty() ? nullptr : enabledExts.data();

    res = vkCreateDevice(vk.physDevice, &devCi, nullptr, &vk.device);
    if (res != VK_SUCCESS) {
        err = "vkCreateDevice failed: " + std::to_string(res);
        return false;
    }
    vkGetDeviceQueue(vk.device, vk.computeFamily, 0, &vk.computeQueue);
    return true;
}

bool testAhbImageImport(
    const VulkanContext& vk,
    PFN_vkGetAndroidHardwareBufferPropertiesANDROID pfnGetAhbProps,
    uint32_t width,
    uint32_t height,
    uint32_t ahbFormat,
    uint64_t usage,
    std::string& detailOut) {
    AHardwareBuffer_Desc desc{};
    desc.width = width;
    desc.height = height;
    desc.layers = 1;
    desc.format = ahbFormat;
    desc.usage = usage;

    AHardwareBuffer* ahb = nullptr;
    int rc = AHardwareBuffer_allocate(&desc, &ahb);
    if (rc != 0 || !ahb) {
        detailOut = "AHardwareBuffer_allocate failed rc=" + std::to_string(rc);
        return false;
    }

    VkAndroidHardwareBufferFormatPropertiesANDROID fmtProps{};
    fmtProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID;
    VkAndroidHardwareBufferPropertiesANDROID ahbProps{};
    ahbProps.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID;
    ahbProps.pNext = &fmtProps;

    VkResult res = pfnGetAhbProps(vk.device, ahb, &ahbProps);
    if (res != VK_SUCCESS) {
        AHardwareBuffer_release(ahb);
        detailOut = "vkGetAndroidHardwareBufferPropertiesANDROID failed: " + std::to_string(res);
        return false;
    }

    bool ok = false;
    if (ahbFormat == AHARDWAREBUFFER_FORMAT_BLOB) {
        VkExternalMemoryBufferCreateInfo extBuf{};
        extBuf.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_BUFFER_CREATE_INFO;
        extBuf.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;

        VkBufferCreateInfo bufCi{};
        bufCi.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
        bufCi.pNext = &extBuf;
        bufCi.size = ahbProps.allocationSize;
        bufCi.usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
        bufCi.sharingMode = VK_SHARING_MODE_EXCLUSIVE;

        VkBuffer buf = VK_NULL_HANDLE;
        res = vkCreateBuffer(vk.device, &bufCi, nullptr, &buf);
        if (res == VK_SUCCESS) {
            uint32_t memIdx = findMemoryType(vk.memProps, ahbProps.memoryTypeBits, 0);
            VkImportAndroidHardwareBufferInfoANDROID importInfo{};
            importInfo.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
            importInfo.buffer = ahb;

            VkMemoryDedicatedAllocateInfo ded{};
            ded.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
            ded.pNext = &importInfo;
            ded.buffer = buf;

            VkMemoryAllocateInfo alloc{};
            alloc.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
            alloc.pNext = &ded;
            alloc.allocationSize = ahbProps.allocationSize;
            alloc.memoryTypeIndex = memIdx;

            VkDeviceMemory mem = VK_NULL_HANDLE;
            if (memIdx != UINT32_MAX && vkAllocateMemory(vk.device, &alloc, nullptr, &mem) == VK_SUCCESS) {
                if (vkBindBufferMemory(vk.device, buf, mem, 0) == VK_SUCCESS) {
                    ok = true;
                    detailOut = "ZERO_COPY_VKBUFFER_OK size=" + std::to_string(ahbProps.allocationSize);
                }
                vkFreeMemory(vk.device, mem, nullptr);
            }
            vkDestroyBuffer(vk.device, buf, nullptr);
        }
    } else {
        VkExternalFormatANDROID extFmt{};
        extFmt.sType = VK_STRUCTURE_TYPE_EXTERNAL_FORMAT_ANDROID;
        extFmt.externalFormat = (fmtProps.format == VK_FORMAT_UNDEFINED) ? fmtProps.externalFormat : 0;

        VkExternalMemoryImageCreateInfo extImg{};
        extImg.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
        extImg.pNext = (extFmt.externalFormat != 0) ? &extFmt : nullptr;
        extImg.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;

        VkImageCreateInfo imgCi{};
        imgCi.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
        imgCi.pNext = &extImg;
        imgCi.imageType = VK_IMAGE_TYPE_2D;
        imgCi.format = fmtProps.format;
        imgCi.extent = {width, height, 1};
        imgCi.mipLevels = 1;
        imgCi.arrayLayers = 1;
        imgCi.samples = VK_SAMPLE_COUNT_1_BIT;
        imgCi.tiling = VK_IMAGE_TILING_OPTIMAL;
        imgCi.usage = VK_IMAGE_USAGE_SAMPLED_BIT;
        imgCi.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        imgCi.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;

        VkImage img = VK_NULL_HANDLE;
        res = vkCreateImage(vk.device, &imgCi, nullptr, &img);
        if (res == VK_SUCCESS) {
            uint32_t memIdx = findMemoryType(vk.memProps, ahbProps.memoryTypeBits, 0);
            VkImportAndroidHardwareBufferInfoANDROID importInfo{};
            importInfo.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
            importInfo.buffer = ahb;

            VkMemoryDedicatedAllocateInfo ded{};
            ded.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
            ded.pNext = &importInfo;
            ded.image = img;

            VkMemoryAllocateInfo alloc{};
            alloc.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
            alloc.pNext = &ded;
            alloc.allocationSize = ahbProps.allocationSize;
            alloc.memoryTypeIndex = memIdx;

            VkDeviceMemory mem = VK_NULL_HANDLE;
            if (memIdx != UINT32_MAX && vkAllocateMemory(vk.device, &alloc, nullptr, &mem) == VK_SUCCESS) {
                if (vkBindImageMemory(vk.device, img, mem, 0) == VK_SUCCESS) {
                    ok = true;
                    detailOut = "ZERO_COPY_VKIMAGE_OK vkFormat=" + std::to_string(fmtProps.format)
                              + " extFmt=" + std::to_string(fmtProps.externalFormat);
                }
                vkFreeMemory(vk.device, mem, nullptr);
            }
            vkDestroyImage(vk.device, img, nullptr);
        } else {
            detailOut = "vkCreateImage failed: " + std::to_string(res);
        }
    }

    AHardwareBuffer_release(ahb);
    return ok;
}

} // namespace

std::string probeVulkanAndZeroCopy() {
    VulkanContext vk;
    std::string err;
    if (!initVulkan(vk, err)) {
        return R"({"ok":false,"error":")" + jsonEscape(err) + R"("})";
    }

    bool rgbaImportOk = false;
    bool yuvImportOk = false;
    bool rawBlobImportOk = false;
    std::string rgbaDetail = "extension_missing";
    std::string yuvDetail = "extension_missing";
    std::string rawDetail = "extension_missing";

    if (vk.hasAhbExt) {
        auto pfnGetAhbProps = reinterpret_cast<PFN_vkGetAndroidHardwareBufferPropertiesANDROID>(
            vkGetDeviceProcAddr(vk.device, "vkGetAndroidHardwareBufferPropertiesANDROID"));
        if (pfnGetAhbProps) {
            rgbaImportOk = testAhbImageImport(
                vk, pfnGetAhbProps, 1920, 1080,
                AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
                AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT,
                rgbaDetail);
            yuvImportOk = testAhbImageImport(
                vk, pfnGetAhbProps, 1920, 1080,
                AHARDWAREBUFFER_FORMAT_Y8Cb8Cr8_420,
                AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN,
                yuvDetail);
            rawBlobImportOk = testAhbImageImport(
                vk, pfnGetAhbProps, 16 * 1024 * 1024, 1,
                AHARDWAREBUFFER_FORMAT_BLOB,
                AHARDWAREBUFFER_USAGE_GPU_DATA_BUFFER | AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN,
                rawDetail);
        }
    }

    uint32_t apiMaj = VK_API_VERSION_MAJOR(vk.props.apiVersion);
    uint32_t apiMin = VK_API_VERSION_MINOR(vk.props.apiVersion);
    uint32_t apiPat = VK_API_VERSION_PATCH(vk.props.apiVersion);

    std::ostringstream oss;
    oss << std::fixed << std::setprecision(2)
        << R"({"ok":true,"deviceName":")" << jsonEscape(vk.props.deviceName)
        << R"(","apiVersion":")" << apiMaj << "." << apiMin << "." << apiPat
        << R"(","driverVersion":)" << vk.props.driverVersion
        << R"(,"shaderFloat16":)" << (vk.hasFloat16 ? "true" : "false")
        << R"(,"subgroupSize":)" << vk.subgroupSize
        << R"(,"timestampPeriodNs":)" << vk.props.limits.timestampPeriod
        << R"(,"maxComputeWorkGroupInvocations":)" << vk.props.limits.maxComputeWorkGroupInvocations
        << R"(,"maxStorageBufferRangeMB":)" << (vk.props.limits.maxStorageBufferRange / (1024.0 * 1024.0))
        << R"(,"hasAhbExtension":)" << (vk.hasAhbExt ? "true" : "false")
        << R"(,"zeroCopyTests":{"rgbaOk":)" << (rgbaImportOk ? "true" : "false")
        << R"(,"rgbaDetail":")" << jsonEscape(rgbaDetail)
        << R"(","yuvCameraOk":)" << (yuvImportOk ? "true" : "false")
        << R"(,"yuvDetail":")" << jsonEscape(yuvDetail)
        << R"(","rawBlobBufferOk":)" << (rawBlobImportOk ? "true" : "false")
        << R"(,"rawBlobDetail":")" << jsonEscape(rawDetail)
        << R"("}})";
    return oss.str();
}

std::string runVulkanComputeBenchmark(int32_t width, int32_t height, int32_t iterations) {
    VulkanContext vk;
    std::string err;
    if (!initVulkan(vk, err)) {
        return R"({"ok":false,"error":")" + jsonEscape(err) + R"("})";
    }

    const uint32_t w = static_cast<uint32_t>(std::max(64, width));
    const uint32_t h = static_cast<uint32_t>(std::max(64, height));
    const uint32_t iters = static_cast<uint32_t>(std::clamp(iterations, 5, 120));

    const VkDeviceSize inBytes = static_cast<VkDeviceSize>(w) * h * sizeof(uint16_t);
    const VkDeviceSize outBytes = static_cast<VkDeviceSize>(w) * h * sizeof(uint32_t);

    auto createBuffer = [&](VkDeviceSize size, VkBufferUsageFlags usage, VkMemoryPropertyFlags memFlags,
                            VkBuffer& buf, VkDeviceMemory& mem) -> bool {
        VkBufferCreateInfo bci{};
        bci.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
        bci.size = size;
        bci.usage = usage;
        bci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        if (vkCreateBuffer(vk.device, &bci, nullptr, &buf) != VK_SUCCESS) return false;

        VkMemoryRequirements req{};
        vkGetBufferMemoryRequirements(vk.device, buf, &req);
        uint32_t idx = findMemoryType(vk.memProps, req.memoryTypeBits, memFlags);
        if (idx == UINT32_MAX) {
            idx = findMemoryType(vk.memProps, req.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        }
        if (idx == UINT32_MAX) return false;

        VkMemoryAllocateInfo mai{};
        mai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
        mai.allocationSize = req.size;
        mai.memoryTypeIndex = idx;
        if (vkAllocateMemory(vk.device, &mai, nullptr, &mem) != VK_SUCCESS) return false;
        return vkBindBufferMemory(vk.device, buf, mem, 0) == VK_SUCCESS;
    };

    VkBuffer inBuf = VK_NULL_HANDLE, outBuf = VK_NULL_HANDLE;
    VkDeviceMemory inMem = VK_NULL_HANDLE, outMem = VK_NULL_HANDLE;
    if (!createBuffer(inBytes, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, inBuf, inMem) ||
        !createBuffer(outBytes, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, outBuf, outMem)) {
        if (inBuf) vkDestroyBuffer(vk.device, inBuf, nullptr);
        if (outBuf) vkDestroyBuffer(vk.device, outBuf, nullptr);
        if (inMem) vkFreeMemory(vk.device, inMem, nullptr);
        if (outMem) vkFreeMemory(vk.device, outMem, nullptr);
        return R"({"ok":false,"error":"Failed to allocate Vulkan storage buffers"})";
    }

    VkShaderModuleCreateInfo smCi{};
    smCi.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    smCi.codeSize = kBistaIspBenchSpv_size_bytes;
    smCi.pCode = kBistaIspBenchSpv;
    VkShaderModule shader = VK_NULL_HANDLE;
    vkCreateShaderModule(vk.device, &smCi, nullptr, &shader);

    VkDescriptorSetLayoutBinding bindings[2]{};
    bindings[0].binding = 0;
    bindings[0].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
    bindings[0].descriptorCount = 1;
    bindings[0].stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;
    bindings[1].binding = 1;
    bindings[1].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
    bindings[1].descriptorCount = 1;
    bindings[1].stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;

    VkDescriptorSetLayoutCreateInfo dslCi{};
    dslCi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
    dslCi.bindingCount = 2;
    dslCi.pBindings = bindings;
    VkDescriptorSetLayout dsl = VK_NULL_HANDLE;
    vkCreateDescriptorSetLayout(vk.device, &dslCi, nullptr, &dsl);

    struct PushParams {
        uint32_t width;
        uint32_t height;
        float blackLevel;
        float invWhiteRange;
        float warpSkewX;
        float warpSkewY;
        float gainR;
        float gainB;
    };

    VkPushConstantRange pcr{};
    pcr.stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;
    pcr.offset = 0;
    pcr.size = sizeof(PushParams);

    VkPipelineLayoutCreateInfo plCi{};
    plCi.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
    plCi.setLayoutCount = 1;
    plCi.pSetLayouts = &dsl;
    plCi.pushConstantRangeCount = 1;
    plCi.pPushConstantRanges = &pcr;
    VkPipelineLayout pipeLayout = VK_NULL_HANDLE;
    vkCreatePipelineLayout(vk.device, &plCi, nullptr, &pipeLayout);

    VkComputePipelineCreateInfo cpCi{};
    cpCi.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO;
    cpCi.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    cpCi.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
    cpCi.stage.module = shader;
    cpCi.stage.pName = "main";
    cpCi.layout = pipeLayout;
    VkPipeline pipeline = VK_NULL_HANDLE;
    VkResult pipeRes = vkCreateComputePipelines(vk.device, VK_NULL_HANDLE, 1, &cpCi, nullptr, &pipeline);

    VkDescriptorPoolSize poolSize{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 2};
    VkDescriptorPoolCreateInfo dpCi{};
    dpCi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
    dpCi.maxSets = 1;
    dpCi.poolSizeCount = 1;
    dpCi.pPoolSizes = &poolSize;
    VkDescriptorPool dpool = VK_NULL_HANDLE;
    vkCreateDescriptorPool(vk.device, &dpCi, nullptr, &dpool);

    VkDescriptorSetAllocateInfo dsAi{};
    dsAi.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsAi.descriptorPool = dpool;
    dsAi.descriptorSetCount = 1;
    dsAi.pSetLayouts = &dsl;
    VkDescriptorSet dset = VK_NULL_HANDLE;
    vkAllocateDescriptorSets(vk.device, &dsAi, &dset);

    VkDescriptorBufferInfo dbIn{inBuf, 0, inBytes};
    VkDescriptorBufferInfo dbOut{outBuf, 0, outBytes};
    VkWriteDescriptorSet writes[2]{};
    writes[0].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
    writes[0].dstSet = dset;
    writes[0].dstBinding = 0;
    writes[0].descriptorCount = 1;
    writes[0].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
    writes[0].pBufferInfo = &dbIn;
    writes[1].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
    writes[1].dstSet = dset;
    writes[1].dstBinding = 1;
    writes[1].descriptorCount = 1;
    writes[1].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
    writes[1].pBufferInfo = &dbOut;
    vkUpdateDescriptorSets(vk.device, 2, writes, 0, nullptr);

    VkCommandPoolCreateInfo cmdPoolCi{};
    cmdPoolCi.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    cmdPoolCi.queueFamilyIndex = vk.computeFamily;
    cmdPoolCi.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    VkCommandPool cmdPool = VK_NULL_HANDLE;
    vkCreateCommandPool(vk.device, &cmdPoolCi, nullptr, &cmdPool);

    VkCommandBufferAllocateInfo cbAi{};
    cbAi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    cbAi.commandPool = cmdPool;
    cbAi.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cbAi.commandBufferCount = 1;
    VkCommandBuffer cmd = VK_NULL_HANDLE;
    vkAllocateCommandBuffers(vk.device, &cbAi, &cmd);

    VkQueryPoolCreateInfo qpCi{};
    qpCi.sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO;
    qpCi.queryType = VK_QUERY_TYPE_TIMESTAMP;
    qpCi.queryCount = 2;
    VkQueryPool queryPool = VK_NULL_HANDLE;
    bool hasTimestamps = (vk.props.limits.timestampPeriod > 0.0f) &&
                         (vkCreateQueryPool(vk.device, &qpCi, nullptr, &queryPool) == VK_SUCCESS);

    std::vector<double> gpuMs;
    std::vector<double> wallMs;

    if (pipeRes == VK_SUCCESS) {
        PushParams pc{w, h, 64.0f, 1.0f / 959.0f, 0.35f, -0.22f, 1.85f, 1.42f};
        uint32_t gx = (w + 15) / 16;
        uint32_t gy = (h + 15) / 16;

        // Warm-up + measured iterations
        for (uint32_t i = 0; i < iters + 3; ++i) {
            vkResetCommandBuffer(cmd, 0);
            VkCommandBufferBeginInfo bi{};
            bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
            vkBeginCommandBuffer(cmd, &bi);
            if (hasTimestamps) {
                vkCmdResetQueryPool(cmd, queryPool, 0, 2);
                vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queryPool, 0);
            }
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeLayout, 0, 1, &dset, 0, nullptr);
            vkCmdPushConstants(cmd, pipeLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(pc), &pc);
            vkCmdDispatch(cmd, gx, gy, 1);
            if (hasTimestamps) {
                vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queryPool, 1);
            }
            vkEndCommandBuffer(cmd);

            auto t0 = std::chrono::steady_clock::now();
            VkSubmitInfo si{};
            si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
            si.commandBufferCount = 1;
            si.pCommandBuffers = &cmd;
            vkQueueSubmit(vk.computeQueue, 1, &si, VK_NULL_HANDLE);
            vkQueueWaitIdle(vk.computeQueue);
            auto t1 = std::chrono::steady_clock::now();

            if (i >= 3) {
                wallMs.push_back(std::chrono::duration<double, std::milli>(t1 - t0).count());
                if (hasTimestamps) {
                    uint64_t ts[2]{0, 0};
                    if (vkGetQueryPoolResults(vk.device, queryPool, 0, 2, sizeof(ts), ts, sizeof(uint64_t),
                                              VK_QUERY_RESULT_64_BIT | VK_QUERY_RESULT_WAIT_BIT) == VK_SUCCESS
                        && ts[1] >= ts[0]) {
                        double ms = static_cast<double>(ts[1] - ts[0]) * vk.props.limits.timestampPeriod / 1e6;
                        gpuMs.push_back(ms);
                    }
                }
            }
        }
    }

    if (queryPool) vkDestroyQueryPool(vk.device, queryPool, nullptr);
    vkDestroyCommandPool(vk.device, cmdPool, nullptr);
    vkDestroyDescriptorPool(vk.device, dpool, nullptr);
    if (pipeline) vkDestroyPipeline(vk.device, pipeline, nullptr);
    vkDestroyPipelineLayout(vk.device, pipeLayout, nullptr);
    vkDestroyDescriptorSetLayout(vk.device, dsl, nullptr);
    vkDestroyShaderModule(vk.device, shader, nullptr);
    vkDestroyBuffer(vk.device, inBuf, nullptr);
    vkDestroyBuffer(vk.device, outBuf, nullptr);
    vkFreeMemory(vk.device, inMem, nullptr);
    vkFreeMemory(vk.device, outMem, nullptr);

    auto stats = [](std::vector<double>& v) {
        double avg = 0, minV = 0, p95 = 0, maxV = 0;
        if (!v.empty()) {
            std::sort(v.begin(), v.end());
            for (double x : v) avg += x;
            avg /= static_cast<double>(v.size());
            minV = v.front();
            maxV = v.back();
            p95 = v[std::min(v.size() - 1, (v.size() * 95) / 100)];
        }
        return std::tuple<double, double, double, double>{avg, minV, p95, maxV};
    };

    auto [gpuAvg, gpuMin, gpuP95, gpuMax] = stats(gpuMs);
    auto [wallAvg, wallMin, wallP95, wallMax] = stats(wallMs);
    double effectiveMs = (gpuAvg > 0.01) ? gpuAvg : wallAvg;
    double theoreticalMaxFps = (effectiveMs > 0.01) ? (1000.0 / effectiveMs) : 0.0;

    std::ostringstream oss;
    oss << std::fixed << std::setprecision(3)
        << R"({"ok":)" << (pipeRes == VK_SUCCESS ? "true" : "false")
        << R"(,"gpuName":")" << jsonEscape(vk.props.deviceName)
        << R"(","resolution":")" << w << "x" << h
        << R"(","iterations":)" << iters
        << R"(,"gpuTimestampMs":{"avg":)" << gpuAvg << R"(,"min":)" << gpuMin
        << R"(,"p95":)" << gpuP95 << R"(,"max":)" << gpuMax
        << R"(},"wallClockMs":{"avg":)" << wallAvg << R"(,"min":)" << wallMin
        << R"(,"p95":)" << wallP95 << R"(,"max":)" << wallMax
        << R"(},"theoreticalMaxFps":)" << std::setprecision(1) << theoreticalMaxFps
        << R"(,"meets4k60Budget":)" << (effectiveMs > 0.0 && effectiveMs < 12.0 ? "true" : "false")
        << "}";
    return oss.str();
}

} // namespace bista
