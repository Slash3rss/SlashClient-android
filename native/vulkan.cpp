// The game loads Vulkan through this file instead of libvulkan.so. A phone reports how its screen is turned and
// expects the game to draw turned too; the game was written for monitors and does not, so the picture came out
// sideways. We tell it the screen is straight and let Android turn the finished picture.
// Android also takes the window away when the player leaves the game for a moment and gives a new one on return. The
// game keeps the surface it got at the start, so every call about that surface is passed on to the newest one.
#include <dlfcn.h>
#include <string.h>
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

#define SWAP(call, keep, ours) if (real && !strcmp(name, call)) { keep = (decltype(keep))real; return (PFN_vkVoidFunction)ours; }
static VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL ourDeviceProc(VkDevice d, const char* name) {
    auto real = deviceProc(d, name);
    SWAP("vkCreateSwapchainKHR", createSwapchain, nowCreateSwapchain)
    SWAP("vkQueuePresentKHR", present, finePresent)
    SWAP("vkAcquireNextImageKHR", acquire, fineAcquire)
    return real;
}
extern "C" __attribute__((visibility("default"))) VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance i, const char* name) {
    auto real = realInstance()(i, name);
    if (i) instance = i;
    SWAP("vkEnumerateInstanceExtensionProperties", extensions, quietExtensions)
    SWAP("vkGetPhysicalDeviceSurfaceSupportKHR", support, nowSupport)
    SWAP("vkGetPhysicalDeviceSurfaceFormatsKHR", formats, nowFormats)
    SWAP("vkGetPhysicalDeviceSurfacePresentModesKHR", modes, nowModes)
    SWAP("vkDestroySurfaceKHR", destroySurface, nowDestroySurface)
    SWAP("vkGetPhysicalDeviceSurfaceCapabilitiesKHR", capabilities, straightCapabilities)
    SWAP("vkGetDeviceProcAddr", deviceProc, ourDeviceProc)
    return real;
}
