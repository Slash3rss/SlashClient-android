// Stands in for libslashgl.so in the tests of the window only: Android's own OpenGL ES, called "3.3" to please LWJGL.
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include <android/native_window.h>
#include <string.h>
#define API extern "C" __attribute__((visibility("default")))
struct Context { EGLSurface surface; EGLContext context; };
static EGLDisplay display;
static EGLConfig config;
static EGLSurface surfaceOf(ANativeWindow* w) {
    static const EGLint tiny[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
    return w ? eglCreateWindowSurface(display, config, w, nullptr) : eglCreatePbufferSurface(display, config, tiny);
}
API void* slashgl_create(ANativeWindow* w, int major, int minor, int core, void*) {
    __android_log_print(ANDROID_LOG_INFO, "SlashGame", "stub: window %p, OpenGL %d.%d core %d", w, major, minor, core);
    display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    eglInitialize(display, nullptr, nullptr);
    static const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT, EGL_RED_SIZE, 8, EGL_DEPTH_SIZE, 24, EGL_NONE};
    static const EGLint three[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLint n = 0;
    if (!eglChooseConfig(display, want, &config, 1, &n) || !n) return nullptr;
    EGLContext c = eglCreateContext(display, config, EGL_NO_CONTEXT, three);
    return c ? new Context{surfaceOf(w), c} : nullptr;
}
API int slashgl_make_current(void* p) {
    auto* c = (Context*)p;
    return c ? eglMakeCurrent(display, c->surface, c->surface, c->context) : eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
}
API void slashgl_swap(void* p) { eglSwapBuffers(display, ((Context*)p)->surface); }
API void slashgl_swap_interval(int i) { eglSwapInterval(display, i); }
API void slashgl_window(void* p, ANativeWindow* w) {
    __android_log_print(ANDROID_LOG_INFO, "SlashGame", "stub: new window %p", w);
    auto* c = (Context*)p;
    EGLSurface old = c->surface;
    c->surface = surfaceOf(w);
    slashgl_make_current(p);
    eglDestroySurface(display, old);
}
API void slashgl_destroy(void* p) {
    eglDestroySurface(display, ((Context*)p)->surface);
    eglDestroyContext(display, ((Context*)p)->context);
    delete (Context*)p;
}
static const GLubyte* text(GLenum what) { return what == GL_VERSION ? (const GLubyte*)"3.3.0 test" : glGetString(what); }
static void number(GLenum what, GLint* out) {
    if (what == GL_MAJOR_VERSION || what == GL_MINOR_VERSION) *out = 3;
    else glGetIntegerv(what, out);
}
static long nothing() { return 0; }
API void* slashgl_proc(const char* name) {
    void* f = !strcmp(name, "glGetString") ? (void*)text : !strcmp(name, "glGetIntegerv") ? (void*)number : (void*)eglGetProcAddress(name);
    return f ? f : (void*)nothing; // LWJGL counts a version as there only when all its functions are
}
API const char* slashgl_error() { return "the test's OpenGL failed"; }
