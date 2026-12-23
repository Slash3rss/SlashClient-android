// The game loads Vulkan through this file instead of libvulkan.so. A phone reports how its screen is turned and
// expects the game to draw turned too; the game was written for monitors and does not, so the picture came out
// sideways. We tell it the screen is straight and let Android turn the finished picture.
// Android also takes the window away when the player leaves the game for a moment and gives a new one on return. The
// game keeps the surface it got at the start, so every call about that surface is passed on to the newest one.
#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <atomic>
#include <mutex>
#include <unordered_map>
#include <vector>
#include <vulkan/vulkan.h>

// Android's Vulkan. On Adreno phones whose own driver is too old for the game (Driver.kt decides) it gets Mesa's
// Turnip to draw with, which libadrenotools slips in for this process alone.
static void* openVulkan() {
    if (const char* libs = getenv("SLASH_DRIVER")) {
        auto open = (void* (*)(int, int, const char*, const char*, const char*, const char*, const char*, void**))dlsym(dlopen("libadrenotools.so", RTLD_NOW), "adrenotools_open_libvulkan");
        void* own = open ? open(RTLD_NOW, 1 /* ADRENOTOOLS_DRIVER_CUSTOM */, nullptr, libs, libs, "libvulkan_freedreno.so", nullptr, nullptr) : nullptr;
        __android_log_print(ANDROID_LOG_INFO, "SlashGame", "Vulkan: our own Adreno driver %s", own ? "opened" : dlerror());
        if (own) return own;
    }
    return dlopen("libvulkan.so", RTLD_NOW);
}
static PFN_vkGetInstanceProcAddr realInstance() {
    static auto f = (PFN_vkGetInstanceProcAddr)dlsym(openVulkan(), "vkGetInstanceProcAddr");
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
// The benchmark: how long each frame took, in microseconds, while it asks for it.
static std::mutex framesLock;
static std::vector<int> frames;
static std::atomic<bool> counting;
static int64_t lastFrame;
static void countFrame() {
    if (!counting) return;
    timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    int64_t now = t.tv_sec * 1000000LL + t.tv_nsec / 1000;
    std::lock_guard<std::mutex> g(framesLock);
    if (lastFrame) frames.push_back((int)(now - lastFrame));
    lastFrame = now;
}
/** Kotlin's Game.frames: true starts counting anew, false ends it and gives the times. */
extern "C" JNIEXPORT jintArray JNICALL Java_pl_slashclient_launcher_Game_frames(JNIEnv* env, jclass, jboolean on) {
    std::lock_guard<std::mutex> g(framesLock);
    counting = on;
    if (on) {
        frames.clear();
        lastFrame = 0;
    }
    jintArray out = env->NewIntArray((jsize)frames.size());
    env->SetIntArrayRegion(out, 0, (jsize)frames.size(), frames.data());
    return out;
}
static VKAPI_ATTR VkResult VKAPI_CALL finePresent(VkQueue q, const VkPresentInfoKHR* info) {
    countFrame();
    return fine(present(q, info));
}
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

// Cheaper phones and tablets (Mali-G57) lack a few things the game refuses to start without, though it can do without them:
// - VK_EXT_vertex_attribute_divisor: the game only ever asks for a step of 1, which is what Vulkan does anyway;
// - multiDrawIndirect: many draws in one call, which are the same as that many calls with one draw.
// - VK_KHR_push_descriptor (only 26.3 asks for it): what a draw reads, given right in the list of commands. We write it
//   into an ordinary descriptor set instead.
// - fillModeNonSolid (only 26.2 insists on it): surfaces drawn as wires, which only its debugging does. They come out filled.
// So the game is told they are there, the driver is not asked for them, and the calls below make up for it.
static bool ownDivisor, ownMulti, ownPush, ownFill;
static PFN_vkGetPhysicalDeviceProperties2 properties2;
static PFN_vkCreateDescriptorSetLayout createSetLayout;
static PFN_vkCreatePipelineLayout createPipelineLayout;
static PFN_vkBeginCommandBuffer begin;
static PFN_vkFreeCommandBuffers freeCommands;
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
        ownDivisor = ownPush = true;
        for (auto& e : all) {
            if (!strcmp(e.extensionName, VK_EXT_VERTEX_ATTRIBUTE_DIVISOR_EXTENSION_NAME)) ownDivisor = false;
            if (!strcmp(e.extensionName, VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME)) ownPush = false;
        }
        VkPhysicalDeviceFeatures f;
        ((PFN_vkGetPhysicalDeviceFeatures)realInstance()(instance, "vkGetPhysicalDeviceFeatures"))(d, &f);
        ownMulti = !f.multiDrawIndirect;
        ownFill = !f.fillModeNonSolid && getenv("SLASH_GLFW"); // set by native/glfw; the newer versions do without
        if (ownDivisor || ownMulti || ownPush || ownFill) __android_log_print(ANDROID_LOG_INFO, "SlashGame", "Vulkan: we make up for%s%s%s%s", ownDivisor ? " vertex_attribute_divisor" : "", ownMulti ? " multiDrawIndirect" : "", ownPush ? " push_descriptor" : "", ownFill ? " fillModeNonSolid" : "");
    });
}
static VKAPI_ATTR VkResult VKAPI_CALL fullExtensions(VkPhysicalDevice d, const char* layer, uint32_t* n, VkExtensionProperties* out) {
    learn(d);
    if (layer || !ownDivisor && !ownPush) return deviceExtensions(d, layer, n, out);
    uint32_t real = 0;
    VkResult r = deviceExtensions(d, nullptr, &real, nullptr);
    if (r != VK_SUCCESS) return r;
    if (!out) { *n = real + ownDivisor + ownPush; return r; }
    std::vector<VkExtensionProperties> all(real);
    r = deviceExtensions(d, nullptr, &real, all.data());
    if (r < 0) return r;
    all.resize(real);
    if (ownPush) all.push_back({VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME, VK_KHR_PUSH_DESCRIPTOR_SPEC_VERSION});
    if (ownDivisor) all.push_back({VK_EXT_VERTEX_ATTRIBUTE_DIVISOR_EXTENSION_NAME, VK_EXT_VERTEX_ATTRIBUTE_DIVISOR_SPEC_VERSION});
    bool fits = *n >= all.size();
    if (fits) *n = (uint32_t)all.size();
    memcpy(out, all.data(), *n * sizeof *out);
    return fits ? VK_SUCCESS : VK_INCOMPLETE;
}
static VKAPI_ATTR void VKAPI_CALL fullFeatures(VkPhysicalDevice d, VkPhysicalDeviceFeatures2* out) {
    learn(d);
    features2(d, out);
    if (ownMulti) out->features.multiDrawIndirect = VK_TRUE;
    if (ownFill) out->features.fillModeNonSolid = VK_TRUE;
    for (auto* s = (VkBaseOutStructure*)out->pNext; ownDivisor && s; s = s->pNext) {
        if (s->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VERTEX_ATTRIBUTE_DIVISOR_FEATURES_EXT) ((VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT*)s)->vertexAttributeInstanceRateDivisor = VK_TRUE;
    }
}
static VKAPI_ATTR VkResult VKAPI_CALL plainDevice(VkPhysicalDevice d, const VkDeviceCreateInfo* info, const VkAllocationCallbacks* a, VkDevice* out) {
    learn(d);
    VkDeviceCreateInfo copy = *info;
    std::vector<const char*> names;
    for (uint32_t i = 0; i < info->enabledExtensionCount; i++) {
        const char* name = info->ppEnabledExtensionNames[i];
        if (ownDivisor && !strcmp(name, VK_EXT_VERTEX_ATTRIBUTE_DIVISOR_EXTENSION_NAME) || ownPush && !strcmp(name, VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME)) continue;
        names.push_back(name);
    }
    copy.enabledExtensionCount = (uint32_t)names.size();
    copy.ppEnabledExtensionNames = names.data();
    VkPhysicalDeviceFeatures plain;
    if ((ownMulti || ownFill) && info->pEnabledFeatures) {
        plain = *info->pEnabledFeatures;
        if (ownMulti) plain.multiDrawIndirect = VK_FALSE;
        if (ownFill) plain.fillModeNonSolid = VK_FALSE;
        copy.pEnabledFeatures = &plain;
    }
    // the list of wishes is the game's own: changed for this one call and put back
    VkPhysicalDeviceFeatures2* wish = nullptr;
    VkBaseOutStructure *before = (VkBaseOutStructure*)&copy, *from = nullptr, *divisor = nullptr;
    VkPhysicalDeviceFeatures was;
    for (auto* s = (VkBaseOutStructure*)copy.pNext; s; s = s->pNext) {
        if ((ownMulti || ownFill) && s->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2) {
            wish = (VkPhysicalDeviceFeatures2*)s;
            was = wish->features;
            if (ownMulti) wish->features.multiDrawIndirect = VK_FALSE;
            if (ownFill) wish->features.fillModeNonSolid = VK_FALSE;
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
    if (wish) wish->features = was;
    return r;
}
static VKAPI_ATTR VkResult VKAPI_CALL plainPipelines(VkDevice d, VkPipelineCache c, uint32_t n, const VkGraphicsPipelineCreateInfo* infos, const VkAllocationCallbacks* a, VkPipeline* out) {
    std::vector<VkGraphicsPipelineCreateInfo> copy(infos, infos + n);
    std::vector<VkPipelineVertexInputStateCreateInfo> inputs(n);
    std::vector<VkPipelineRasterizationStateCreateInfo> fills(n);
    for (uint32_t i = 0; i < n; i++) {
        if (ownFill && copy[i].pRasterizationState) {
            fills[i] = *copy[i].pRasterizationState;
            fills[i].polygonMode = VK_POLYGON_MODE_FILL;
            copy[i].pRasterizationState = &fills[i];
        }
        if (!ownDivisor || !copy[i].pVertexInputState) continue;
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

// ---- push descriptors out of ordinary sets

static std::mutex lock;
static std::unordered_map<VkPipelineLayout, std::vector<VkDescriptorSetLayout>> setsOf;
// Each list of commands has its own pools of sets. Vulkan lets a list be begun again only when the graphics chip is done
// with it, so that is when its sets are free too: nothing has to wait.
struct Pools { std::vector<VkDescriptorPool> all; size_t now = 0; };
static std::unordered_map<VkCommandBuffer, Pools> poolsOf;
static std::vector<VkDescriptorPool> spare;
static VkDevice device;
#define DEVICE(name) static auto name = (PFN_##name)deviceProc(device, #name)

static VKAPI_ATTR void VKAPI_CALL pushProperties(VkPhysicalDevice d, VkPhysicalDeviceProperties2* out) {
    learn(d);
    properties2(d, out);
    for (auto* s = (VkBaseOutStructure*)out->pNext; ownPush && s; s = s->pNext) {
        if (s->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PUSH_DESCRIPTOR_PROPERTIES_KHR) ((VkPhysicalDevicePushDescriptorPropertiesKHR*)s)->maxPushDescriptors = 32;
    }
}
static VKAPI_ATTR VkResult VKAPI_CALL plainSetLayout(VkDevice d, const VkDescriptorSetLayoutCreateInfo* info, const VkAllocationCallbacks* a, VkDescriptorSetLayout* out) {
    VkDescriptorSetLayoutCreateInfo copy = *info;
    copy.flags &= ~VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR;
    return createSetLayout(d, &copy, a, out);
}
static VKAPI_ATTR VkResult VKAPI_CALL notedPipelineLayout(VkDevice d, const VkPipelineLayoutCreateInfo* info, const VkAllocationCallbacks* a, VkPipelineLayout* out) {
    VkResult r = createPipelineLayout(d, info, a, out);
    std::lock_guard<std::mutex> g(lock);
    if (r == VK_SUCCESS) setsOf[*out].assign(info->pSetLayouts, info->pSetLayouts + info->setLayoutCount);
    return r;
}
static VKAPI_ATTR VkResult VKAPI_CALL freshBegin(VkCommandBuffer c, const VkCommandBufferBeginInfo* info) {
    DEVICE(vkResetDescriptorPool);
    {
        std::lock_guard<std::mutex> g(lock);
        auto found = poolsOf.find(c);
        if (found != poolsOf.end()) {
            for (auto p : found->second.all) vkResetDescriptorPool(device, p, 0);
            found->second.now = 0;
        }
    }
    return begin(c, info);
}
static VKAPI_ATTR void VKAPI_CALL freedCommands(VkDevice d, VkCommandPool pool, uint32_t n, const VkCommandBuffer* list) {
    DEVICE(vkResetDescriptorPool);
    {
        std::lock_guard<std::mutex> g(lock);
        for (uint32_t i = 0; i < n; i++) {
            auto found = poolsOf.find(list[i]);
            if (found == poolsOf.end()) continue;
            for (auto p : found->second.all) {
                vkResetDescriptorPool(device, p, 0);
                spare.push_back(p);
            }
            poolsOf.erase(found);
        }
    }
    freeCommands(d, pool, n, list);
}
// shortcut: every push must name all the draw reads, as the game's do; keep the last writes per list if a mod pushes only what changed
static VKAPI_ATTR void VKAPI_CALL pushAsSet(VkCommandBuffer c, VkPipelineBindPoint point, VkPipelineLayout layout, uint32_t index, uint32_t n, const VkWriteDescriptorSet* writes) {
    DEVICE(vkCreateDescriptorPool);
    DEVICE(vkAllocateDescriptorSets);
    DEVICE(vkUpdateDescriptorSets);
    DEVICE(vkCmdBindDescriptorSets);
    VkDescriptorSet set = VK_NULL_HANDLE;
    {
        std::lock_guard<std::mutex> g(lock);
        auto& pools = poolsOf[c];
        VkDescriptorSetAllocateInfo info{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, nullptr, VK_NULL_HANDLE, 1, &setsOf[layout][index]};
        for (;; pools.now++) {
            bool made = pools.now == pools.all.size();
            if (made) {
                VkDescriptorPool p = VK_NULL_HANDLE;
                if (!spare.empty()) {
                    p = spare.back();
                    spare.pop_back();
                } else {
                    std::vector<VkDescriptorPoolSize> sizes;
                    for (int t = VK_DESCRIPTOR_TYPE_SAMPLER; t <= VK_DESCRIPTOR_TYPE_STORAGE_BUFFER; t++) sizes.push_back({(VkDescriptorType)t, 1024});
                    VkDescriptorPoolCreateInfo make{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, nullptr, 0, 256, (uint32_t)sizes.size(), sizes.data()};
                    if (vkCreateDescriptorPool(device, &make, nullptr, &p) != VK_SUCCESS) return;
                }
                pools.all.push_back(p);
            }
            info.descriptorPool = pools.all[pools.now];
            if (vkAllocateDescriptorSets(device, &info, &set) == VK_SUCCESS) break;
            if (made) {
                __android_log_print(ANDROID_LOG_ERROR, "SlashGame", "Vulkan: no room for what a draw reads");
                return;
            }
        }
    }
    std::vector<VkWriteDescriptorSet> copy(writes, writes + n);
    for (auto& w : copy) w.dstSet = set;
    vkUpdateDescriptorSets(device, n, copy.data(), 0, nullptr);
    vkCmdBindDescriptorSets(c, point, layout, index, 1, &set, 0, nullptr);
}

#define SWAP(call, keep, ours) if (real && !strcmp(name, call)) { keep = (decltype(keep))real; return (PFN_vkVoidFunction)ours; }
static VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL ourDeviceProc(VkDevice d, const char* name) {
    auto real = deviceProc(d, name);
    if (ownPush) {
        device = d;
        if (!strcmp(name, "vkCmdPushDescriptorSetKHR")) return (PFN_vkVoidFunction)pushAsSet;
        SWAP("vkCreateDescriptorSetLayout", createSetLayout, plainSetLayout)
        SWAP("vkCreatePipelineLayout", createPipelineLayout, notedPipelineLayout)
        SWAP("vkBeginCommandBuffer", begin, freshBegin)
        SWAP("vkFreeCommandBuffers", freeCommands, freedCommands)
    }
    SWAP("vkCreateSwapchainKHR", createSwapchain, nowCreateSwapchain)
    SWAP("vkQueuePresentKHR", present, finePresent)
    SWAP("vkAcquireNextImageKHR", acquire, fineAcquire)
    if (ownDivisor || ownFill) SWAP("vkCreateGraphicsPipelines", createPipelines, plainPipelines)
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
    SWAP("vkGetPhysicalDeviceProperties2", properties2, pushProperties)
    SWAP("vkGetPhysicalDeviceProperties2KHR", properties2, pushProperties)
    SWAP("vkCreateDevice", createDevice, plainDevice)
    SWAP("vkGetPhysicalDeviceSurfaceSupportKHR", support, nowSupport)
    SWAP("vkGetPhysicalDeviceSurfaceFormatsKHR", formats, nowFormats)
    SWAP("vkGetPhysicalDeviceSurfacePresentModesKHR", modes, nowModes)
    SWAP("vkDestroySurfaceKHR", destroySurface, nowDestroySurface)
    SWAP("vkGetPhysicalDeviceSurfaceCapabilitiesKHR", capabilities, straightCapabilities)
    SWAP("vkGetDeviceProcAddr", deviceProc, ourDeviceProc)
    return real;
}
