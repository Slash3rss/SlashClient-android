// The windows with a message or a file that older versions ask for through LWJGL's "tinyfd", which on a desktop starts
// other programs. Here a message is Android's own window; there is no choosing of files, as if the player had cancelled.
#include <SDL3/SDL.h>
#include <jni.h>
#include <string.h>

#define TINYFD(type, name) extern "C" JNIEXPORT type JNICALL Java_org_lwjgl_util_tinyfd_TinyFileDialogs_##name
static const char* text(jlong p) { return p ? (const char*)p : ""; }

// Java looks for this in the libraries we need too: without our own it would run SDL's again and SDL would lose Android's Java
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM*, void*) { return JNI_VERSION_1_8; }

TINYFD(jint, ntinyfd_1messageBox)(JNIEnv*, jclass, jlong title, jlong message, jlong type, jlong icon, jint first) {
    const char* t = text(type);
    bool yes = !strncmp(t, "yesno", 5), cancel = strstr(t, "cancel");
    int n = 0, chosen = 0;
    SDL_MessageBoxButtonData buttons[3];
    auto add = [&](int id, const char* name) {
        buttons[n++] = {id == first ? SDL_MESSAGEBOX_BUTTON_RETURNKEY_DEFAULT : id ? 0u : SDL_MESSAGEBOX_BUTTON_ESCAPEKEY_DEFAULT, id, name};
    };
    // 1 is yes or OK, 0 the refusal, but with all three "no" is 2
    add(1, yes ? "Yes" : "OK");
    if (yes) add(cancel ? 2 : 0, "No");
    if (cancel) add(0, "Cancel");
    SDL_MessageBoxData box{!strcmp(text(icon), "error") ? SDL_MESSAGEBOX_ERROR : SDL_MESSAGEBOX_INFORMATION, nullptr, text(title), text(message), n, buttons, nullptr};
    return SDL_ShowMessageBox(&box, &chosen) && chosen > 0 ? chosen : 0;
}
TINYFD(jint, ntinyfd_1notifyPopup)(JNIEnv*, jclass, jlong, jlong, jlong) { return 0; }
TINYFD(jlong, ntinyfd_1inputBox)(JNIEnv*, jclass, jlong, jlong, jlong) { return 0; }
TINYFD(jlong, ntinyfd_1saveFileDialog)(JNIEnv*, jclass, jlong, jlong, jint, jlong, jlong) { return 0; }
TINYFD(jlong, ntinyfd_1openFileDialog)(JNIEnv*, jclass, jlong, jlong, jint, jlong, jlong, jint) { return 0; }
TINYFD(jlong, ntinyfd_1selectFolderDialog)(JNIEnv*, jclass, jlong, jlong) { return 0; }
TINYFD(jlong, ntinyfd_1colorChooser)(JNIEnv*, jclass, jlong, jlong, jlong, jlong) { return 0; }
TINYFD(jlong, ntinyfd_1getGlobalChar)(JNIEnv*, jclass, jlong name) { return !strcmp(text(name), "tinyfd_version") ? (jlong) "3.19.1" : 0; }
TINYFD(jint, ntinyfd_1getGlobalInt)(JNIEnv*, jclass, jlong) { return -1; }
TINYFD(jint, ntinyfd_1setGlobalInt)(JNIEnv*, jclass, jlong, jint) { return -1; }
TINYFD(void, tinyfd_1beep)(JNIEnv*, jclass) {}
