// Desktop OpenGL (3.2 core and newer) on an Android window, for the game versions that do not draw with Vulkan.
// Every call about a context comes from the thread that uses it, as with any OpenGL window library.
#pragma once
#ifdef __cplusplus
extern "C" {
#endif
struct ANativeWindow;

void* slashgl_create(struct ANativeWindow* window, int major, int minor, int core, void* share); // the context or NULL
int   slashgl_make_current(void* context);              // NULL lets go of the current one; 1 = worked
void  slashgl_swap(void* context);
void  slashgl_swap_interval(int interval);
void  slashgl_window(void* context, struct ANativeWindow* window); // the new window after coming back to the game, NULL when it is gone
void  slashgl_destroy(void* context);
void* slashgl_proc(const char* name);                   // any OpenGL function, for LWJGL and glfwGetProcAddress
const char* slashgl_error(void);                        // what went wrong last
#ifdef __cplusplus
}
#endif
