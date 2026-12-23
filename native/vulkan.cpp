// The game loads Vulkan through this file instead of libvulkan.so. A phone reports how its screen is turned and
// expects the game to draw turned too; the game was written for monitors and does not, so the picture came out
// sideways. We tell it the screen is straight and let Android turn the finished picture.
// Android also takes the window away when the player leaves the game for a moment and gives a new one on return. The
// game keeps the surface it got at the start, so every call about that surface is passed on to the newest one.
#include <android/log.h>
#include <dlfcn.h>
#include <string.h>
#include <mutex>
#include <vector>
#include <vulkan/vulkan.h>

static PFN_vkGetInstanceProcAddr realInstance() {
    static auto f = (PFN_vkGetInstanceProcAddr)dlsym(dlopen("libvulkan.so", RTLD_NOW), "vkGetInstanceProcAddr");
    return f;
}
static VkInstance instance;
static VkSurfaceKHR known, current;  // what the game holds, and what is really on screen
static bool lost;
static PFN_vkGetPhysicalDeviceSurfaceSupportKHR support;
static PFN_vkGetPhysicalDeviceSurfaceFormatsKHR formats;
static PFN_vkGetPhysicalDeviceSurfacePresentModesKHR modes;
static PFN_vkCreateSwapchainKHR createSwapchain;
static PFN_vkDestroySurfaceKHR destroySurface;
static PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR capabilities;
static PFN_vkGetDeviceProcAddr deviceProc;
static PFN_vkQueuePresentKHR present;
static PFN_vkAcquireNextImageKHR acquire;

// The game asks for the capabilities right after dropping its old swapchain, so this is where a new surface can go in.
static void renew(VkSurfaceKHR s) {
    if (!known) known = current = s;
    if (!lost || s != known) return;
    static void* sdl = dlopen("libSDL3.so", RTLD_NOW);
    static auto windows = (void** (*)(int*))dlsym(sdl, "SDL_GetWindows");
    static auto create = (bool (*)(void*, VkInstance, const VkAllocationCallbacks*, VkSurfaceKHR*))dlsym(sdl, "SDL_Vulkan_CreateSurface");
    static auto release = (void (*)(void*))dlsym(sdl, "SDL_free");
    if (current) destroySurface(instance, current, nullptr);
    current = VK_NULL_HANDLE;
    void** list = windows(nullptr);
    if (list && list[0] && create(list[0], instance, nullptr, &current)) lost = false;
    release(list);
}
static VkSurfaceKHR now(VkSurfaceKHR s) { return s == known ? current : s; }
static VkResult note(VkResult r) {
    if (r == VK_ERROR_SURFACE_LOST_KHR) lost = true;
    return r;
}

static VKAPI_ATTR VkResult VKAPI_CALL nowSupport(VkPhysicalDevice d, uint32_t q, VkSurfaceKHR s, VkBool32* out) { return support(d, q, now(s), out); }
static VKAPI_ATTR VkResult VKAPI_CALL nowFormats(VkPhysicalDevice d, VkSurfaceKHR s, uint32_t* n, VkSurfaceFormatKHR* out) { return formats(d, now(s), n, out); }
static VKAPI_ATTR VkResult VKAPI_CALL nowModes(VkPhysicalDevice d, VkSurfaceKHR s, uint32_t* n, VkPresentModeKHR* out) { return modes(d, now(s), n, out); }
static VKAPI_ATTR void VKAPI_CALL nowDestroySurface(VkInstance i, VkSurfaceKHR s, const VkAllocationCallbacks* a) {
    if (now(s)) destroySurface(i, now(s), a);
    if (s == known) known = current = VK_NULL_HANDLE;
}
static VKAPI_ATTR VkResult VKAPI_CALL nowCreateSwapchain(VkDevice d, const VkSwapchainCreateInfoKHR* info, const VkAllocationCallbacks* a, VkSwapchainKHR* out) {
    VkSwapchainCreateInfoKHR copy = *info;
    copy.surface = now(info->surface);
    if (!copy.surface) return VK_ERROR_SURFACE_LOST_KHR;
    return note(createSwapchain(d, &copy, a, out));
}

static VKAPI_ATTR VkResult VKAPI_CALL straightCapabilities(VkPhysicalDevice d, VkSurfaceKHR s, VkSurfaceCapabilitiesKHR* out) {
    renew(s);
    if (!now(s)) return VK_ERROR_SURFACE_LOST_KHR;
    VkResult r = note(capabilities(d, now(s), out));
    out->currentTransform = VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR;
    return r;
}
// Android calls every such frame "suboptimal", which the game would answer by rebuilding its swapchain each frame.
// A lost surface becomes "out of date", which the game knows how to handle: it asks again and gets the new one.
static VkResult fine(VkResult r) {
    note(r);
    return r == VK_SUBOPTIMAL_KHR ? VK_SUCCESS : r == VK_ERROR_SURFACE_LOST_KHR ? VK_ERROR_OUT_OF_DATE_KHR : r;
}
static VKAPI_ATTR VkResult VKAPI_CALL finePresent(VkQueue q, const VkPresentInfoKHR* info) { return fine(present(q, info)); }
static VKAPI_ATTR VkResult VKAPI_CALL fineAcquire(VkDevice d, VkSwapchainKHR s, uint64_t t, VkSemaphore sem, VkFence f, uint32_t* i) {
    return fine(acquire(d, s, t, sem, f, i));
}

// From 26.4 on the game names every Vulkan object for debugging tools whenever the phone offers it. Players gain
// nothing from it and some drivers crash on it (the emulator's does), so the game is not told about it.
static PFN_vkEnumerateInstanceExtensionProperties extensions;
static VKAPI_ATTR VkResult VKAPI_CALL quietExtensions(const char* layer, uint32_t* n, VkExtensionProperties* out) {
    VkResult r = extensions(layer, n, out);
    for (uint32_t i = 0; out && i < *n; i++) {
        if (!strcmp(out[i].extensionName, VK_EXT_DEBUG_UTILS_EXTENSION_NAME)) strcpy(out[i].extensionName, "hidden");
    }
    return r;
}

// Cheaper phones and tablets (Mali-G57) lack two things the game refuses to start without, though it can do without them:
// - VK_EXT_vertex_attribute_divisor: the game only ever asks for a step of 1, which is what Vulkan does anyway;
// - multiDrawIndirect: many draws in one call, which are the same as that many calls with one draw.
// So the game is told they are there, the driver is not asked for them, and the two calls below make up for it.
static bool ownDivisor, ownMulti;
static PFN_vkEnumerateDeviceExtensionProperties deviceExtensions;
static PFN_vkGetPhysicalDeviceFeatures2 features2;
static PFN_vkCreateDevice createDevice;
static PFN_vkCreateGraphicsPipelines createPipelines;
static PFN_vkCmdDrawIndirect drawIndirect;
static PFN_vkCmdDrawIndexedIndirect drawIndexedIndirect;

static void learn(VkPhysicalDevice d) {
    static std::once_flag once;
    std::call_once(once, [d] {
        auto list = (PFN_vkEnumerateDeviceExtensionProperties)realInstance()(instance, "vkEnumerateDeviceExtensionProperties");
        uint32_t n = 0;
        list(d, nullptr, &n, nullptr);
        std::vector<VkExtensionProperties> all(n);
        list(d, nullptr, &n, all.data());
        ownDivisor = true;
        for (auto& e : all) if (!strcmp(e.extensionName, VK_EXT_VERTEX_ATTRIBUTE_DIVISOR_EXTENSION_NAME)) ownDivisor = false;
        VkPhysicalDeviceFeatures f;
        ((PFN_vkGetPhysicalDeviceFeatures)realInstance()(instance, "vkGetPhysicalDeviceFeatures"))(d, &f);
        ownMulti = !f.multiDrawIndirect;
        if (ownDivisor || ownMulti) __android_log_print(ANDROID_LOG_INFO, "SlashGame", "Vulkan: we make up for%s%s", ownDivisor ? " vertex_attribute_divisor" : "", ownMulti ? " multiDrawIndirect" : "");
    });
}
static VKAPI_ATTR VkResult VKAPI_CALL fullExtensions(VkPhysicalDevice d, const char* layer, uint32_t* n, VkExtensionProperties* out) {
    learn(d);
    if (layer || !ownDivisor) return deviceExtensions(d, layer, n, out);
    uint32_t real = 0;
    VkResult r = deviceExtensions(d, nullptr, &real, nullptr);
    if (r != VK_SUCCESS) return r;
    if (!out) { *n = real + 1; return r; }
    std::vector<VkExtensionProperties> all(real);
    r = deviceExtensions(d, nullptr, &real, all.data());
    if (r < 0) return r;
    all.resize(real);
    all.push_back({VK_EXT_VERTEX_ATTRIBUTE_DIVISOR_EXTENSION_NAME, VK_EXT_VERTEX_ATTRIBUTE_DIVISOR_SPEC_VERSION});
    bool fits = *n >= all.size();
    if (fits) *n = (uint32_t)all.size();
    memcpy(out, all.data(), *n * sizeof *out);
    return fits ? VK_SUCCESS : VK_INCOMPLETE;
}
static VKAPI_ATTR void VKAPI_CALL fullFeatures(VkPhysicalDevice d, VkPhysicalDeviceFeatures2* out) {
    learn(d);
    features2(d, out);
    if (ownMulti) out->features.multiDrawIndirect = VK_TRUE;
    for (auto* s = (VkBaseOutStructure*)out->pNext; ownDivisor && s; s = s->pNext) {
        if (s->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VERTEX_ATTRIBUTE_DIVISOR_FEATURES_EXT) ((VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT*)s)->vertexAttributeInstanceRateDivisor = VK_TRUE;
    }
}
static VKAPI_ATTR VkResult VKAPI_CALL plainDevice(VkPhysicalDevice d, const VkDeviceCreateInfo* info, const VkAllocationCallbacks* a, VkDevice* out) {
    learn(d);
    VkDeviceCreateInfo copy = *info;
    std::vector<const char*> names;
    for (uint32_t i = 0; i < info->enabledExtensionCount; i++) {
        if (!ownDivisor || strcmp(info->ppEnabledExtensionNames[i], VK_EXT_VERTEX_ATTRIBUTE_DIVISOR_EXTENSION_NAME)) names.push_back(info->ppEnabledExtensionNames[i]);
    }
    copy.enabledExtensionCount = (uint32_t)names.size();
    copy.ppEnabledExtensionNames = names.data();
    VkPhysicalDeviceFeatures plain;
    if (ownMulti && info->pEnabledFeatures) {
        plain = *info->pEnabledFeatures;
        plain.multiDrawIndirect = VK_FALSE;
        copy.pEnabledFeatures = &plain;
    }
    // the list of wishes is the game's own: changed for this one call and put back
    VkPhysicalDeviceFeatures2* wish = nullptr;
    VkBaseOutStructure *before = (VkBaseOutStructure*)&copy, *from = nullptr, *divisor = nullptr;
    VkBool32 was = VK_FALSE;
    for (auto* s = (VkBaseOutStructure*)copy.pNext; s; s = s->pNext) {
        if (ownMulti && s->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2) {
            wish = (VkPhysicalDeviceFeatures2*)s;
            was = wish->features.multiDrawIndirect;
            wish->features.multiDrawIndirect = VK_FALSE;
        }
        if (ownDivisor && s->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VERTEX_ATTRIBUTE_DIVISOR_FEATURES_EXT) {
            from = before;
            divisor = s;
        }
        before = s;
    }
    if (divisor) from->pNext = divisor->pNext;
    VkResult r = createDevice(d, &copy, a, out);
    if (divisor) from->pNext = divisor;
    if (wish) wish->features.multiDrawIndirect = was;
    return r;
}
static VKAPI_ATTR VkResult VKAPI_CALL plainPipelines(VkDevice d, VkPipelineCache c, uint32_t n, const VkGraphicsPipelineCreateInfo* infos, const VkAllocationCallbacks* a, VkPipeline* out) {
    std::vector<VkGraphicsPipelineCreateInfo> copy(infos, infos + n);
    std::vector<VkPipelineVertexInputStateCreateInfo> inputs(n);
    for (uint32_t i = 0; i < n; i++) {
        if (!copy[i].pVertexInputState) continue;
        inputs[i] = *copy[i].pVertexInputState;
        auto* s = (const VkPipelineVertexInputDivisorStateCreateInfoEXT*)inputs[i].pNext;
        if (!s || s->sType != VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_DIVISOR_STATE_CREATE_INFO_EXT) continue;
        for (uint32_t j = 0; j < s->vertexBindingDivisorCount; j++) {
            // shortcut: other steps draw wrong, only a mod could ask for one; write the values out per copy when one does
            if (s->pVertexBindingDivisors[j].divisor != 1) __android_log_print(ANDROID_LOG_WARN, "SlashGame", "Vulkan: this device cannot step by %u", s->pVertexBindingDivisors[j].divisor);
        }
        inputs[i].pNext = s->pNext;
        copy[i].pVertexInputState = &inputs[i];
    }
    return createPipelines(d, c, n, copy.data(), a, out);
}
static VKAPI_ATTR void VKAPI_CALL eachIndirect(VkCommandBuffer c, VkBuffer b, VkDeviceSize at, uint32_t n, uint32_t stride) {
    for (uint32_t i = 0; i < n; i++) drawIndirect(c, b, at + (VkDeviceSize)i * stride, 1, stride);
}
static VKAPI_ATTR void VKAPI_CALL eachIndexedIndirect(VkCommandBuffer c, VkBuffer b, VkDeviceSize at, uint32_t n, uint32_t stride) {
    for (uint32_t i = 0; i < n; i++) drawIndexedIndirect(c, b, at + (VkDeviceSize)i * stride, 1, stride);
}

#define SWAP(call, keep, ours) if (real && !strcmp(name, call)) { keep = (decltype(keep))real; return (PFN_vkVoidFunction)ours; }
static VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL ourDeviceProc(VkDevice d, const char* name) {
    auto real = deviceProc(d, name);
    SWAP("vkCreateSwapchainKHR", createSwapchain, nowCreateSwapchain)
    SWAP("vkQueuePresentKHR", present, finePresent)
    SWAP("vkAcquireNextImageKHR", acquire, fineAcquire)
    if (ownDivisor) SWAP("vkCreateGraphicsPipelines", createPipelines, plainPipelines)
    if (ownMulti) SWAP("vkCmdDrawIndirect", drawIndirect, eachIndirect)
    if (ownMulti) SWAP("vkCmdDrawIndexedIndirect", drawIndexedIndirect, eachIndexedIndirect)
    return real;
}
extern "C" __attribute__((visibility("default"))) VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance i, const char* name) {
    auto real = realInstance()(i, name);
    if (i) instance = i;
    SWAP("vkEnumerateInstanceExtensionProperties", extensions, quietExtensions)
    SWAP("vkEnumerateDeviceExtensionProperties", deviceExtensions, fullExtensions)
    SWAP("vkGetPhysicalDeviceFeatures2", features2, fullFeatures)
    SWAP("vkGetPhysicalDeviceFeatures2KHR", features2, fullFeatures)
    SWAP("vkCreateDevice", createDevice, plainDevice)
    SWAP("vkGetPhysicalDeviceSurfaceSupportKHR", support, nowSupport)
    SWAP("vkGetPhysicalDeviceSurfaceFormatsKHR", formats, nowFormats)
    SWAP("vkGetPhysicalDeviceSurfacePresentModesKHR", modes, nowModes)
    SWAP("vkDestroySurfaceKHR", destroySurface, nowDestroySurface)
    SWAP("vkGetPhysicalDeviceSurfaceCapabilitiesKHR", capabilities, straightCapabilities)
    SWAP("vkGetDeviceProcAddr", deviceProc, ourDeviceProc)
    return real;
}
