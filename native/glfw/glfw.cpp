// GLFW for the game versions before 26.3, on top of the same SDL3 window the newer ones use, so the touch buttons, the
// keyboard and coming back to the game work the same in all of them. OpenGL comes from libslashgl.so (native/gl/slashgl.h);
// 26.2 can also draw with Vulkan. LWJGL looks up every function of GLFW 3.4 at the start, so all are here, also those a
// phone has no use for; the "preedit" and "IME" ones are from the GLFW that Mojang ships with 26.x.
#include <SDL3/SDL.h>
#include <SDL3/SDL_vulkan.h>
#include <android/log.h>
#include <android/native_window.h>
#include <dlfcn.h>
#include <stdlib.h>
#include <string.h>
#include <map>
#include <string>
#include <utility>
#include <vector>

#define API extern "C" __attribute__((visibility("default")))
#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "SlashGame", __VA_ARGS__)

enum {
    NOT_INITIALIZED = 0x10001, NO_CURRENT_CONTEXT, INVALID_ENUM, INVALID_VALUE, OUT_OF_MEMORY, API_UNAVAILABLE, VERSION_UNAVAILABLE,
    PLATFORM_ERROR, FORMAT_UNAVAILABLE, NO_WINDOW_CONTEXT, CURSOR_UNAVAILABLE, FEATURE_UNAVAILABLE, FEATURE_UNIMPLEMENTED, PLATFORM_UNAVAILABLE,
    FOCUSED = 0x20001, ICONIFIED, RESIZABLE, VISIBLE, DECORATED, AUTO_ICONIFY, FLOATING, MAXIMIZED, CENTER_CURSOR, TRANSPARENT, HOVERED, FOCUS_ON_SHOW,
    CLIENT_API = 0x22001, VERSION_MAJOR, VERSION_MINOR, REVISION, ROBUSTNESS, FORWARD_COMPAT, DEBUG_CONTEXT, PROFILE, RELEASE_BEHAVIOR, NO_ERROR, CREATION_API,
    OPENGL_API = 0x30001, CORE_PROFILE = 0x32001, NATIVE_CONTEXT = 0x36001,
    CURSOR = 0x33001, STICKY_KEYS, STICKY_BUTTONS, LOCK_KEY_MODS, RAW_MOTION, UNLIMITED_BUTTONS, IME,
    CURSOR_NORMAL = 0x34001, CURSOR_HIDDEN, CURSOR_DISABLED, CURSOR_CAPTURED,
    PLATFORM_X11 = 0x60004, KEY_LAST = 348,
};

struct GLFWvidmode { int width, height, red, green, blue, refresh; };
struct GLFWgammaramp { unsigned short *red, *green, *blue; unsigned int size; };
struct GLFWimage { int width, height; unsigned char* pixels; };
struct GLFWwindow;
struct GLFWmonitor { void* user; };
struct GLFWcursor { SDL_Cursor* sdl; bool text; };
struct GLFWgamepadstate { unsigned char buttons[15]; float axes[6]; };
using Proc = void (*)();
using ErrorFn = void (*)(int, const char*);
using MonitorFn = void (*)(GLFWmonitor*, int);
using JoystickFn = void (*)(int, int);
using IntFn = void (*)(GLFWwindow*, int);
using Int2Fn = void (*)(GLFWwindow*, int, int);
using VoidFn = void (*)(GLFWwindow*);
using FloatFn = void (*)(GLFWwindow*, float, float);
using DoubleFn = void (*)(GLFWwindow*, double, double);
using KeyFn = void (*)(GLFWwindow*, int, int, int, int);
using ButtonFn = void (*)(GLFWwindow*, int, int, int);
using CharFn = void (*)(GLFWwindow*, unsigned int);
using CharModsFn = void (*)(GLFWwindow*, unsigned int, int);
using DropFn = void (*)(GLFWwindow*, int, const char**);
using PreeditFn = void (*)(GLFWwindow*, int, unsigned int*, int, int*, int, int);
using CandidateFn = void (*)(GLFWwindow*, int, int, int, int);

struct GLFWwindow {
    SDL_Window* sdl = nullptr;
    void* context = nullptr;         // from slashgl_create, NULL for Vulkan
    ANativeWindow* surface = nullptr; // what the game draws on; kept alive while it does
    std::map<int, int> hints;
    std::string title;
    void* user = nullptr;
    GLFWmonitor* monitor = nullptr;  // "full screen": only remembered, a phone game always is
    bool close = false, tellSize = false;
    int cursorMode = CURSOR_NORMAL;
    double x = 0, y = 0, backX = 0, backY = 0;
    // what is known about a text field waiting for letters, see expectText
    bool imeKnown = false, imeAsked = false, ime = false, overText = false, chat = false;
    int letters = -1; // what SDL was told last
    int lastKey = 0;
    Uint64 lastKeyAt = 0;
    std::map<int, int> modes;
    unsigned char keys[KEY_LAST + 1] = {}, buttons[8] = {};
    Int2Fn onPos = nullptr, onSize = nullptr, onFramebuffer = nullptr;
    VoidFn onClose = nullptr, onRefresh = nullptr, onIme = nullptr;
    IntFn onFocus = nullptr, onIconify = nullptr, onMaximize = nullptr, onEnter = nullptr;
    FloatFn onScale = nullptr;
    KeyFn onKey = nullptr;
    ButtonFn onButton = nullptr;
    CharFn onChar = nullptr;
    CharModsFn onCharMods = nullptr;
    DoubleFn onCursor = nullptr, onScroll = nullptr;
    DropFn onDrop = nullptr;
    PreeditFn onPreedit = nullptr;
    CandidateFn onCandidate = nullptr;
};

static bool ready;
static GLFWwindow* only; // Android has one window
static GLFWmonitor screen;
static std::map<int, int> hints;
static ErrorFn onError;
static MonitorFn onMonitor;
static JoystickFn onJoystick;
static Uint64 startTime;
static thread_local GLFWwindow* current;
static thread_local int errorCode;
static thread_local std::string errorText;

static void fail(int code, std::string text) {
    errorCode = code;
    errorText = std::move(text);
    LOG("GLFW error 0x%x: %s", code, errorText.c_str());
    if (onError) onError(code, errorText.c_str());
}
#define NEED(...) if (!ready) { fail(NOT_INITIALIZED, "The GLFW library is not initialized"); return __VA_ARGS__; }

// ---- OpenGL

static struct {
    void* (*create)(ANativeWindow*, int, int, int, void*);
    int (*makeCurrent)(void*);
    void (*swap)(void*);
    void (*interval)(int);
    void (*window)(void*, ANativeWindow*);
    void (*destroy)(void*);
    void* (*proc)(const char*);
    const char* (*error)();
} gl;

static bool loadGl() {
    if (gl.error) return true;
    // the shaders it has once translated for this phone, so that the next start is quicker
    if (const char* cache = getenv("TMPDIR")) setenv("MESA_SHADER_CACHE_DIR", (std::string(cache) + "/opengl").c_str(), 0);
    void* lib = dlopen("libslashgl.so", RTLD_NOW);
    if (!lib) return LOG("no OpenGL: %s", dlerror()), false;
    bool all = true;
    auto take = [&](auto& f, const char* name) { all &= !!(f = (std::remove_reference_t<decltype(f)>)dlsym(lib, name)); };
    take(gl.create, "slashgl_create");
    take(gl.makeCurrent, "slashgl_make_current");
    take(gl.swap, "slashgl_swap");
    take(gl.interval, "slashgl_swap_interval");
    take(gl.window, "slashgl_window");
    take(gl.destroy, "slashgl_destroy");
    take(gl.proc, "slashgl_proc");
    take(gl.error, "slashgl_error");
    if (!all) gl.error = nullptr;
    return all;
}

static ANativeWindow* surfaceNow(GLFWwindow* w) {
    return (ANativeWindow*)SDL_GetPointerProperty(SDL_GetWindowProperties(w->sdl), SDL_PROP_WINDOW_ANDROID_WINDOW_POINTER, nullptr);
}
// Android takes the surface away when the player leaves the game for a moment and gives a new one on return. Our hold on
// the old one also keeps its address from being used again, so a new surface always looks new.
static void drawOn(GLFWwindow* w, ANativeWindow* surface) {
    if (surface == w->surface) return;
    if (surface) ANativeWindow_acquire(surface);
    if (w->context) gl.window(w->context, surface);
    if (w->surface) ANativeWindow_release(w->surface);
    w->surface = surface;
}
// SDL stops the game inside its event loop until the player is back; this is the last moment before that.
static bool SDLCALL leaving(void*, SDL_Event* e) {
    if (e->type == SDL_EVENT_DID_ENTER_BACKGROUND && only && only->context) drawOn(only, nullptr);
    return true;
}

// ---- keys

static const short* keyOf() {
    static short map[SDL_SCANCODE_COUNT];
    static bool made = [] {
        for (auto& k : map) k = -1;
        for (int i = 0; i < 26; i++) map[SDL_SCANCODE_A + i] = 'A' + i;
        for (int i = 0; i < 9; i++) map[SDL_SCANCODE_1 + i] = '1' + i;
        for (int i = 0; i < 12; i++) map[SDL_SCANCODE_F1 + i] = 290 + i;
        for (int i = 0; i < 12; i++) map[SDL_SCANCODE_F13 + i] = 302 + i;
        for (int i = 0; i < 9; i++) map[SDL_SCANCODE_KP_1 + i] = 321 + i;
        static const short rest[][2] = {
            {SDL_SCANCODE_0, '0'}, {SDL_SCANCODE_SPACE, 32}, {SDL_SCANCODE_APOSTROPHE, 39}, {SDL_SCANCODE_COMMA, 44}, {SDL_SCANCODE_MINUS, 45},
            {SDL_SCANCODE_PERIOD, 46}, {SDL_SCANCODE_SLASH, 47}, {SDL_SCANCODE_SEMICOLON, 59}, {SDL_SCANCODE_EQUALS, 61}, {SDL_SCANCODE_LEFTBRACKET, 91},
            {SDL_SCANCODE_BACKSLASH, 92}, {SDL_SCANCODE_RIGHTBRACKET, 93}, {SDL_SCANCODE_GRAVE, 96}, {SDL_SCANCODE_NONUSBACKSLASH, 161}, {SDL_SCANCODE_ESCAPE, 256},
            {SDL_SCANCODE_AC_BACK, 256}, {SDL_SCANCODE_RETURN, 257}, {SDL_SCANCODE_TAB, 258}, {SDL_SCANCODE_BACKSPACE, 259}, {SDL_SCANCODE_INSERT, 260},
            {SDL_SCANCODE_DELETE, 261}, {SDL_SCANCODE_RIGHT, 262}, {SDL_SCANCODE_LEFT, 263}, {SDL_SCANCODE_DOWN, 264}, {SDL_SCANCODE_UP, 265},
            {SDL_SCANCODE_PAGEUP, 266}, {SDL_SCANCODE_PAGEDOWN, 267}, {SDL_SCANCODE_HOME, 268}, {SDL_SCANCODE_END, 269}, {SDL_SCANCODE_CAPSLOCK, 280},
            {SDL_SCANCODE_SCROLLLOCK, 281}, {SDL_SCANCODE_NUMLOCKCLEAR, 282}, {SDL_SCANCODE_PRINTSCREEN, 283}, {SDL_SCANCODE_PAUSE, 284}, {SDL_SCANCODE_KP_0, 320},
            {SDL_SCANCODE_KP_PERIOD, 330}, {SDL_SCANCODE_KP_DIVIDE, 331}, {SDL_SCANCODE_KP_MULTIPLY, 332}, {SDL_SCANCODE_KP_MINUS, 333}, {SDL_SCANCODE_KP_PLUS, 334},
            {SDL_SCANCODE_KP_ENTER, 335}, {SDL_SCANCODE_KP_EQUALS, 336}, {SDL_SCANCODE_LSHIFT, 340}, {SDL_SCANCODE_LCTRL, 341}, {SDL_SCANCODE_LALT, 342},
            {SDL_SCANCODE_LGUI, 343}, {SDL_SCANCODE_RSHIFT, 344}, {SDL_SCANCODE_RCTRL, 345}, {SDL_SCANCODE_RALT, 346}, {SDL_SCANCODE_RGUI, 347},
            {SDL_SCANCODE_APPLICATION, 348}, {SDL_SCANCODE_MENU, 348},
        };
        for (auto& r : rest) map[r[0]] = r[1];
        return true;
    }();
    (void)made;
    return map;
}
static int modsNow() {
    SDL_Keymod m = SDL_GetModState();
    return !!(m & SDL_KMOD_SHIFT) | !!(m & SDL_KMOD_CTRL) << 1 | !!(m & SDL_KMOD_ALT) << 2 | !!(m & SDL_KMOD_GUI) << 3;
}

// Letters from the phone's keyboard come only while SDL "expects text", and the launcher brings that keyboard up for a tap
// on the field SDL names (TouchControls). 26.x tells whether a text field waits (glfwGetInputMode); older versions do not,
// so there letters are let through in every menu. None tells where the field is, but from 1.21.11 on the cursor over one
// turns into the text cursor, so a tap finds it. The chat is at the bottom, where the keyboard opens at once.
static void expectText(GLFWwindow* w) {
    int height = 0;
    SDL_GetWindowSize(w->sdl, nullptr, &height);
    bool on = w->cursorMode != CURSOR_DISABLED && (!w->imeKnown || w->ime);
    SDL_Rect field{};
    if (w->chat) field = {0, height * 92 / 100, 1, height * 8 / 100};
    else if (w->overText) field = {0, (int)w->y, 1, 1};
    int letters = on ? field.y : -1;
    if (letters == w->letters) return;
    w->letters = letters;
    if (!on) {
        SDL_StopTextInput(w->sdl);
        return;
    }
    SDL_SetTextInputArea(w->sdl, &field, 0);
    SDL_StartTextInput(w->sdl);
}

static void moveTo(GLFWwindow* w, double x, double y) {
    if (x == w->x && y == w->y) return;
    w->x = x;
    w->y = y;
    if (w->onCursor) w->onCursor(w, x, y);
}

static void handle(const SDL_Event& e) {
    GLFWwindow* w = only;
    if (!w) return;
    switch (e.type) {
    case SDL_EVENT_QUIT:
    case SDL_EVENT_WINDOW_CLOSE_REQUESTED:
        w->close = true;
        if (w->onClose) w->onClose(w);
        break;
    case SDL_EVENT_WINDOW_RESIZED:
        if (w->onSize) w->onSize(w, e.window.data1, e.window.data2);
        break;
    case SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED:
        if (w->onFramebuffer) w->onFramebuffer(w, e.window.data1, e.window.data2);
        break;
    case SDL_EVENT_WINDOW_EXPOSED:
        if (w->onRefresh) w->onRefresh(w);
        break;
    case SDL_EVENT_WINDOW_FOCUS_GAINED:
    case SDL_EVENT_WINDOW_FOCUS_LOST:
        if (w->onFocus) w->onFocus(w, e.type == SDL_EVENT_WINDOW_FOCUS_GAINED);
        break;
    case SDL_EVENT_WINDOW_MINIMIZED:
    case SDL_EVENT_WINDOW_RESTORED:
        if (w->onIconify) w->onIconify(w, e.type == SDL_EVENT_WINDOW_MINIMIZED);
        break;
    case SDL_EVENT_WINDOW_MOUSE_ENTER:
    case SDL_EVENT_WINDOW_MOUSE_LEAVE:
        if (w->onEnter) w->onEnter(w, e.type == SDL_EVENT_WINDOW_MOUSE_ENTER);
        break;
    case SDL_EVENT_MOUSE_MOTION:
        if (w->cursorMode == CURSOR_DISABLED) moveTo(w, w->x + e.motion.xrel, w->y + e.motion.yrel);
        else moveTo(w, e.motion.x, e.motion.y);
        break;
    case SDL_EVENT_MOUSE_BUTTON_DOWN:
    case SDL_EVENT_MOUSE_BUTTON_UP: {
        // the game may have moved the cursor itself, of which SDL knows nothing: a second tap on the same spot brings no motion
        if (w->cursorMode != CURSOR_DISABLED) moveTo(w, e.button.x, e.button.y);
        int b = e.button.button == SDL_BUTTON_MIDDLE ? 2 : e.button.button == SDL_BUTTON_RIGHT ? 1 : e.button.button - 1;
        if (b < 0 || b > 7) break;
        w->buttons[b] = e.button.down;
        if (w->onButton) w->onButton(w, b, e.button.down, modsNow());
        break;
    }
    case SDL_EVENT_MOUSE_WHEEL:
        if (w->onScroll) w->onScroll(w, -e.wheel.x, e.wheel.y);
        break;
    case SDL_EVENT_KEY_DOWN:
    case SDL_EVENT_KEY_UP: {
        int key = keyOf()[e.key.scancode];
        int action = !e.key.down ? 0 : e.key.repeat ? 2 : 1;
        if (key >= 0) w->keys[key] = e.key.down;
        if (e.key.down) {
            w->lastKey = key;
            w->lastKeyAt = SDL_GetTicks();
        }
        if (w->onKey) w->onKey(w, key, e.key.scancode, action, modsNow());
        break;
    }
    case SDL_EVENT_TEXT_INPUT: {
        const char* text = e.text.text;
        while (Uint32 c = SDL_StepUTF8(&text, nullptr)) {
            if (w->onChar) w->onChar(w, c);
            if (w->onCharMods) w->onCharMods(w, c, modsNow());
        }
        break;
    }
    }
}

static void handleAll() {
    SDL_Event e;
    while (SDL_PollEvent(&e)) handle(e);
    if (GLFWwindow* w = only) {
        if (ANativeWindow* now = surfaceNow(w); now != w->surface && (now || w->context)) {
            drawOn(w, now);
            if (!w->context) {
                // 26.2 gives up its lost Vulkan surface until the window grows again, as one brought back on a desktop does
                if (w->onFramebuffer) w->onFramebuffer(w, 0, 0);
                w->tellSize = true;
            }
        }
        if (w->tellSize) {
            w->tellSize = false;
            int x, y;
            SDL_GetWindowSize(w->sdl, &x, &y);
            if (w->onSize) w->onSize(w, x, y);
            SDL_GetWindowSizeInPixels(w->sdl, &x, &y);
            if (only == w && w->onFramebuffer) w->onFramebuffer(w, x, y);
        }
        if (w->imeAsked) w->ime = true;
        w->imeAsked = false;
        if (w->onIme) w->onIme(w);
        expectText(w);
    }
}

// ---- start and errors

static void defaults() {
    hints = {{CLIENT_API, OPENGL_API}, {VERSION_MAJOR, 1}, {VERSION_MINOR, 0}, {CREATION_API, NATIVE_CONTEXT}, {RESIZABLE, 1}, {VISIBLE, 1}, {DECORATED, 1}, {FOCUSED, 1},
             {AUTO_ICONIFY, 1}, {FOCUS_ON_SHOW, 1}, {CENTER_CURSOR, 1}};
}

API int glfwInit() {
    if (ready) return 1;
    // the launcher's buttons decide about the keyboard on the screen, SDL would show it with every text field
    SDL_SetHint(SDL_HINT_ENABLE_SCREEN_KEYBOARD, "0");
    if (!SDL_Init(SDL_INIT_VIDEO)) return fail(PLATFORM_ERROR, std::string("SDL: ") + SDL_GetError()), 0;
    setenv("SLASH_GLFW", "1", 1); // for native/vulkan.cpp
    SDL_AddEventWatch(leaving, nullptr);
    startTime = SDL_GetPerformanceCounter();
    defaults();
    ready = true;
    return 1;
}
API void glfwDestroyWindow(GLFWwindow*);
API void glfwTerminate() {
    if (!ready) return;
    glfwDestroyWindow(only);
    SDL_RemoveEventWatch(leaving, nullptr);
    SDL_QuitSubSystem(SDL_INIT_VIDEO);
    ready = false;
}
API void glfwInitHint(int, int) {}
API void glfwInitAllocator(const void*) {}
API void glfwInitVulkanLoader(void*) {}
API void glfwGetVersion(int* major, int* minor, int* rev) {
    if (major) *major = 3;
    if (minor) *minor = 4;
    if (rev) *rev = 0;
}
API const char* glfwGetVersionString() { return "3.4.0 SlashClient SDL3 Android"; }
API int glfwGetError(const char** text) {
    static thread_local std::string told;
    int code = std::exchange(errorCode, 0);
    told = errorText;
    if (text) *text = code ? told.c_str() : nullptr;
    return code;
}
API ErrorFn glfwSetErrorCallback(ErrorFn f) { return std::exchange(onError, f); }
// the game and its mods know the desktops only; this is the one of them with the fewest special cases
API int glfwGetPlatform() { NEED(0) return PLATFORM_X11; }
API int glfwPlatformSupported(int platform) { return platform == PLATFORM_X11; }

// ---- the screen

static const GLFWvidmode* mode() {
    static GLFWvidmode m;
    const SDL_DisplayMode* d = SDL_GetDesktopDisplayMode(SDL_GetPrimaryDisplay());
    m = {d ? d->w : 1280, d ? d->h : 720, 8, 8, 8, d && d->refresh_rate > 1 ? (int)(d->refresh_rate + .5f) : 60};
    return &m;
}
API GLFWmonitor** glfwGetMonitors(int* count) {
    static GLFWmonitor* all[] = {&screen};
    *count = 0;
    NEED(nullptr)
    *count = 1;
    return all;
}
API GLFWmonitor* glfwGetPrimaryMonitor() { NEED(nullptr) return &screen; }
API void glfwGetMonitorPos(GLFWmonitor*, int* x, int* y) {
    if (x) *x = 0;
    if (y) *y = 0;
}
API void glfwGetMonitorWorkarea(GLFWmonitor*, int* x, int* y, int* w, int* h) {
    if (x) *x = 0;
    if (y) *y = 0;
    if (w) *w = mode()->width;
    if (h) *h = mode()->height;
}
API void glfwGetMonitorPhysicalSize(GLFWmonitor*, int* w, int* h) {
    float scale = SDL_GetDisplayContentScale(SDL_GetPrimaryDisplay());
    float dpi = 160 * (scale > 0 ? scale : 1);
    if (w) *w = (int)(mode()->width / dpi * 25.4f);
    if (h) *h = (int)(mode()->height / dpi * 25.4f);
}
API void glfwGetMonitorContentScale(GLFWmonitor*, float* x, float* y) {
    if (x) *x = 1;
    if (y) *y = 1;
}
API const char* glfwGetMonitorName(GLFWmonitor*) {
    const char* name = SDL_GetDisplayName(SDL_GetPrimaryDisplay());
    return name ? name : "Android";
}
API void glfwSetMonitorUserPointer(GLFWmonitor* m, void* p) { m->user = p; }
API void* glfwGetMonitorUserPointer(GLFWmonitor* m) { return m->user; }
API MonitorFn glfwSetMonitorCallback(MonitorFn f) { return std::exchange(onMonitor, f); }
API const GLFWvidmode* glfwGetVideoModes(GLFWmonitor*, int* count) {
    *count = 1;
    return mode();
}
API const GLFWvidmode* glfwGetVideoMode(GLFWmonitor*) { return mode(); }
API void glfwSetGamma(GLFWmonitor*, float) {}
API const GLFWgammaramp* glfwGetGammaRamp(GLFWmonitor*) { return fail(FEATURE_UNAVAILABLE, "A phone has no gamma ramp"), nullptr; }
API void glfwSetGammaRamp(GLFWmonitor*, const GLFWgammaramp*) {}

// ---- the window

API void glfwDefaultWindowHints() { defaults(); }
API void glfwWindowHint(int hint, int value) { hints[hint] = value; }
API void glfwWindowHintString(int, const char*) {}

API GLFWwindow* glfwCreateWindow(int width, int height, const char* title, GLFWmonitor* monitor, GLFWwindow* share) {
    NEED(nullptr)
    if (only) return fail(PLATFORM_ERROR, "Android has only one window"), nullptr;
    bool opengl = hints[CLIENT_API] != 0;
    if (opengl && !loadGl()) return fail(API_UNAVAILABLE, "OpenGL is not available"), nullptr;
    auto* w = new GLFWwindow;
    SDL_PropertiesID props = SDL_CreateProperties();
    SDL_SetStringProperty(props, SDL_PROP_WINDOW_CREATE_TITLE_STRING, title);
    SDL_SetNumberProperty(props, SDL_PROP_WINDOW_CREATE_WIDTH_NUMBER, width);
    SDL_SetNumberProperty(props, SDL_PROP_WINDOW_CREATE_HEIGHT_NUMBER, height);
    SDL_SetBooleanProperty(props, SDL_PROP_WINDOW_CREATE_RESIZABLE_BOOLEAN, true);
    SDL_SetBooleanProperty(props, SDL_PROP_WINDOW_CREATE_VULKAN_BOOLEAN, !opengl);
    // SDL has nothing to do with our OpenGL and must leave it alone when the player leaves and comes back
    SDL_SetBooleanProperty(props, SDL_PROP_WINDOW_CREATE_EXTERNAL_GRAPHICS_CONTEXT_BOOLEAN, opengl);
    w->sdl = SDL_CreateWindowWithProperties(props);
    SDL_DestroyProperties(props);
    if (!w->sdl) {
        delete w;
        return fail(PLATFORM_ERROR, std::string("SDL: ") + SDL_GetError()), nullptr;
    }
    w->title = title;
    w->hints = hints;
    w->monitor = monitor;
    ANativeWindow* surface = surfaceNow(w);
    if (opengl) {
        w->context = gl.create(surface, hints[VERSION_MAJOR], hints[VERSION_MINOR], hints[PROFILE] == CORE_PROFILE, share ? share->context : nullptr);
        if (!w->context) {
            const char* why = gl.error();
            SDL_DestroyWindow(w->sdl);
            delete w;
            return fail(VERSION_UNAVAILABLE, why ? why : "No such OpenGL"), nullptr;
        }
    }
    if ((w->surface = surface)) ANativeWindow_acquire(surface);
    int realWidth, realHeight;
    SDL_GetWindowSize(w->sdl, &realWidth, &realHeight);
    w->tellSize = realWidth != width || realHeight != height;
    only = w;
    expectText(w);
    return w;
}
API void glfwMakeContextCurrent(GLFWwindow*);
API void glfwDestroyWindow(GLFWwindow* w) {
    if (!w) return;
    if (current == w) glfwMakeContextCurrent(nullptr);
    if (w->context) gl.destroy(w->context);
    if (w->surface) ANativeWindow_release(w->surface);
    if (only == w) only = nullptr;
    SDL_DestroyWindow(w->sdl);
    delete w;
}
API int glfwWindowShouldClose(GLFWwindow* w) { return w->close; }
API void glfwSetWindowShouldClose(GLFWwindow* w, int close) { w->close = close; }
API const char* glfwGetWindowTitle(GLFWwindow* w) { return w->title.c_str(); }
API void glfwSetWindowTitle(GLFWwindow* w, const char* title) {
    w->title = title;
    SDL_SetWindowTitle(w->sdl, title);
}
API void glfwSetWindowIcon(GLFWwindow*, int, const GLFWimage*) {}
API void glfwGetWindowPos(GLFWwindow*, int* x, int* y) { glfwGetMonitorPos(&screen, x, y); }
API void glfwSetWindowPos(GLFWwindow*, int, int) {}
API void glfwGetWindowSize(GLFWwindow* w, int* x, int* y) { SDL_GetWindowSize(w->sdl, x, y); }
API void glfwSetWindowSizeLimits(GLFWwindow*, int, int, int, int) {}
API void glfwSetWindowAspectRatio(GLFWwindow*, int, int) {}
// The window keeps the size of the screen. The game already counts with the size it asked for, so it hears the real one.
API void glfwSetWindowSize(GLFWwindow* w, int, int) { w->tellSize = true; }
API void glfwGetFramebufferSize(GLFWwindow* w, int* x, int* y) { SDL_GetWindowSizeInPixels(w->sdl, x, y); }
API void glfwGetWindowFrameSize(GLFWwindow*, int* l, int* t, int* r, int* b) {
    for (int* p : {l, t, r, b}) if (p) *p = 0;
}
API void glfwGetWindowContentScale(GLFWwindow*, float* x, float* y) { glfwGetMonitorContentScale(&screen, x, y); }
API float glfwGetWindowOpacity(GLFWwindow*) { return 1; }
API void glfwSetWindowOpacity(GLFWwindow*, float) {}
API void glfwIconifyWindow(GLFWwindow* w) { SDL_MinimizeWindow(w->sdl); }
API void glfwRestoreWindow(GLFWwindow*) {}
API void glfwMaximizeWindow(GLFWwindow*) {}
API void glfwShowWindow(GLFWwindow* w) { SDL_ShowWindow(w->sdl); }
API void glfwHideWindow(GLFWwindow*) {}
API void glfwFocusWindow(GLFWwindow*) {}
API void glfwRequestWindowAttention(GLFWwindow*) {}
API GLFWmonitor* glfwGetWindowMonitor(GLFWwindow* w) { return w->monitor; }
API void glfwSetWindowMonitor(GLFWwindow* w, GLFWmonitor* m, int, int, int, int, int) {
    w->monitor = m;
    w->tellSize = true;
}
API int glfwGetWindowAttrib(GLFWwindow* w, int what) {
    SDL_WindowFlags flags = SDL_GetWindowFlags(w->sdl);
    switch (what) {
    case FOCUSED: return !!(flags & SDL_WINDOW_INPUT_FOCUS);
    case HOVERED: return !!(flags & SDL_WINDOW_MOUSE_FOCUS);
    case ICONIFIED: return !!(flags & SDL_WINDOW_MINIMIZED);
    case VISIBLE: return 1;
    default: return w->hints[what];
    }
}
API void glfwSetWindowAttrib(GLFWwindow* w, int what, int value) { w->hints[what] = value; }
API void glfwSetWindowUserPointer(GLFWwindow* w, void* p) { w->user = p; }
API void* glfwGetWindowUserPointer(GLFWwindow* w) { return w->user; }

#define ON(name, type, field) API type glfwSet##name##Callback(GLFWwindow* w, type f) { return std::exchange(w->field, f); }
ON(WindowPos, Int2Fn, onPos)
ON(WindowSize, Int2Fn, onSize)
ON(WindowClose, VoidFn, onClose)
ON(WindowRefresh, VoidFn, onRefresh)
ON(WindowFocus, IntFn, onFocus)
ON(WindowIconify, IntFn, onIconify)
ON(WindowMaximize, IntFn, onMaximize)
ON(FramebufferSize, Int2Fn, onFramebuffer)
ON(WindowContentScale, FloatFn, onScale)
ON(Key, KeyFn, onKey)
ON(Char, CharFn, onChar)
ON(CharMods, CharModsFn, onCharMods)
ON(MouseButton, ButtonFn, onButton)
ON(CursorPos, DoubleFn, onCursor)
ON(CursorEnter, IntFn, onEnter)
ON(Scroll, DoubleFn, onScroll)
ON(Drop, DropFn, onDrop)
ON(Preedit, PreeditFn, onPreedit)
ON(PreeditCandidate, CandidateFn, onCandidate)
API VoidFn glfwSetIMEStatusCallback(GLFWwindow* w, VoidFn f) {
    // only a game that tells when it wants text asks for this
    if (f) w->imeKnown = true;
    return std::exchange(w->onIme, f);
}

// ---- events and input

API void glfwPollEvents() { NEED() handleAll(); }
API void glfwWaitEvents() {
    NEED()
    SDL_WaitEvent(nullptr);
    handleAll();
}
API void glfwWaitEventsTimeout(double seconds) {
    NEED()
    SDL_WaitEventTimeout(nullptr, (Sint32)(seconds * 1000));
    handleAll();
}
API void glfwPostEmptyEvent() {
    SDL_Event e{};
    e.type = SDL_EVENT_USER;
    SDL_PushEvent(&e);
}

// "IME" is the player's own switch on a keyboard for Chinese and the like, which 26.x never turns on, but it asks for it
// after every status callback and, when no text field waits, turns it off at once. So it is always told "on", at every
// look at the events: when no "off" follows, a field waits.
API int glfwGetInputMode(GLFWwindow* w, int what) {
    if (what == IME) return w->imeAsked = true;
    return what == CURSOR ? w->cursorMode : w->modes[what];
}
API void glfwSetInputMode(GLFWwindow* w, int what, int value) {
    if (what == IME) {
        w->imeKnown = true;
        w->imeAsked = false;
        w->ime = value;
        return;
    }
    if (what != CURSOR) {
        w->modes[what] = value;
        return;
    }
    if (value < CURSOR_NORMAL || value > CURSOR_CAPTURED) return fail(INVALID_ENUM, "Invalid cursor mode");
    if (value == w->cursorMode) return;
    bool was = w->cursorMode == CURSOR_DISABLED, now = value == CURSOR_DISABLED;
    w->cursorMode = value;
    if (now) {
        w->backX = w->x;
        w->backY = w->y;
        w->chat = false;
    } else if (was) {
        w->x = w->backX;
        w->y = w->backY;
        // shortcut: the chat is known by its usual keys, which the launcher's button presses too; a player who changed them opens the keyboard with its button
        w->chat = (w->lastKey == 'T' || w->lastKey == '/') && SDL_GetTicks() - w->lastKeyAt < 500;
    }
    if (was != now) {
        // also how the launcher knows whether a world or a menu is on screen
        SDL_SetWindowRelativeMouseMode(w->sdl, now);
        expectText(w);
    }
    if (value == CURSOR_HIDDEN) SDL_HideCursor();
    else SDL_ShowCursor();
}
API int glfwRawMouseMotionSupported() { return 0; }
API int glfwGetKeyScancode(int key) {
    for (int i = 0; key >= 0 && i < SDL_SCANCODE_COUNT; i++) if (keyOf()[i] == key) return i;
    return -1;
}
API const char* glfwGetKeyName(int key, int scancode) {
    static char name[8];
    if (key >= 0) scancode = key > 32 && key < 256 ? glfwGetKeyScancode(key) : -1;
    if (scancode < 0 || scancode >= SDL_SCANCODE_COUNT || keyOf()[scancode] <= 32 || keyOf()[scancode] >= 256) return nullptr;
    SDL_Keycode c = SDL_GetKeyFromScancode((SDL_Scancode)scancode, SDL_KMOD_NONE, false);
    if (c <= 32 || c & (SDLK_SCANCODE_MASK | SDLK_EXTENDED_MASK)) return nullptr;
    *SDL_UCS4ToUTF8(c, name) = 0;
    return name;
}
API int glfwGetKey(GLFWwindow* w, int key) {
    if (key < 0 || key > KEY_LAST) return fail(INVALID_ENUM, "Invalid key"), 0;
    return w->keys[key];
}
API int glfwGetMouseButton(GLFWwindow* w, int button) {
    if (button < 0 || button > 7) return fail(INVALID_ENUM, "Invalid mouse button"), 0;
    return w->buttons[button];
}
API void glfwGetCursorPos(GLFWwindow* w, double* x, double* y) {
    if (x) *x = w->x;
    if (y) *y = w->y;
}
API void glfwSetCursorPos(GLFWwindow* w, double x, double y) {
    w->x = x;
    w->y = y;
}
API GLFWcursor* glfwCreateCursor(const GLFWimage* image, int x, int y) {
    SDL_Surface* s = SDL_CreateSurfaceFrom(image->width, image->height, SDL_PIXELFORMAT_RGBA32, image->pixels, image->width * 4);
    SDL_Cursor* c = SDL_CreateColorCursor(s, x, y);
    SDL_DestroySurface(s);
    return c ? new GLFWcursor{c, false} : (fail(PLATFORM_ERROR, SDL_GetError()), nullptr);
}
API GLFWcursor* glfwCreateStandardCursor(int shape) {
    static const SDL_SystemCursor all[] = {SDL_SYSTEM_CURSOR_DEFAULT, SDL_SYSTEM_CURSOR_TEXT, SDL_SYSTEM_CURSOR_CROSSHAIR, SDL_SYSTEM_CURSOR_POINTER, SDL_SYSTEM_CURSOR_EW_RESIZE,
        SDL_SYSTEM_CURSOR_NS_RESIZE, SDL_SYSTEM_CURSOR_NWSE_RESIZE, SDL_SYSTEM_CURSOR_NESW_RESIZE, SDL_SYSTEM_CURSOR_MOVE, SDL_SYSTEM_CURSOR_NOT_ALLOWED};
    if (shape < 0x36001 || shape > 0x3600A) return fail(INVALID_ENUM, "Invalid standard cursor"), nullptr;
    // also when Android has no such picture: expectText goes by the shape
    return new GLFWcursor{SDL_CreateSystemCursor(all[shape - 0x36001]), shape == 0x36002};
}
API void glfwDestroyCursor(GLFWcursor* c) {
    if (!c) return;
    SDL_DestroyCursor(c->sdl);
    delete c;
}
API void glfwSetCursor(GLFWwindow* w, GLFWcursor* c) {
    w->overText = c && c->text;
    SDL_SetCursor(c && c->sdl ? c->sdl : SDL_GetDefaultCursor());
}
API void glfwGetPreeditCursorRectangle(GLFWwindow* w, int* x, int* y, int* width, int* height) {
    SDL_Rect r{};
    SDL_GetTextInputArea(w->sdl, &r, nullptr);
    if (x) *x = r.x;
    if (y) *y = r.y;
    if (width) *width = r.w;
    if (height) *height = r.h;
}
API void glfwSetPreeditCursorRectangle(GLFWwindow*, int, int, int, int) {} // only comes with composed text, which we do not pass on
API void glfwResetPreeditText(GLFWwindow* w) { SDL_ClearComposition(w->sdl); }
API unsigned int* glfwGetPreeditCandidate(GLFWwindow*, int, int* count) {
    if (count) *count = 0;
    return nullptr;
}

// ---- no gamepads: they would need their own screen of settings in the launcher first

API int glfwJoystickPresent(int) { return 0; }
API const float* glfwGetJoystickAxes(int, int* count) { return *count = 0, nullptr; }
API const unsigned char* glfwGetJoystickButtons(int, int* count) { return *count = 0, nullptr; }
API const unsigned char* glfwGetJoystickHats(int, int* count) { return *count = 0, nullptr; }
API const char* glfwGetJoystickName(int) { return nullptr; }
API const char* glfwGetJoystickGUID(int) { return nullptr; }
API void glfwSetJoystickUserPointer(int, void*) {}
API void* glfwGetJoystickUserPointer(int) { return nullptr; }
API int glfwJoystickIsGamepad(int) { return 0; }
API JoystickFn glfwSetJoystickCallback(JoystickFn f) { return std::exchange(onJoystick, f); }
API int glfwUpdateGamepadMappings(const char*) { return 1; }
API const char* glfwGetGamepadName(int) { return nullptr; }
API int glfwGetGamepadState(int, GLFWgamepadstate* s) { return *s = {}, 0; }

// ---- clipboard and time

API void glfwSetClipboardString(GLFWwindow*, const char* text) { SDL_SetClipboardText(text); }
API const char* glfwGetClipboardString(GLFWwindow*) {
    static std::string kept;
    char* text = SDL_GetClipboardText();
    kept = text ? text : "";
    SDL_free(text);
    return kept.empty() ? (fail(FORMAT_UNAVAILABLE, "The clipboard holds no text"), nullptr) : kept.c_str();
}
API uint64_t glfwGetTimerValue() { return SDL_GetPerformanceCounter(); }
API uint64_t glfwGetTimerFrequency() { return SDL_GetPerformanceFrequency(); }
API double glfwGetTime() { return (double)(SDL_GetPerformanceCounter() - startTime) / (double)SDL_GetPerformanceFrequency(); }
API void glfwSetTime(double t) { startTime = SDL_GetPerformanceCounter() - (Uint64)(t * (double)SDL_GetPerformanceFrequency()); }

// ---- the context

API void glfwMakeContextCurrent(GLFWwindow* w) {
    if (w && !w->context) return fail(NO_WINDOW_CONTEXT, "The window has no OpenGL");
    if (!w && !current) return;
    if (!gl.makeCurrent(w ? w->context : nullptr)) return fail(PLATFORM_ERROR, gl.error());
    current = w;
}
API GLFWwindow* glfwGetCurrentContext() { return current; }
API void glfwSwapBuffers(GLFWwindow* w) {
    if (!w->context) return fail(NO_WINDOW_CONTEXT, "The window has no OpenGL");
    drawOn(w, surfaceNow(w));
    static bool phone = !strcmp(SDL_GetCurrentVideoDriver(), "android"); // the tests run without a screen
    if (w->surface || !phone) gl.swap(w->context);
    static void* counter = phone ? dlopen("libslashvulkan.so", RTLD_NOW) : nullptr;
    static auto counted = counter ? (void (*)())dlsym(counter, "slashFrame") : nullptr;
    if (counted) counted(); // for the benchmark
}
API void glfwSwapInterval(int interval) {
    if (!current) return fail(NO_CURRENT_CONTEXT, "No OpenGL context is current");
    gl.interval(interval);
}
API Proc glfwGetProcAddress(const char* name) { return gl.error ? (Proc)gl.proc(name) : nullptr; }
API int glfwExtensionSupported(const char* name) {
    if (!current) return fail(NO_CURRENT_CONTEXT, "No OpenGL context is current"), 0;
    auto count = (void (*)(unsigned, int*))gl.proc("glGetIntegerv");
    auto text = (const unsigned char* (*)(unsigned, unsigned))gl.proc("glGetStringi");
    int n = 0;
    if (count && text) count(0x821D, &n); // GL_NUM_EXTENSIONS, GL_EXTENSIONS
    for (int i = 0; i < n; i++) if (!strcmp((const char*)text(0x1F03, i), name)) return 1;
    return 0;
}
// LWJGL on Linux asks its OpenGL library for this one, so with -Dorg.lwjgl.opengl.libname=libglfw.so it finds all of OpenGL here.
API Proc glXGetProcAddress(const char* name) { return loadGl() ? (Proc)gl.proc(name) : nullptr; }

// ---- Vulkan, for 26.2; the calls themselves go through native/vulkan.cpp, as in the newer versions

API int glfwVulkanSupported() {
    NEED(0)
    return SDL_Vulkan_LoadLibrary(nullptr);
}
API const char** glfwGetRequiredInstanceExtensions(uint32_t* count) {
    *count = 0;
    NEED(nullptr)
    return SDL_Vulkan_LoadLibrary(nullptr) ? (const char**)SDL_Vulkan_GetInstanceExtensions(count) : nullptr;
}
API Proc glfwGetInstanceProcAddress(VkInstance instance, const char* name) {
    if (!SDL_Vulkan_LoadLibrary(nullptr)) return nullptr;
    auto get = (Proc (*)(VkInstance, const char*))SDL_Vulkan_GetVkGetInstanceProcAddr();
    return get ? get(instance, name) : nullptr;
}
API int glfwGetPhysicalDevicePresentationSupport(VkInstance instance, VkPhysicalDevice device, uint32_t family) {
    return SDL_Vulkan_GetPresentationSupport(instance, device, family);
}
API int glfwCreateWindowSurface(VkInstance instance, GLFWwindow* w, const VkAllocationCallbacks* allocator, VkSurfaceKHR* surface) {
    if (SDL_Vulkan_CreateSurface(w->sdl, instance, allocator, surface)) return 0;
    fail(PLATFORM_ERROR, std::string("SDL: ") + SDL_GetError());
    return -3; // VK_ERROR_INITIALIZATION_FAILED
}
