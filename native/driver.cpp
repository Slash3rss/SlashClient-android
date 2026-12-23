// Vulkan for the OpenGL of the older game versions (native/gl), on the phones that draw with our own Adreno driver:
// Mesa opens this library instead of libvulkan.so (SLASHGL_VULKAN, set by Driver.kt) and asks it for these two only.
#include <vulkan/vulkan.h>
#include "driver.h"

template <class F> static F ask(const char* name) {
    static void* own = openVulkan();
    return (F)dlsym(own, name);
}
extern "C" __attribute__((visibility("default"))) PFN_vkVoidFunction vkGetInstanceProcAddr(VkInstance i, const char* name) {
    static auto f = ask<PFN_vkGetInstanceProcAddr>("vkGetInstanceProcAddr");
    return f(i, name);
}
extern "C" __attribute__((visibility("default"))) PFN_vkVoidFunction vkGetDeviceProcAddr(VkDevice d, const char* name) {
    static auto f = ask<PFN_vkGetDeviceProcAddr>("vkGetDeviceProcAddr");
    return f(d, name);
}
