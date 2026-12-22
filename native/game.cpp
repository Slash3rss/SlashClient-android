// Starts the desktop Java inside this process, on the thread SDL calls its main thread.
#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <fstream>
#include <string>
#include <vector>

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "SlashGame", __VA_ARGS__)

// The game prints to stdout/stderr, which Android throws away: send both to logcat.
static void* pumpOutput(void* fd) {
    FILE* in = fdopen((int)(long)fd, "r");
    char line[2048];
    while (fgets(line, sizeof line, in)) __android_log_write(ANDROID_LOG_INFO, "SlashGame", line);
    return nullptr;
}

static bool failed(JNIEnv* env) {
    if (!env->ExceptionCheck()) return false;
    env->ExceptionDescribe();
    return true;
}

// argv[1] is a file with one entry per line: Java home, working folder, main class (with slashes),
// then the JVM options, a line "--", and the game's arguments.
extern "C" __attribute__((visibility("default"))) int SDL_main(int argc, char** argv) {
    int out[2];
    pipe(out);
    dup2(out[1], 1);
    dup2(out[1], 2);
    setvbuf(stdout, nullptr, _IOLBF, 0);
    pthread_t pump;
    pthread_create(&pump, nullptr, pumpOutput, (void*)(long)out[0]);

    if (argc < 2) { LOG("no launch file"); return 1; }
    std::ifstream file(argv[1]);
    std::string home, dir, mainClass, line;
    std::vector<std::string> jvm, game;
    std::getline(file, home);
    std::getline(file, dir);
    std::getline(file, mainClass);
    bool toGame = false;
    while (std::getline(file, line)) {
        if (!toGame && line == "--") toGame = true;
        else (toGame ? game : jvm).push_back(line);
    }
    if (chdir(dir.c_str()) != 0) { LOG("no game folder %s", dir.c_str()); return 1; }
    setenv("JAVA_HOME", home.c_str(), 1);
    setenv("HOME", dir.c_str(), 1);

    // Android finds a library's dependencies only by name among those already loaded.
    void* vm = nullptr;
    for (const char* lib : {"server/libjvm.so", "libverify.so", "libjava.so", "libjimage.so", "libnet.so", "libnio.so"}) {
        void* handle = dlopen((home + "/lib/" + lib).c_str(), RTLD_NOW | RTLD_GLOBAL);
        if (!handle) { LOG("cannot load %s: %s", lib, dlerror()); return 1; }
        if (!vm) vm = handle;
    }
    auto create = (jint(*)(JavaVM**, void**, void*))dlsym(vm, "JNI_CreateJavaVM");
    std::vector<JavaVMOption> options;
    for (auto& o : jvm) options.push_back({o.data(), nullptr});
    JavaVMInitArgs args{JNI_VERSION_21, (jint)options.size(), options.data(), JNI_FALSE};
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
