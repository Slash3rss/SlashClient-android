// Emulator only: the Android emulator's Vulkan lacks VK_KHR_push_descriptor, which the game needs. This layer
// offers it by writing every push into an ordinary descriptor set.
// shortcut: sets are reused after 16 pools of 4096 without waiting for the GPU, good enough for testing only.
#include <vulkan/vulkan.h>
#include <vulkan/vk_layer.h>
#include <string.h>
#include <mutex>
#include <unordered_map>
#include <vector>

#define EXPORT extern "C" __attribute__((visibility("default")))
static const char* NAME = "VK_LAYER_SLASH_push";
static const char* EXT = VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME;
static PFN_vkGetInstanceProcAddr nextGIPA;
static PFN_vkGetDeviceProcAddr nextGDPA;
static VkInstance instance;
static VkDevice device;
static std::mutex lock;
static std::unordered_map<VkPipelineLayout, std::vector<VkDescriptorSetLayout>> layouts;
static std::vector<VkDescriptorPool> pools;
static size_t pool, used;
#define DEV(name) ((PFN_##name)nextGDPA(device, #name))
#define INST(name) ((PFN_##name)nextGIPA(instance, #name))

static VKAPI_ATTR VkResult VKAPI_CALL CreateInstance(const VkInstanceCreateInfo* info, const VkAllocationCallbacks* a, VkInstance* out) {
    auto* chain = (VkLayerInstanceCreateInfo*)info->pNext;
    while (chain && !(chain->sType == VK_STRUCTURE_TYPE_LOADER_INSTANCE_CREATE_INFO && chain->function == VK_LAYER_LINK_INFO)) chain = (VkLayerInstanceCreateInfo*)chain->pNext;
    if (!chain) return VK_ERROR_INITIALIZATION_FAILED;
    nextGIPA = chain->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    chain->u.pLayerInfo = chain->u.pLayerInfo->pNext;
    VkResult r = ((PFN_vkCreateInstance)nextGIPA(nullptr, "vkCreateInstance"))(info, a, out);
    if (r == VK_SUCCESS) instance = *out;
    return r;
}

static VKAPI_ATTR VkResult VKAPI_CALL CreateDevice(VkPhysicalDevice p, const VkDeviceCreateInfo* info, const VkAllocationCallbacks* a, VkDevice* out) {
    auto* chain = (VkLayerDeviceCreateInfo*)info->pNext;
    while (chain && !(chain->sType == VK_STRUCTURE_TYPE_LOADER_DEVICE_CREATE_INFO && chain->function == VK_LAYER_LINK_INFO)) chain = (VkLayerDeviceCreateInfo*)chain->pNext;
    if (!chain) return VK_ERROR_INITIALIZATION_FAILED;
    auto gipa = chain->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    nextGDPA = chain->u.pLayerInfo->pfnNextGetDeviceProcAddr;
    chain->u.pLayerInfo = chain->u.pLayerInfo->pNext;
    std::vector<const char*> names;
    for (uint32_t i = 0; i < info->enabledExtensionCount; i++)
        if (strcmp(info->ppEnabledExtensionNames[i], EXT)) names.push_back(info->ppEnabledExtensionNames[i]);
    VkDeviceCreateInfo copy = *info;
    copy.enabledExtensionCount = (uint32_t)names.size();
    copy.ppEnabledExtensionNames = names.data();
    VkResult r = ((PFN_vkCreateDevice)gipa(instance, "vkCreateDevice"))(p, &copy, a, out);
    if (r == VK_SUCCESS) { device = *out; pools.clear(); pool = used = 0; }
    return r;
}

static VKAPI_ATTR VkResult VKAPI_CALL EnumDeviceExt(VkPhysicalDevice p, const char* layer, uint32_t* count, VkExtensionProperties* out) {
    if (layer && !strcmp(layer, NAME)) { *count = 0; return VK_SUCCESS; }
    auto next = INST(vkEnumerateDeviceExtensionProperties);
    uint32_t n = 0;
    next(p, layer, &n, nullptr);
    std::vector<VkExtensionProperties> all(n);
    next(p, layer, &n, all.data());
    all.resize(n);
    VkExtensionProperties mine{};
    strcpy(mine.extensionName, EXT);
    mine.specVersion = 2;
    all.push_back(mine);
    if (!out) { *count = (uint32_t)all.size(); return VK_SUCCESS; }
    bool fits = *count >= all.size();
    if (fits) *count = (uint32_t)all.size();
    memcpy(out, all.data(), *count * sizeof mine);
    return fits ? VK_SUCCESS : VK_INCOMPLETE;
}

static VKAPI_ATTR void VKAPI_CALL Props2(VkPhysicalDevice p, VkPhysicalDeviceProperties2* out) {
    INST(vkGetPhysicalDeviceProperties2)(p, out);
    for (auto* s = (VkBaseOutStructure*)out->pNext; s; s = s->pNext)
        if (s->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PUSH_DESCRIPTOR_PROPERTIES_KHR) ((VkPhysicalDevicePushDescriptorPropertiesKHR*)s)->maxPushDescriptors = 32;
}

static VKAPI_ATTR VkResult VKAPI_CALL CreateSetLayout(VkDevice d, const VkDescriptorSetLayoutCreateInfo* info, const VkAllocationCallbacks* a, VkDescriptorSetLayout* out) {
    VkDescriptorSetLayoutCreateInfo copy = *info;
    copy.flags &= ~VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR;
    return DEV(vkCreateDescriptorSetLayout)(d, &copy, a, out);
}

static VKAPI_ATTR VkResult VKAPI_CALL CreatePipelineLayout(VkDevice d, const VkPipelineLayoutCreateInfo* info, const VkAllocationCallbacks* a, VkPipelineLayout* out) {
    VkResult r = DEV(vkCreatePipelineLayout)(d, info, a, out);
    std::lock_guard<std::mutex> g(lock);
    if (r == VK_SUCCESS) layouts[*out].assign(info->pSetLayouts, info->pSetLayouts + info->setLayoutCount);
    return r;
}

static VKAPI_ATTR void VKAPI_CALL Push(VkCommandBuffer cmd, VkPipelineBindPoint point, VkPipelineLayout layout, uint32_t index, uint32_t count, const VkWriteDescriptorSet* writes) {
    std::lock_guard<std::mutex> g(lock);
    if (pools.empty()) {
        std::vector<VkDescriptorPoolSize> sizes;
        for (int t = VK_DESCRIPTOR_TYPE_SAMPLER; t <= VK_DESCRIPTOR_TYPE_STORAGE_BUFFER; t++) sizes.push_back({(VkDescriptorType)t, 4096 * 8});
        VkDescriptorPoolCreateInfo info{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, nullptr, 0, 4096, (uint32_t)sizes.size(), sizes.data()};
        pools.resize(16);
        for (auto& p : pools) DEV(vkCreateDescriptorPool)(device, &info, nullptr, &p);
    }
    if (used == 4096) {
        used = 0;
        pool = (pool + 1) % pools.size();
        DEV(vkResetDescriptorPool)(device, pools[pool], 0);
    }
    used++;
    VkDescriptorSet set;
    VkDescriptorSetAllocateInfo info{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, nullptr, pools[pool], 1, &layouts[layout][index]};
    if (DEV(vkAllocateDescriptorSets)(device, &info, &set) != VK_SUCCESS) return;
    std::vector<VkWriteDescriptorSet> copy(writes, writes + count);
    for (auto& w : copy) w.dstSet = set;
    DEV(vkUpdateDescriptorSets)(device, count, copy.data(), 0, nullptr);
    DEV(vkCmdBindDescriptorSets)(cmd, point, layout, index, 1, &set, 0, nullptr);
}

static PFN_vkVoidFunction mine(const char* n) {
#define F(name, fn) if (!strcmp(n, name)) return (PFN_vkVoidFunction)fn
    F("vkCreateDevice", CreateDevice);
    F("vkCreateInstance", CreateInstance);
    F("vkEnumerateDeviceExtensionProperties", EnumDeviceExt);
    F("vkGetPhysicalDeviceProperties2", Props2);
    F("vkCreateDescriptorSetLayout", CreateSetLayout);
    F("vkCreatePipelineLayout", CreatePipelineLayout);
    F("vkCmdPushDescriptorSetKHR", Push);
    return nullptr;
}
EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetDeviceProcAddr(VkDevice d, const char* n) {
    if (!strcmp(n, "vkGetDeviceProcAddr")) return (PFN_vkVoidFunction)vkGetDeviceProcAddr;
    auto f = mine(n);
    return f ? f : nextGDPA(d, n);
}
EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance i, const char* n) {
    if (!strcmp(n, "vkGetInstanceProcAddr")) return (PFN_vkVoidFunction)vkGetInstanceProcAddr;
    if (!strcmp(n, "vkGetDeviceProcAddr")) return (PFN_vkVoidFunction)vkGetDeviceProcAddr;
    auto f = mine(n);
    return f ? f : nextGIPA ? nextGIPA(i, n) : nullptr;
}
static VkResult describe(uint32_t* count, VkLayerProperties* out) {
    if (out && *count) {
        *out = {};
        strcpy(out->layerName, NAME);
        out->specVersion = VK_API_VERSION_1_3;
        out->implementationVersion = 1;
    }
    *count = 1;
    return VK_SUCCESS;
}
EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateInstanceLayerProperties(uint32_t* c, VkLayerProperties* o) { return describe(c, o); }
EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateDeviceLayerProperties(VkPhysicalDevice, uint32_t* c, VkLayerProperties* o) { return describe(c, o); }
EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateInstanceExtensionProperties(const char*, uint32_t* c, VkExtensionProperties*) { *c = 0; return VK_SUCCESS; }
EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateDeviceExtensionProperties(VkPhysicalDevice p, const char* l, uint32_t* c, VkExtensionProperties* o) { return EnumDeviceExt(p, l, c, o); }
