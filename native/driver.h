#pragma once
#include <android/log.h>
#include <dlfcn.h>
#include <stdlib.h>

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
