// Starts the desktop Java inside this process, on the thread SDL calls its main thread.
#include <android/fdsan.h>
#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include <string>
#include <vector>

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "SlashGame", __VA_ARGS__)

// The game prints to stdout/stderr, which Android throws away: send both to logcat and to the log the player can share.
static std::string logPath;
static void* pumpOutput(void* fd) {
    FILE* in = fdopen((int)(long)fd, "r");
    FILE* log = fopen(logPath.c_str(), "w");
    char line[2048];
    while (fgets(line, sizeof line, in)) {
        __android_log_write(ANDROID_LOG_INFO, "SlashGame", line);
        if (log) { fputs(line, log); fflush(log); }
    }
    return nullptr;
}

static bool failed(JNIEnv* env) {
    if (!env->ExceptionCheck()) return false;
    env->ExceptionDescribe();
    return true;
}

// argv: the log file, Java home, working folder, main class (with slashes), then the JVM options, "--", and the
// game's arguments (Game.arguments in Kotlin). They hold the session token, so they never go through a file.
extern "C" __attribute__((visibility("default"))) int SDL_main(int argc, char** argv) {
    if (argc < 5) { LOG("no arguments"); return 1; }
    logPath = argv[1];
    std::string home = argv[2], dir = argv[3], mainClass = argv[4];
    int out[2];
    pipe(out);
    dup2(out[1], 1);
    dup2(out[1], 2);
    setvbuf(stdout, nullptr, _IOLBF, 0);
    pthread_t pump;
    pthread_create(&pump, nullptr, pumpOutput, (void*)(long)out[0]);

    std::vector<std::string> jvm, game;
    bool toGame = false;
    for (int i = 5; i < argc; i++) {
        if (!toGame && !strcmp(argv[i], "--")) toGame = true;
        else (toGame ? game : jvm).push_back(argv[i]);
    }
    if (chdir(dir.c_str()) != 0) { LOG("no game folder %s", dir.c_str()); return 1; }
    setenv("JAVA_HOME", home.c_str(), 1);
    setenv("HOME", dir.c_str(), 1);

    // Android finds a library's dependencies only by name among those already loaded.
    void* vm = nullptr;
    // Java 8 keeps its libraries in a folder named after the processor.
    std::string libs = home + "/lib/";
    bool old = false;
    for (const char* cpu : {"aarch64/", "amd64/"}) if (!access((home + "/lib/" + cpu).c_str(), F_OK)) { libs += cpu; old = true; }
    // It also closes a file opened with fopen by its number (only on ARM), and Android would end the game for that.
    if (old) android_fdsan_set_error_level(ANDROID_FDSAN_ERROR_LEVEL_DISABLED);
    for (const char* lib : {"server/libjvm.so", "libverify.so", "libjava.so", old ? "libzip.so" : "libjimage.so", "libnet.so", "libnio.so"}) {
        void* handle = dlopen((libs + lib).c_str(), RTLD_NOW | RTLD_GLOBAL);
        if (!handle) { LOG("cannot load %s: %s", lib, dlerror()); return 1; }
        if (!vm) vm = handle;
    }
    auto create = (jint(*)(JavaVM**, void**, void*))dlsym(vm, "JNI_CreateJavaVM");
    std::vector<JavaVMOption> options;
    for (auto& o : jvm) options.push_back({o.data(), nullptr});
    JavaVMInitArgs args{old ? JNI_VERSION_1_8 : JNI_VERSION_21, (jint)options.size(), options.data(), JNI_FALSE};
    JavaVM* java;
    JNIEnv* env;
    jint status = create(&java, (void**)&env, &args);
    if (status != JNI_OK) { LOG("Java did not start: %d", status); return 1; }
    LOG("Java started");

    jclass cls = env->FindClass(mainClass.c_str());
    if (failed(env)) return 1;
    jmethodID run = env->GetStaticMethodID(cls, "main", "([Ljava/lang/String;)V");
    if (failed(env)) return 1;
    jobjectArray list = env->NewObjectArray((jsize)game.size(), env->FindClass("java/lang/String"), nullptr);
    for (size_t i = 0; i < game.size(); i++) env->SetObjectArrayElement(list, (jsize)i, env->NewStringUTF(game[i].c_str()));
    env->CallStaticVoidMethod(cls, run, list);
    bool bad = failed(env);
    java->DestroyJavaVM();
    // Neither Java can be started twice in one process.
    _exit(bad);
}

// The same for another Java program (JavaService in Kotlin).
extern "C" JNIEXPORT void JNICALL Java_pl_slashclient_launcher_JavaService_java(JNIEnv* env, jobject, jobjectArray args) {
    std::vector<char*> argv;
    for (jsize i = 0; i < env->GetArrayLength(args); i++) argv.push_back((char*)env->GetStringUTFChars((jstring)env->GetObjectArrayElement(args, i), nullptr));
    _exit(SDL_main((int)argv.size(), argv.data()));
}

// What the game's Vulkan renderer asks for and this phone does not have.
extern "C" JNIEXPORT jstring JNICALL Java_pl_slashclient_launcher_Game_missingVulkan(JNIEnv* env, jclass) {
    std::string missing;
    void* lib = dlopen("libvulkan.so", RTLD_NOW);
    auto get = lib ? (PFN_vkGetInstanceProcAddr)dlsym(lib, "vkGetInstanceProcAddr") : nullptr;
    if (!get) return env->NewStringUTF("Vulkan");
    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    app.apiVersion = VK_API_VERSION_1_2;
    VkInstanceCreateInfo info{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    info.pApplicationInfo = &app;
    VkInstance instance;
    if (((PFN_vkCreateInstance)get(nullptr, "vkCreateInstance"))(&info, nullptr, &instance) != VK_SUCCESS) return env->NewStringUTF("Vulkan 1.2");
    uint32_t n = 1;
    VkPhysicalDevice device;
    ((PFN_vkEnumeratePhysicalDevices)get(instance, "vkEnumeratePhysicalDevices"))(instance, &n, &device);
    if (n) {
        VkPhysicalDeviceProperties p;
        ((PFN_vkGetPhysicalDeviceProperties)get(instance, "vkGetPhysicalDeviceProperties"))(device, &p);
        if (p.apiVersion < VK_API_VERSION_1_2) missing += "Vulkan-1.2 ";
        auto list = (PFN_vkEnumerateDeviceExtensionProperties)get(instance, "vkEnumerateDeviceExtensionProperties");
        uint32_t count = 0;
        list(device, nullptr, &count, nullptr);
        std::vector<VkExtensionProperties> all(count);
        list(device, nullptr, &count, all.data());
        for (const char* want : {"VK_KHR_swapchain", "VK_KHR_synchronization2", "VK_KHR_dynamic_rendering"}) {
            bool has = false;
            for (auto& e : all) has |= !strcmp(e.extensionName, want);
            if (!has) missing += std::string(want) + " ";
        }
    } else missing = "Vulkan";
    ((PFN_vkDestroyInstance)get(instance, "vkDestroyInstance"))(instance, nullptr);
    return env->NewStringUTF(missing.c_str());
}

// Where the game's focused text field is: top * 65536 + height, or -1 when no field waits for text.
extern "C" JNIEXPORT jint JNICALL Java_pl_slashclient_launcher_Game_textField(JNIEnv*, jclass) {
    struct Rect { int x, y, w, h; } r{};
    static void* sdl = dlopen("libSDL3.so", RTLD_NOW);
    static auto windows = (void** (*)(int*))dlsym(sdl, "SDL_GetWindows");
    static auto active = (bool (*)(void*))dlsym(sdl, "SDL_TextInputActive");
    static auto area = (bool (*)(void*, Rect*, int*))dlsym(sdl, "SDL_GetTextInputArea");
    static auto release = (void (*)(void*))dlsym(sdl, "SDL_free");
    void** list = windows(nullptr);
    void* window = list ? list[0] : nullptr;
    release(list);
    if (!window || !active(window)) return -1;
    area(window, &r, nullptr);
    return (r.y < 0 ? 0 : r.y) << 16 | (r.h & 0xffff);
}
