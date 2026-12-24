// The two things only C++ parts of Bannerlator do for us: reading the frame generation shaders out
// of the user's own Lossless.dll, and opening a driver file inside an app, which Android normally
// allows only for its own libraries.

#include "../bannerlator/thirdparty/linkernsbypass/android_linker_ns.h"
#include "../bannerlator/winlator/lsfg/lsfg_dll.h"

#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include <string>

static void say(const char* what) {
    __android_log_print(ANDROID_LOG_INFO, "dgextra", "%s: %s", what, dlerror());
}

// Opens a library together with the system parts it needs. Null: it cannot be done here.
extern "C" __attribute__((visibility("default"))) void* dg_open_driver(const char* path) {
    if (!linkernsbypass_load_status()) return nullptr;
    const std::string file(path), folder(file.substr(0, file.rfind('/')));
    android_namespace_t* space = android_create_namespace("directgames-driver", folder.c_str(), nullptr, ANDROID_NAMESPACE_TYPE_SHARED, nullptr, nullptr);
    if (!space || !linkernsbypass_link_namespace_to_default_all_libs(space)) { say("no room for a driver"); return nullptr; }
    void* handle = linkernsbypass_namespace_dlopen(path, RTLD_NOW | RTLD_LOCAL, space);
    if (!handle) say("driver");
    return handle;
}

// 0 = the shaders are ready in `cache`, otherwise Bannerlator's reason (see Lossless.kt).
extern "C" __attribute__((visibility("default"))) int dg_lsfg_prepare(const char* dll, const char* cache) {
    bool same = false;
    if (lsfg::cacheMatchesSource(cache, dll, same) == lsfg::DllStatus::Ok && same) return 0;
    return static_cast<int>(lsfg::buildCache(dll, cache, false));
}

extern "C" JNIEXPORT jint JNICALL Java_com_directgames_core_Lossless_prepare(JNIEnv* env, jclass, jstring dll, jstring cache) {
    const char* d = env->GetStringUTFChars(dll, nullptr);
    const char* c = env->GetStringUTFChars(cache, nullptr);
    const int status = d && c ? dg_lsfg_prepare(d, c) : 1;
    if (d) env->ReleaseStringUTFChars(dll, d);
    if (c) env->ReleaseStringUTFChars(cache, c);
    return status;
}
