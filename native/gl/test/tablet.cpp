// A stand-in for the phone's libvulkan.so that hides everything the Mali-G57 tablet does not have, so that the emulator
// answers like the tablet. libslashgl.so takes it when SLASHGL_VULKAN names it. It copies what the tablet
// says it can do, not the mistakes of its driver.
#include <dlfcn.h>
#include <string.h>
#include <string>
#include <vector>
#include <vulkan/vulkan.h>

static PFN_vkGetInstanceProcAddr real = (PFN_vkGetInstanceProcAddr)dlsym(dlopen("/system/lib64/libvulkan.so", RTLD_NOW), "vkGetInstanceProcAddr");
static VkInstance instance;
template <class T> static T call(const char* name) { return (T)real(instance, name); }
// in vk-tablet.json but not on the list; the rest of what the emulator offers the tablet has too
static const char* missing[] = {"VK_EXT_color_write_enable", "VK_EXT_depth_clip_enable", "VK_EXT_vertex_attribute_divisor", "VK_KHR_pipeline_executable_properties", "VK_KHR_line_rasterization", "VK_NV_shader_subgroup_partitioned"};

static void cut(VkPhysicalDeviceFeatures& f) {
    f.alphaToOne = f.depthBounds = f.dualSrcBlend = f.fillModeNonSolid = f.inheritedQueries = f.logicOp = f.multiDrawIndirect = f.multiViewport = VK_FALSE;
    f.pipelineStatisticsQuery = f.shaderClipDistance = f.shaderCullDistance = f.shaderFloat64 = f.shaderInt64 = f.shaderResourceMinLod = VK_FALSE;
    f.shaderResourceResidency = f.shaderStorageImageMultisample = f.shaderTessellationAndGeometryPointSize = f.textureCompressionBC = VK_FALSE;
    f.variableMultisampleRate = f.vertexPipelineStoresAndAtomics = f.wideLines = VK_FALSE;
}
static VKAPI_ATTR void VKAPI_CALL features(VkPhysicalDevice d, VkPhysicalDeviceFeatures* f) {
    call<PFN_vkGetPhysicalDeviceFeatures>("vkGetPhysicalDeviceFeatures")(d, f);
    cut(*f);
}
static VKAPI_ATTR void VKAPI_CALL features2(VkPhysicalDevice d, VkPhysicalDeviceFeatures2* f) {
    call<PFN_vkGetPhysicalDeviceFeatures2>("vkGetPhysicalDeviceFeatures2")(d, f);
    cut(f->features);
    for (auto* s = (VkBaseOutStructure*)f->pNext; s; s = s->pNext) {
        if (s->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES) ((VkPhysicalDeviceVulkan11Features*)s)->multiviewGeometryShader = VK_FALSE;
        if (s->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES) {
            auto* v = (VkPhysicalDeviceVulkan12Features*)s;
            v->drawIndirectCount = v->samplerFilterMinmax = v->shaderBufferInt64Atomics = v->shaderSharedInt64Atomics = v->shaderOutputLayer = VK_FALSE;
        }
    }
}
static VKAPI_ATTR void VKAPI_CALL properties2(VkPhysicalDevice d, VkPhysicalDeviceProperties2* p) {
    call<PFN_vkGetPhysicalDeviceProperties2>("vkGetPhysicalDeviceProperties2")(d, p);
    p->properties.limits.maxPerStageDescriptorUniformBuffers = 36;
    p->properties.limits.maxBoundDescriptorSets = 7;
    strcpy(p->properties.deviceName, "like Mali-G57");
}
static VKAPI_ATTR VkResult VKAPI_CALL extensions(VkPhysicalDevice d, const char* layer, uint32_t* n, VkExtensionProperties* out) {
    auto list = call<PFN_vkEnumerateDeviceExtensionProperties>("vkEnumerateDeviceExtensionProperties");
    uint32_t count = 0;
    list(d, layer, &count, nullptr);
    std::vector<VkExtensionProperties> all(count), kept;
    list(d, layer, &count, all.data());
    for (auto& e : all) {
        bool hide = false;
        for (auto* m : missing) hide |= !strcmp(m, e.extensionName);
        if (!hide) kept.push_back(e);
    }
    if (out) memcpy(out, kept.data(), sizeof *out * (*n < kept.size() ? *n : kept.size()));
    if (!out || *n > kept.size()) *n = kept.size();
    return VK_SUCCESS;
}
// asking for something the tablet lacks fails here as it would there
static VKAPI_ATTR VkResult VKAPI_CALL device(VkPhysicalDevice d, const VkDeviceCreateInfo* info, const VkAllocationCallbacks* a, VkDevice* out) {
    for (uint32_t i = 0; i < info->enabledExtensionCount; i++) for (auto* m : missing) if (!strcmp(m, info->ppEnabledExtensionNames[i])) return VK_ERROR_EXTENSION_NOT_PRESENT;
    const VkPhysicalDeviceFeatures* asked = info->pEnabledFeatures;
    for (auto* s = (const VkBaseInStructure*)info->pNext; s; s = s->pNext) if (s->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2) asked = &((const VkPhysicalDeviceFeatures2*)s)->features;
    if (asked) {
        VkPhysicalDeviceFeatures less = *asked;
        cut(less);
        if (memcmp(&less, asked, sizeof less)) return VK_ERROR_FEATURE_NOT_PRESENT;
    }
    return call<PFN_vkCreateDevice>("vkCreateDevice")(d, info, a, out);
}
extern "C" __attribute__((visibility("default"))) VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance i, const char* name) {
    if (i) instance = i;
    std::string n = name;
    if (n == "vkGetPhysicalDeviceFeatures") return (PFN_vkVoidFunction)features;
    if (n == "vkGetPhysicalDeviceFeatures2" || n == "vkGetPhysicalDeviceFeatures2KHR") return (PFN_vkVoidFunction)features2;
    if (n == "vkGetPhysicalDeviceProperties2" || n == "vkGetPhysicalDeviceProperties2KHR") return (PFN_vkVoidFunction)properties2;
    if (n == "vkEnumerateDeviceExtensionProperties") return (PFN_vkVoidFunction)extensions;
    if (n == "vkCreateDevice") return (PFN_vkVoidFunction)device;
    if (n == "vkGetInstanceProcAddr") return (PFN_vkVoidFunction)vkGetInstanceProcAddr;
    return real(i, name);
}
extern "C" __attribute__((visibility("default"))) VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetDeviceProcAddr(VkDevice d, const char* name) {
    return call<PFN_vkGetDeviceProcAddr>("vkGetDeviceProcAddr")(d, name);
}
