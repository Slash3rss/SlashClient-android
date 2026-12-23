package pl.slashclient.launcher

import android.content.Context
import android.content.pm.PackageManager
import android.system.Os
import java.io.File

/**
 * The game wants Vulkan 1.2. Older phones with an Adreno chip can do it, but the driver their maker left them with
 * cannot; for those the game draws with Mesa's Turnip, which we bring along. Every other phone keeps its own driver.
 */
object Driver {
    private const val VULKAN_1_2 = 0x402000

    fun needed(context: Context) = File("/dev/kgsl-3d0").exists() && File(context.applicationInfo.nativeLibraryDir, "libvulkan_freedreno.so").exists() &&
        !context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, VULKAN_1_2)

    /** For the game's process: native/driver.h reads the first, SDL the second, so both use the same Vulkan. */
    fun choose(context: Context) {
        if (!needed(context)) return
        Os.setenv("SLASH_DRIVER", context.applicationInfo.nativeLibraryDir + "/", true)
        Os.setenv("SDL_VULKAN_LIBRARY", "libslashvulkan.so", true)
        Os.setenv("SLASHGL_VULKAN", "libslashdriver.so", true) // the OpenGL of the older versions
        // drawing the picture tile by tile leaves the ground black on the Adreno 619; shortcut: a bit slower, see with a newer Mesa
        Os.setenv("TU_DEBUG", "sysmem", true)
        Os.setenv("MESA_SHADER_CACHE_DIR", context.cacheDir.path, true)
    }
}
