// Runs on the phone's command line, without a screen: SDL events go in, what a game would hear through GLFW comes out.
#define SDL_MAIN_HANDLED
#include <SDL3/SDL.h>
#include <SDL3/SDL_main.h>
#include <dlfcn.h>
#include <jni.h>
#include <math.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <string>
struct GLFWwindow;
extern "C" {
int glfwInit();
void glfwTerminate(), glfwDefaultWindowHints(), glfwWindowHint(int, int), glfwPollEvents(), glfwSwapBuffers(GLFWwindow*), glfwSwapInterval(int), glfwDestroyWindow(GLFWwindow*);
GLFWwindow* glfwCreateWindow(int, int, const char*, void*, GLFWwindow*);
void glfwMakeContextCurrent(GLFWwindow*), glfwSetInputMode(GLFWwindow*, int, int), glfwSetCursorPos(GLFWwindow*, double, double), glfwGetCursorPos(GLFWwindow*, double*, double*);
GLFWwindow* glfwGetCurrentContext();
int glfwGetKey(GLFWwindow*, int), glfwGetError(const char**), glfwGetKeyScancode(int), glfwWindowShouldClose(GLFWwindow*), glfwGetInputMode(GLFWwindow*, int);
const char* glfwGetKeyName(int, int);
void* glfwSetKeyCallback(GLFWwindow*, void (*)(GLFWwindow*, int, int, int, int));
void* glfwSetCharModsCallback(GLFWwindow*, void (*)(GLFWwindow*, unsigned, int));
void* glfwSetCursorPosCallback(GLFWwindow*, void (*)(GLFWwindow*, double, double));
void* glfwSetMouseButtonCallback(GLFWwindow*, void (*)(GLFWwindow*, int, int, int));
void* glfwSetScrollCallback(GLFWwindow*, void (*)(GLFWwindow*, double, double));
void* glfwSetWindowSizeCallback(GLFWwindow*, void (*)(GLFWwindow*, int, int));
void* glfwSetWindowFocusCallback(GLFWwindow*, void (*)(GLFWwindow*, int));
void* glfwSetIMEStatusCallback(GLFWwindow*, void (*)(GLFWwindow*));
void glfwSetWindowMonitor(GLFWwindow*, void*, int, int, int, int, int);
void glfwWaitEventsTimeout(double);
double glfwGetTime();
void* glXGetProcAddress(const char*);
struct GLFWcursor* glfwCreateStandardCursor(int);
void glfwSetCursor(GLFWwindow*, struct GLFWcursor*);
}
static std::string heard;
static int bad;
template <class... A> static void hear(const char* f, A... a) { char s[80]; snprintf(s, sizeof s, f, a...); heard += s; }
static void expect(const char* what, const std::string& want, const std::string& got) {
    printf("%s %s: %s\n", want == got ? "ok  " : "BAD ", what, got.c_str());
    if (want != got) { printf("     expected %s\n", want.c_str()); bad++; }
}
static std::string poll() { heard.clear(); glfwPollEvents(); return heard; }
static SDL_WindowID id;
static void key(SDL_Scancode c, bool down, bool repeat = false) {
    SDL_Event e{}; e.key = {down ? SDL_EVENT_KEY_DOWN : SDL_EVENT_KEY_UP, 0, 0, id, 0, c, 0, 0, 0, down, repeat}; SDL_PushEvent(&e);
}
static void motion(float x, float y, float dx, float dy) { SDL_Event e{}; e.motion = {SDL_EVENT_MOUSE_MOTION, 0, 0, id, 0, 0, x, y, dx, dy}; SDL_PushEvent(&e); }
static void button(int b, bool down, float x, float y) { SDL_Event e{}; e.button = {down ? SDL_EVENT_MOUSE_BUTTON_DOWN : SDL_EVENT_MOUSE_BUTTON_UP, 0, 0, id, 0, (Uint8)b, down, 1, 0, x, y}; SDL_PushEvent(&e); }

// SDL on Android reads events only after its Java side has started it. There is none here, so it gets a Java that agrees to everything.
static JNIEnv java;
static JavaVM vm;
static jlong agree() { return 1; }
static jint no() { return 0; }
static void startSdl() {
    static JNINativeInterface all;
    for (size_t i = 0; i < sizeof all / sizeof(void*); i++) ((void**)&all)[i] = (void*)agree;
    all.ExceptionCheck = (jboolean (*)(JNIEnv*))no;
    all.ExceptionOccurred = (jthrowable (*)(JNIEnv*))no;
    all.RegisterNatives = [](JNIEnv* env, jclass, const JNINativeMethod* m, jint n) -> jint {
        for (int i = 0; i < n; i++) if (!strcmp(m[i].name, "nativeSetupJNI")) ((void (*)(JNIEnv*, jclass))m[i].fnPtr)(env, (jclass)1);
        return 0;
    };
    java.functions = &all;
    static JNIInvokeInterface calls;
    calls.GetEnv = [](JavaVM*, void** out, jint) -> jint { *out = &java; return JNI_OK; };
    vm.functions = &calls;
    ((jint (*)(JavaVM*, void*))dlsym(RTLD_DEFAULT, "JNI_OnLoad"))(&vm, nullptr);
    SDL_SetMainReady();
}

int main(int argc, char** argv) {
    setvbuf(stdout, nullptr, _IONBF, 0);
    alarm(60); // never left running
    startSdl();
    SDL_SetAppMetadata("check", "1", "check"); // or SDL would ask Android, and there is no app here
    SDL_SetHint(SDL_HINT_VIDEO_DRIVER, "dummy");
    // with arguments: Java the way the launcher starts it (native/game.cpp), for Check.java
    if (argc > 1) return ((int (*)(int, char**))dlsym(dlopen("libslashgame.so", RTLD_NOW), "SDL_main"))(argc, argv);
    if (!glfwInit()) { const char* t = nullptr; glfwGetError(&t); printf("no init: %s\n", t); return 1; }
    glfwDefaultWindowHints();
    glfwWindowHint(0x22002, 3); glfwWindowHint(0x22003, 2); glfwWindowHint(0x22008, 0x32001);
    GLFWwindow* w = glfwCreateWindow(854, 480, "check", nullptr, nullptr);
    if (!w) { const char* t = nullptr; glfwGetError(&t); printf("no window: %s\n", t); return 1; }
    SDL_Window** all = SDL_GetWindows(nullptr); SDL_Window* sdl = all[0]; id = SDL_GetWindowID(sdl);
    glfwMakeContextCurrent(w);
    expect("the context is current", "1", std::to_string(glfwGetCurrentContext() == w));
    glfwSwapInterval(1); glfwSwapBuffers(w);
    glfwSetKeyCallback(w, [](GLFWwindow*, int k, int, int a, int) { hear("key %d %d;", k, a); });
    glfwSetCharModsCallback(w, [](GLFWwindow*, unsigned c, int) { hear("char %x;", c); });
    glfwSetCursorPosCallback(w, [](GLFWwindow*, double x, double y) { hear("at %g %g;", x, y); });
    glfwSetMouseButtonCallback(w, [](GLFWwindow*, int b, int a, int) { hear("button %d %d;", b, a); });
    glfwSetScrollCallback(w, [](GLFWwindow*, double x, double y) { hear("scroll %g %g;", x, y); });
    glfwSetWindowSizeCallback(w, [](GLFWwindow*, int x, int y) { hear("size %d %d;", x, y); });
    glfwSetWindowFocusCallback(w, [](GLFWwindow*, int f) { hear("focus %d;", f); });
    expect("the game hears it has the focus", "focus 1;", poll());

    key(SDL_SCANCODE_W, true); key(SDL_SCANCODE_W, true, true); key(SDL_SCANCODE_LSHIFT, true); key(SDL_SCANCODE_F5, true); key(SDL_SCANCODE_ESCAPE, true); key(SDL_SCANCODE_KP_7, true);
    expect("keys", "key 87 1;key 87 2;key 340 1;key 294 1;key 256 1;key 327 1;", poll());
    expect("held key", "1", std::to_string(glfwGetKey(w, 87)));
    key(SDL_SCANCODE_W, false);
    expect("key let go", "key 87 0;", poll());
    expect("then not held", "0", std::to_string(glfwGetKey(w, 87)));
    expect("key name", "a", glfwGetKeyName('A', 0) ? glfwGetKeyName('A', 0) : "-");
    expect("no name for Shift", "1", std::to_string(!glfwGetKeyName(340, 0)));
    expect("scancode there and back", "a", glfwGetKeyName(-1, glfwGetKeyScancode('A')));

    SDL_Event text{}; text.text = {SDL_EVENT_TEXT_INPUT, 0, 0, id, "z\u0142\U0001F600"}; SDL_PushEvent(&text);
    expect("letters", "char 7a;char 142;char 1f600;", poll());

    motion(100, 50, 0, 0); button(SDL_BUTTON_LEFT, true, 100, 50); button(SDL_BUTTON_LEFT, false, 100, 50);
    expect("tap in a menu", "at 100 50;button 0 1;button 0 0;", poll());
    glfwSetCursorPos(w, 427, 240);
    button(SDL_BUTTON_RIGHT, true, 100, 50); button(SDL_BUTTON_RIGHT, false, 100, 50);
    expect("same spot after the game moved the cursor", "at 100 50;button 1 1;button 1 0;", poll());
    SDL_Event wheel{}; wheel.wheel.type = SDL_EVENT_MOUSE_WHEEL; wheel.wheel.windowID = id; wheel.wheel.y = -2; SDL_PushEvent(&wheel);
    expect("wheel", "scroll -0 -2;", poll());

    expect("letters are let through in menus", "1", std::to_string(SDL_TextInputActive(sdl)));
    glfwSetCursorPos(w, 427, 240); glfwSetInputMode(w, 0x33001, 0x34003); poll();
    expect("in a world they are not", "0", std::to_string(SDL_TextInputActive(sdl)));
    expect("the launcher sees a world", "1", std::to_string(SDL_GetWindowRelativeMouseMode(sdl)));
    motion(0, 0, 10, -4); motion(0, 0, 900, 0); button(SDL_BUTTON_LEFT, true, 0, 0); button(SDL_BUTTON_LEFT, false, 0, 0);
    expect("looking around, past the edge", "at 437 236;at 1337 236;button 0 1;button 0 0;", poll());
    glfwSetInputMode(w, 0x33001, 0x34001); poll();
    double x, y; glfwGetCursorPos(w, &x, &y);
    expect("the cursor is back where it was", "427 240", std::to_string((int)x) + " " + std::to_string((int)y));
    expect("the launcher sees a menu", "0", std::to_string(SDL_GetWindowRelativeMouseMode(sdl)));

    // what 26.x does at each of its ticks: asks, and turns off when no field waits
    static bool field;
    glfwSetIMEStatusCallback(w, [](GLFWwindow* w) { if (glfwGetInputMode(w, 0x33007) && !field) glfwSetInputMode(w, 0x33007, 0); });
    poll(); poll();
    expect("26.x: no letters without a text field", "0", std::to_string(SDL_TextInputActive(sdl)));
    field = true; poll(); poll();
    expect("26.x: letters for a field", "1", std::to_string(SDL_TextInputActive(sdl)));
    auto area = [&] { SDL_Rect r; SDL_GetTextInputArea(sdl, &r, nullptr); return std::to_string(r.y) + " " + std::to_string(r.h); };
    motion(100, 200, 0, 0); poll(); glfwSetCursor(w, glfwCreateStandardCursor(0x36002)); poll();
    expect("the text cursor shows where the field is", "200 1", area());
    field = false; poll(); poll();
    expect("26.x: and gone", "0", std::to_string(SDL_TextInputActive(sdl)));
    glfwSetCursor(w, nullptr); glfwSetInputMode(w, 0x33001, 0x34003); poll();
    key(SDL_SCANCODE_T, true); key(SDL_SCANCODE_T, false); poll(); glfwSetInputMode(w, 0x33001, 0x34001); field = true; poll(); poll();
    expect("the chat is at the bottom", "441 38", area());

    poll(); glfwSetWindowMonitor(w, nullptr, 0, 0, 1280, 720, 60);
    expect("a window asked to change tells its real size", "size 854 480;", poll());
    double t = glfwGetTime(); glfwWaitEventsTimeout(.05);
    expect("waiting", "1", std::to_string(fabs(glfwGetTime() - t - .05) < .03));
    expect("OpenGL functions", "1", std::to_string(!!glXGetProcAddress("glClear")));
    SDL_Event close{}; close.window.type = SDL_EVENT_WINDOW_CLOSE_REQUESTED; close.window.windowID = id; SDL_PushEvent(&close); poll();
    expect("closing", "1", std::to_string(glfwWindowShouldClose(w)));
    glfwDestroyWindow(w);
    expect("a second window after the first", "1", std::to_string(!!(w = glfwCreateWindow(100, 100, "again", nullptr, nullptr))));
    glfwTerminate();
    printf(bad ? "%d BAD\n" : "ALL OK\n", bad);
    return bad;
}
