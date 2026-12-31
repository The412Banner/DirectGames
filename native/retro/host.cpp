#include "host.h"
#include "audio.h"
#include "gl.h"
#include "vk.h"
#include <android/log.h>
#include <condition_variable>
#include <cstdarg>
#include <deque>
#include <fstream>
#include <map>
#include <memory>
#include <sstream>
#include <sys/stat.h>
#include <sys/resource.h>
#include <thread>
#include <chrono>
#include <unordered_map>
#include <zlib.h>

using Clock = std::chrono::steady_clock;

static FILE* logFile = nullptr;
void say(const char* format, ...) {
    char line[1800]; va_list a; va_start(a, format); vsnprintf(line, sizeof line, format, a); va_end(a);
    size_t n = strlen(line); while (n && line[n - 1] == '\n') line[--n] = 0;
    __android_log_write(ANDROID_LOG_INFO, "dgretro", line);
    if (logFile) { fprintf(logFile, "%s\n", line); fflush(logFile); } else fprintf(stderr, "%s\n", line);
}
/** Also to go on after the file was cleaned for sharing, which makes it a new one. */
void logTo(const char* file) { FILE* f = fopen(file, "a"); if (f) logFile = f; }

namespace {

struct Core {
#define FUNCTIONS(X) X(retro_init) X(retro_deinit) X(retro_api_version) X(retro_get_system_info) X(retro_get_system_av_info) X(retro_set_environment) X(retro_set_video_refresh) X(retro_set_audio_sample) X(retro_set_audio_sample_batch) \
    X(retro_set_input_poll) X(retro_set_input_state) X(retro_set_controller_port_device) X(retro_reset) X(retro_run) X(retro_serialize_size) X(retro_serialize) X(retro_unserialize) X(retro_cheat_reset) X(retro_cheat_set) \
    X(retro_load_game) X(retro_unload_game) X(retro_get_memory_data) X(retro_get_memory_size)
#define X(f) decltype(&::f) f = nullptr;
    FUNCTIONS(X)
#undef X
    void* library = nullptr;
    std::string load(const char* file) {
        library = dlopen(file, RTLD_NOW | RTLD_LOCAL);
        if (!library) { const char* e = dlerror(); return std::string("The engine does not start: ") + (e ? e : "?"); }
#define X(f) f = reinterpret_cast<decltype(f)>(dlsym(library, #f)); if (!f) return "The engine lacks " #f;
        FUNCTIONS(X)
#undef X
        return "";
    }
};

struct Option { std::string key, name, info, group, standard; std::vector<std::pair<std::string, std::string>> values; bool visible = true; };

struct State {
    host::Start start;
    Core core;
    Gl gl;
    Vk vk{gl};
    Audio audio;

    std::mutex lock;                    // options, orders, window, messages
    std::condition_variable changed;
    std::vector<Option> options;
    std::vector<std::pair<std::string, std::string>> groups;
    std::map<std::string, std::string> values;
    std::unordered_map<std::string, std::string> handed;      // what get_variable returned: stays valid
    std::atomic<bool> fresh{false}, sort{false};
    // Asked of the engine by its own thread only.
    std::atomic<bool> states{false}; std::atomic<int> discCount{0}, discNow{0};
    std::deque<std::string> messages;
    struct Task { int ticket, what; float number; std::string text; };
    std::deque<Task> tasks;
    std::map<int, int> outcomes; int ticket = 0;

    ANativeWindow* window = nullptr; bool windowChanged = false;
    ANativeWindow* second = nullptr; bool secondChanged = false; bool split = false;
    std::atomic<bool> quit{false}, running{false};
    bool paused = false;
    std::atomic<float> speed{1};
    std::atomic<int> look{0};

    int format = 0;                     // 0RGB1555 unless told otherwise
    int rotation = 0;
    bool hardware = false, vulkan = false, framed = false; retro_hw_render_callback hw{};
    retro_system_av_info av{};
    std::atomic<bool> avChanged{false};
    GLuint shown = 0; int shownW = 0, shownH = 0, texW = 0, texH = 0; bool below = false; bool dirty = false;
    retro_keyboard_event_t keyboard = nullptr;
    retro_disk_control_ext_callback discs{}; bool hasDiscs = false, extDiscs = false;
    retro_audio_buffer_status_callback_t audioStatus = nullptr;
    retro_frame_time_callback frameTime{};
    retro_core_options_update_display_callback_t updateDisplay = nullptr;
    std::vector<std::vector<std::pair<unsigned, std::string>>> controllers;
    std::map<unsigned, std::string> buttons;
    retro_fastforwarding_override faster{};
    std::atomic<int> devices[4]{1, 1, 1, 1};

    struct Pad { std::atomic<int> buttons{0}, fresh{0}; int now = 0; std::atomic<int16_t> axis[4]{}; std::atomic<int16_t> trigger[2]{}; } pads[4];
    std::atomic<float> px{0}, py{0}; std::atomic<bool> pdown{false}, pfresh{false}; bool pnow = false; int phold = 0;
    std::atomic<int> mx{0}, my{0}, mb{0}; int fx = 0, fy = 0;
    std::atomic<bool> keys[512]{};
    std::atomic<int> rumble[4]{};

    std::atomic<long long> frames{0}, drawnFrames{0};
    bool once = false; int same = 0;
    int loud = 0, seconds = 0; bool black = true;
    std::atomic<float> fps{0}, slow{0}, busy{0};
    std::vector<uint8_t> saved;         // battery memory as last written
    std::string saveFile;
};

State* S = nullptr;
std::mutex life;

std::string json(const std::string& s) {
    std::string o = "\"";
    for (unsigned char c : s) { if (c == '"' || c == '\\') { o += '\\'; o += char(c); } else if (c == '\n') o += "\\n"; else if (c < 32) o += ' '; else o += char(c); }
    return o + "\"";
}
std::string text(const char* s) { return s ? s : ""; }

// ---- settings

void take(const retro_core_option_v2_category* c, const retro_core_option_v2_definition* d, const retro_core_option_v2_definition* local) {
    std::lock_guard l(S->lock);
    S->options.clear(); S->groups.clear();
    for (; c && c->key; c++) S->groups.emplace_back(c->key, text(c->desc));
    std::unordered_map<std::string, const retro_core_option_v2_definition*> words;
    for (; local && local->key; local++) words[local->key] = local;
    for (; d && d->key; d++) {
        auto w = words.find(d->key); const auto* t = w == words.end() ? d : w->second;
        Option o; o.key = d->key; o.group = text(d->category_key);
        const char* n = t->desc_categorized && *t->desc_categorized ? t->desc_categorized : t->desc ? t->desc : d->desc_categorized && *d->desc_categorized ? d->desc_categorized : d->desc;
        o.name = text(n); const char* i = t->info_categorized && *t->info_categorized ? t->info_categorized : t->info ? t->info : d->info; o.info = text(i);
        for (int k = 0; k < RETRO_NUM_CORE_OPTION_VALUES_MAX && d->values[k].value; k++) {
            std::string v = d->values[k].value, label = text(d->values[k].label);
            if (t != d) for (int j = 0; j < RETRO_NUM_CORE_OPTION_VALUES_MAX && t->values[j].value; j++) if (v == t->values[j].value && t->values[j].label) label = t->values[j].label;
            o.values.emplace_back(v, label);
        }
        o.standard = d->default_value ? d->default_value : o.values.empty() ? "" : o.values[0].first;
        S->options.push_back(o);
    }
}
void takeOld(const retro_core_option_definition* d, const retro_core_option_definition* local) {
    std::vector<retro_core_option_v2_definition> a, b;
    auto turn = [](const retro_core_option_definition* x, std::vector<retro_core_option_v2_definition>& v) {
        for (; x && x->key; x++) { retro_core_option_v2_definition n{}; n.key = x->key; n.desc = x->desc; n.info = x->info; memcpy(n.values, x->values, sizeof n.values); n.default_value = x->default_value; v.push_back(n); }
        v.push_back({});
    };
    turn(d, a); turn(local, b); take(nullptr, a.data(), b.data());
}
/** The oldest way: "Name; first|second|third". */
void takeOldest(const retro_variable* v) {
    std::lock_guard l(S->lock); S->options.clear();
    for (; v && v->key; v++) {
        Option o; o.key = v->key; std::string s = text(v->value); const size_t p = s.find("; ");
        o.name = s.substr(0, p); std::stringstream r(p == std::string::npos ? "" : s.substr(p + 2)); std::string one;
        while (std::getline(r, one, '|')) o.values.emplace_back(one, "");
        if (!o.values.empty()) o.standard = o.values[0].first;
        S->options.push_back(o);
    }
}
const char* value(const char* key) {
    std::lock_guard l(S->lock);
    for (auto& o : S->options) if (o.key == key) {
        auto v = S->values.find(key); std::string now = o.standard;
        if (v != S->values.end()) for (auto& p : o.values) if (p.first == v->second) now = v->second;
        auto& h = S->handed[key + std::string("=") + now]; h = now; return h.c_str();
    }
    auto v = S->values.find(key); if (v == S->values.end()) return nullptr;
    auto& h = S->handed[key + std::string("=") + v->second]; h = v->second; return h.c_str();
}

void tell(const char* m) { if (!m || !*m) return; say("engine says: %s", m); std::lock_guard l(S->lock); if (S->messages.size() < 20) S->messages.emplace_back(m); }

// ---- what an engine may ask for

std::mutex saidLock; std::unordered_map<std::string, int> said;
void engineLog(retro_log_level level, const char* format, ...) {
    if (level == RETRO_LOG_DEBUG) return;
    char line[1600]; va_list a; va_start(a, format); vsnprintf(line, sizeof line, format, a); va_end(a);
    for (size_t n = strlen(line); n && (line[n - 1] == '\n' || line[n - 1] == ' ');) line[--n] = 0;
    // Some engines repeat themselves thousands of times, and what matters would no longer fit.
    std::lock_guard l(saidLock); const int same = ++said[line];
    if (same > 5) return;
    static int count = 0; const int n = ++count;
    if (n < 3000 || (level == RETRO_LOG_ERROR && n < 6000)) say("%c %s%s", "DIWE"[std::min<int>(level, 3)], line, same == 5 ? "   (again and again)" : "");
}
/** Lines that came more than once, the most frequent first. */
void repeated() {
    std::lock_guard l(saidLock); std::vector<std::pair<int, std::string>> most;
    for (auto& [t, n] : said) if (n > 5) most.emplace_back(n, t);
    std::sort(most.rbegin(), most.rend());
    for (size_t i = 0; i < most.size() && i < 12; i++) say("%d times: %s", most[i].first, most[i].second.c_str());
}
retro_time_t micros() { return std::chrono::duration_cast<std::chrono::microseconds>(Clock::now().time_since_epoch()).count(); }
uint64_t abilities() { return RETRO_SIMD_NEON | RETRO_SIMD_ASIMD; }
retro_perf_tick_t ticks() { return std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now().time_since_epoch()).count(); }

uintptr_t currentFrame() { return S->gl.frame; }
retro_proc_address_t procedure(const char* name) {
    auto p = eglGetProcAddress(name);
    if (!p) { static void* l = dlopen("libGLESv3.so", RTLD_NOW); p = reinterpret_cast<decltype(p)>(dlsym(l, name)); }
    return reinterpret_cast<retro_proc_address_t>(p);
}

bool RETRO_CALLCONV ask(unsigned what, void* data) {
    // Some engines ask with nothing in hand, only to learn whether we know the question.
    if (!data) switch (what) {
        case RETRO_ENVIRONMENT_SHUTDOWN: case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: case RETRO_ENVIRONMENT_SET_KEYBOARD_CALLBACK: case RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE: case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE: case RETRO_ENVIRONMENT_SET_VARIABLE:
        case RETRO_ENVIRONMENT_SET_FRAME_TIME_CALLBACK: case RETRO_ENVIRONMENT_SET_AUDIO_BUFFER_STATUS_CALLBACK: case RETRO_ENVIRONMENT_SET_MINIMUM_AUDIO_LATENCY: case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_UPDATE_DISPLAY_CALLBACK: case RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT: break;
        case RETRO_ENVIRONMENT_SET_FASTFORWARDING_OVERRIDE: return true;
        default: return false;
    }
    switch (what) {
        case RETRO_ENVIRONMENT_SET_ROTATION: S->rotation = *static_cast<unsigned*>(data) & 3; return true;
        case RETRO_ENVIRONMENT_GET_OVERSCAN: *static_cast<bool*>(data) = false; return true;
        case RETRO_ENVIRONMENT_GET_CAN_DUPE: *static_cast<bool*>(data) = true; return true;
        case RETRO_ENVIRONMENT_SET_MESSAGE: tell(static_cast<retro_message*>(data)->msg); return true;
        case RETRO_ENVIRONMENT_GET_MESSAGE_INTERFACE_VERSION: *static_cast<unsigned*>(data) = 1; return true;
        case RETRO_ENVIRONMENT_SET_MESSAGE_EXT: { auto m = static_cast<retro_message_ext*>(data); if (m->target != RETRO_MESSAGE_TARGET_LOG && m->type != RETRO_MESSAGE_TYPE_STATUS && m->type != RETRO_MESSAGE_TYPE_PROGRESS) tell(m->msg); else if (m->target == RETRO_MESSAGE_TARGET_LOG) say("engine: %s", m->msg); return true; }
        case RETRO_ENVIRONMENT_SHUTDOWN: S->quit = true; return true;
        case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL: return true;
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY: *static_cast<const char**>(data) = S->start.system.c_str(); return true;
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *static_cast<const char**>(data) = S->start.saves.c_str(); return true;
        case RETRO_ENVIRONMENT_GET_LIBRETRO_PATH: *static_cast<const char**>(data) = S->start.core.c_str(); return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: S->format = *static_cast<int*>(data); return S->format >= 0 && S->format <= 2;
        case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS: {
            std::lock_guard l(S->lock); S->buttons.clear();
            for (auto d = static_cast<const retro_input_descriptor*>(data); d && d->description; d++) if (d->port == 0 && (d->device & RETRO_DEVICE_MASK) == RETRO_DEVICE_JOYPAD && d->index == 0) S->buttons[d->id] = d->description;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_KEYBOARD_CALLBACK: S->keyboard = !data ? nullptr : static_cast<retro_keyboard_callback*>(data)->callback; return true;
        case RETRO_ENVIRONMENT_GET_DISK_CONTROL_INTERFACE_VERSION: *static_cast<unsigned*>(data) = 1; return true;
        // An engine that has said it can change discs takes it back for a cartridge.
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE: if (!data) S->hasDiscs = S->extDiscs = false; else if (!S->extDiscs) { memcpy(&S->discs, data, sizeof(retro_disk_control_callback)); S->hasDiscs = true; } return true;
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE: if (!data) { S->hasDiscs = S->extDiscs = false; return true; } S->discs = *static_cast<retro_disk_control_ext_callback*>(data); S->hasDiscs = S->extDiscs = true; return true;
        case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER: *static_cast<unsigned*>(data) = S->start.draws == 2 ? RETRO_HW_CONTEXT_VULKAN : RETRO_HW_CONTEXT_OPENGLES3; return S->start.draws != 0;
        case RETRO_ENVIRONMENT_SET_HW_RENDER: {
            auto h = static_cast<retro_hw_render_callback*>(data);
            const auto t = h->context_type;
            const bool es = t == RETRO_HW_CONTEXT_OPENGLES2 || t == RETRO_HW_CONTEXT_OPENGLES3 || t == RETRO_HW_CONTEXT_OPENGLES_VERSION, vk = t == RETRO_HW_CONTEXT_VULKAN;
            say("engine wants to draw with %s %u.%u", vk ? "Vulkan" : es ? "OpenGL ES" : t == RETRO_HW_CONTEXT_NONE ? "nothing" : "something this phone lacks", h->version_major, h->version_minor);
            if (t == RETRO_HW_CONTEXT_NONE) { S->hardware = false; return true; }
            if (!es && !vk) return false;
            if (es && h->version_major == 3 && h->version_minor > 2) return false;
            h->get_current_framebuffer = currentFrame; h->get_proc_address = procedure;
            S->hw = *h; S->hardware = true; S->vulkan = vk; return true;
        }
        case RETRO_ENVIRONMENT_SET_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE: S->vk.agree(static_cast<retro_hw_render_context_negotiation_interface_vulkan*>(data)); return true;
        case RETRO_ENVIRONMENT_GET_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE_SUPPORT: { auto n = static_cast<retro_hw_render_context_negotiation_interface*>(data); n->interface_version = n->interface_type == RETRO_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE_VULKAN ? 2 : 0; return true; }
        case RETRO_ENVIRONMENT_GET_HW_RENDER_INTERFACE: if (!S->vulkan || !S->vk.face.device) return false; *static_cast<const retro_hw_render_interface**>(data) = reinterpret_cast<const retro_hw_render_interface*>(&S->vk.face); return true;
        case RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT: return true;
        case RETRO_ENVIRONMENT_GET_VARIABLE: { auto v = static_cast<retro_variable*>(data); v->value = value(v->key); return v->value != nullptr; }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: *static_cast<bool*>(data) = S->fresh.exchange(false); return true;
        case RETRO_ENVIRONMENT_SET_VARIABLES: takeOldest(static_cast<retro_variable*>(data)); return true;
        case RETRO_ENVIRONMENT_SET_VARIABLE: { auto v = static_cast<retro_variable*>(data); if (!v) return true; if (!v->key || !v->value) return false; std::lock_guard l(S->lock); S->values[v->key] = v->value; return true; }
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: *static_cast<unsigned*>(data) = 2; return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS: takeOld(static_cast<retro_core_option_definition*>(data), nullptr); return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL: { auto o = static_cast<retro_core_options_intl*>(data); takeOld(o->us, o->local); return true; }
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2: { auto o = static_cast<retro_core_options_v2*>(data); take(o->categories, o->definitions, nullptr); return true; }
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL: { auto o = static_cast<retro_core_options_v2_intl*>(data); take(o->local && o->local->categories ? o->local->categories : o->us->categories, o->us->definitions, o->local ? o->local->definitions : nullptr); return true; }
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY: { auto d = static_cast<retro_core_option_display*>(data); std::lock_guard l(S->lock); for (auto& o : S->options) if (o.key == d->key) o.visible = d->visible; return true; }
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_UPDATE_DISPLAY_CALLBACK: S->updateDisplay = data ? static_cast<retro_core_options_update_display_callback*>(data)->callback : nullptr; return true;
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME: case RETRO_ENVIRONMENT_SET_SUBSYSTEM_INFO: case RETRO_ENVIRONMENT_SET_MEMORY_MAPS: case RETRO_ENVIRONMENT_SET_SUPPORT_ACHIEVEMENTS: case RETRO_ENVIRONMENT_SET_SERIALIZATION_QUIRKS: case RETRO_ENVIRONMENT_SET_PROC_ADDRESS_CALLBACK: return true;
        case RETRO_ENVIRONMENT_SET_FRAME_TIME_CALLBACK: S->frameTime = data ? *static_cast<retro_frame_time_callback*>(data) : retro_frame_time_callback{}; return true;
        case RETRO_ENVIRONMENT_SET_AUDIO_BUFFER_STATUS_CALLBACK: S->audioStatus = data ? static_cast<retro_audio_buffer_status_callback*>(data)->callback : nullptr; return true;
        case RETRO_ENVIRONMENT_SET_MINIMUM_AUDIO_LATENCY: { const unsigned ms = data ? *static_cast<unsigned*>(data) : 0; S->audio.latency = std::clamp<int>(std::max<int>(ms, S->start.latency), 20, 256); return true; }
        case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE:
            static_cast<retro_rumble_interface*>(data)->set_rumble_state = [](unsigned port, retro_rumble_effect e, uint16_t v) { if (port > 3) return false; int was = S->rumble[port]; S->rumble[port] = e == RETRO_RUMBLE_STRONG ? (was & 0xffff) | v << 16 : (was & ~0xffff) | v; return true; };
            return true;
        case RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES: *static_cast<uint64_t*>(data) = 1u << RETRO_DEVICE_JOYPAD | 1u << RETRO_DEVICE_ANALOG | 1u << RETRO_DEVICE_MOUSE | 1u << RETRO_DEVICE_POINTER | 1u << RETRO_DEVICE_LIGHTGUN | 1u << RETRO_DEVICE_KEYBOARD; return true;
        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: return true;
        case RETRO_ENVIRONMENT_GET_INPUT_MAX_USERS: *static_cast<unsigned*>(data) = 4; return true;
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: static_cast<retro_log_callback*>(data)->log = engineLog; return true;
        case RETRO_ENVIRONMENT_GET_PERF_INTERFACE: {
            auto p = static_cast<retro_perf_callback*>(data);
            p->get_time_usec = micros; p->get_cpu_features = abilities; p->get_perf_counter = ticks; p->perf_register = [](retro_perf_counter* c) { c->registered = true; }; p->perf_start = [](retro_perf_counter*) {}; p->perf_stop = [](retro_perf_counter*) {}; p->perf_log = [] {};
            return true;
        }
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: S->av = *static_cast<retro_system_av_info*>(data); S->avChanged = true; return true;
        case RETRO_ENVIRONMENT_SET_GEOMETRY: { auto g = *static_cast<retro_game_geometry*>(data); g.max_width = S->av.geometry.max_width; g.max_height = S->av.geometry.max_height; S->av.geometry = g; return true; }
        case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO: {
            std::lock_guard l(S->lock); S->controllers.clear();
            for (auto i = static_cast<const retro_controller_info*>(data); i && i->types; i++) { std::vector<std::pair<unsigned, std::string>> v; for (unsigned k = 0; k < i->num_types; k++) if (i->types[k].desc) v.emplace_back(i->types[k].id, i->types[k].desc); S->controllers.push_back(v); if (S->controllers.size() > 7) break; }
            return true;
        }
        case RETRO_ENVIRONMENT_GET_USERNAME: *static_cast<const char**>(data) = "Player"; return true;
        case RETRO_ENVIRONMENT_GET_LANGUAGE: *static_cast<unsigned*>(data) = S->start.language; return true;
        case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE: *static_cast<int*>(data) = 3; return true;
        case RETRO_ENVIRONMENT_GET_FASTFORWARDING: *static_cast<bool*>(data) = S->speed > 1.01f; return true;
        case RETRO_ENVIRONMENT_GET_TARGET_REFRESH_RATE: *static_cast<float*>(data) = 60; return true;
        case RETRO_ENVIRONMENT_GET_TARGET_SAMPLE_RATE: *static_cast<unsigned*>(data) = 48000; return true;
        case RETRO_ENVIRONMENT_SET_FASTFORWARDING_OVERRIDE: if (data) S->faster = *static_cast<retro_fastforwarding_override*>(data); return true;
        case RETRO_ENVIRONMENT_GET_THROTTLE_STATE: { auto t = static_cast<retro_throttle_state*>(data); t->mode = S->speed > 1.01f ? RETRO_THROTTLE_FAST_FORWARD : RETRO_THROTTLE_NONE; t->rate = static_cast<float>(S->av.timing.fps * S->speed); return true; }
        case RETRO_ENVIRONMENT_GET_SAVESTATE_CONTEXT: *static_cast<int*>(data) = RETRO_SAVESTATE_CONTEXT_NORMAL; return true;
        case RETRO_ENVIRONMENT_GET_JIT_CAPABLE: *static_cast<bool*>(data) = true; return true;
        default: return false;
    }
}

// ---- picture, sound, input

void video(const void* data, unsigned w, unsigned h, size_t pitch) {
    S->framed = true;
    if (!data || !w || !h) return;
    if (data == RETRO_HW_FRAME_BUFFER_VALID) {
        if (S->vulkan) { S->gl.mine(); if (GLuint t = S->vk.take(w, h)) { S->shown = t; S->texW = w; S->texH = h; S->below = false; } }
        else { glFlush(); S->gl.mine(); S->shown = S->gl.colour; S->texW = S->gl.frameW; S->texH = S->gl.frameH; S->below = S->hw.bottom_left_origin; }
    } else {
        S->gl.mine();
        S->shown = S->gl.upload(data, w, h, pitch, S->format); S->texW = w; S->texH = h; S->below = false;
    }
    S->shownW = w; S->shownH = h; S->dirty = true;
    if (S->hardware && !S->vulkan) S->gl.engines();
}
bool quiet() { return S->speed != 1.f; }
/** The loudest there was, for the log. */
void hear(const int16_t* d, size_t n) { int m = S->loud; for (size_t i = 0; i < n * 2; i += 7) m = std::max(m, std::abs(int(d[i]))); S->loud = m; }
void sound(int16_t l, int16_t r) { static int16_t some[256][2]; static int n = 0; some[n][0] = l; some[n][1] = r; if (++n == 256) { n = 0; hear(some[0], 256); if (!quiet()) S->audio.put(some[0], 256); } }
size_t sounds(const int16_t* d, size_t n) { hear(d, n); if (!quiet()) S->audio.put(d, n); return n; }

void poll() { S->fx = S->mx.exchange(0); S->fy = S->my.exchange(0); }
int16_t state(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port > 3) return 0;
    auto& p = S->pads[port]; const int b = p.now;
    switch (device & RETRO_DEVICE_MASK) {
        case RETRO_DEVICE_JOYPAD: return id == RETRO_DEVICE_ID_JOYPAD_MASK ? static_cast<int16_t>(b) : b >> id & 1;
        case RETRO_DEVICE_ANALOG:
            if (index == RETRO_DEVICE_INDEX_ANALOG_BUTTON) return id == RETRO_DEVICE_ID_JOYPAD_L2 ? p.trigger[0].load() : id == RETRO_DEVICE_ID_JOYPAD_R2 ? p.trigger[1].load() : b >> id & 1 ? 0x7fff : 0;
            return index < 2 && id < 2 ? p.axis[index * 2 + id].load() : 0;
        case RETRO_DEVICE_POINTER:
            if (port || index) return 0;
            switch (id) { case RETRO_DEVICE_ID_POINTER_X: return static_cast<int16_t>((S->px * 2 - 1) * 0x7fff); case RETRO_DEVICE_ID_POINTER_Y: return static_cast<int16_t>((S->py * 2 - 1) * 0x7fff); case RETRO_DEVICE_ID_POINTER_PRESSED: case RETRO_DEVICE_ID_POINTER_COUNT: return S->pnow; default: return 0; }
        case RETRO_DEVICE_LIGHTGUN:
            switch (id) { case RETRO_DEVICE_ID_LIGHTGUN_SCREEN_X: return static_cast<int16_t>((S->px * 2 - 1) * 0x7fff); case RETRO_DEVICE_ID_LIGHTGUN_SCREEN_Y: return static_cast<int16_t>((S->py * 2 - 1) * 0x7fff); case RETRO_DEVICE_ID_LIGHTGUN_TRIGGER: return S->pnow || b >> RETRO_DEVICE_ID_JOYPAD_R2 & 1;
                case RETRO_DEVICE_ID_LIGHTGUN_AUX_A: return b >> RETRO_DEVICE_ID_JOYPAD_A & 1; case RETRO_DEVICE_ID_LIGHTGUN_AUX_B: return b >> RETRO_DEVICE_ID_JOYPAD_B & 1; case RETRO_DEVICE_ID_LIGHTGUN_AUX_C: return b >> RETRO_DEVICE_ID_JOYPAD_X & 1; case RETRO_DEVICE_ID_LIGHTGUN_RELOAD: return b >> RETRO_DEVICE_ID_JOYPAD_L2 & 1; case RETRO_DEVICE_ID_LIGHTGUN_START: return b >> RETRO_DEVICE_ID_JOYPAD_START & 1; case RETRO_DEVICE_ID_LIGHTGUN_SELECT: return b >> RETRO_DEVICE_ID_JOYPAD_SELECT & 1;
                case RETRO_DEVICE_ID_LIGHTGUN_DPAD_UP: return b >> 4 & 1; case RETRO_DEVICE_ID_LIGHTGUN_DPAD_DOWN: return b >> 5 & 1; case RETRO_DEVICE_ID_LIGHTGUN_DPAD_LEFT: return b >> 6 & 1; case RETRO_DEVICE_ID_LIGHTGUN_DPAD_RIGHT: return b >> 7 & 1; default: return 0; }
        case RETRO_DEVICE_MOUSE:
            if (port) return 0;
            switch (id) { case RETRO_DEVICE_ID_MOUSE_X: return static_cast<int16_t>(S->fx); case RETRO_DEVICE_ID_MOUSE_Y: return static_cast<int16_t>(S->fy); case RETRO_DEVICE_ID_MOUSE_LEFT: return S->mb & 1; case RETRO_DEVICE_ID_MOUSE_RIGHT: return S->mb >> 1 & 1; case RETRO_DEVICE_ID_MOUSE_MIDDLE: return S->mb >> 2 & 1; default: return 0; }
        case RETRO_DEVICE_KEYBOARD: return id < 512 && S->keys[id];
        default: return 0;
    }
}

// ---- files

bool write(const std::string& file, const void* data, size_t n) {
    const std::string part = file + ".part"; FILE* f = fopen(part.c_str(), "wb"); if (!f) return false;
    const bool ok = fwrite(data, 1, n, f) == n; return fclose(f) == 0 && ok && rename(part.c_str(), file.c_str()) == 0;
}
std::vector<uint8_t> read(const std::string& file) { std::ifstream f(file, std::ios::binary); return {std::istreambuf_iterator<char>(f), {}}; }

/** Saved states, up to 180 MB, mostly empty: made small, and never half written over a good one. */
bool pack(const std::string& file, const void* data, size_t n) {
    const auto next = file + ".new"; gzFile f = gzopen(next.c_str(), "wb1"); if (!f) return false;
    gzbuffer(f, 1 << 20); bool ok = true; auto p = static_cast<const uint8_t*>(data);
    for (size_t at = 0; ok && at < n;) { const unsigned k = unsigned(std::min<size_t>(n - at, 1u << 24)); ok = gzwrite(f, p + at, k) == int(k); at += k; }
    ok = gzclose(f) == Z_OK && ok; if (!ok) { remove(next.c_str()); return false; }
    return rename(next.c_str(), file.c_str()) == 0;
}
std::vector<uint8_t> unpack(const std::string& file) {
    std::vector<uint8_t> b; gzFile f = gzopen(file.c_str(), "rb"); if (!f) return b;
    gzbuffer(f, 1 << 20); size_t n = 0; for (;;) { b.resize(n + (1u << 24)); const int k = gzread(f, b.data() + n, 1u << 24); if (k <= 0) { if (k < 0) n = 0; break; } n += size_t(k); }
    gzclose(f); b.resize(n); return b;
}

/** The memory of a cartridge with a battery. Engines of disc systems keep their cards themselves. */
bool keep() {
    auto d = static_cast<uint8_t*>(S->core.retro_get_memory_data(RETRO_MEMORY_SAVE_RAM)); const size_t n = S->core.retro_get_memory_size(RETRO_MEMORY_SAVE_RAM);
    if (!d || !n || (S->saved.size() == n && !memcmp(S->saved.data(), d, n))) return true;
    S->saved.assign(d, d + n);
    const bool ok = write(S->saveFile, d, n); if (!ok) say("the save could not be written: %s", S->saveFile.c_str());
    return ok;
}

bool perform(const State::Task& t) {
    auto& c = S->core;
    switch (t.what) {
        case host::PAUSE: S->paused = true; S->audio.pause(true); keep(); return true;
        case host::RESUME: S->paused = false; S->audio.pause(false); return true;
        case host::RESET: c.retro_reset(); return true;
        case host::SPEED: S->speed = std::max(0.1f, t.number); return true;
        case host::VOLUME: S->audio.volume = t.number; return true;
        case host::LATENCY: S->audio.latency = std::clamp<int>(int(t.number), 20, 256); return true;
        case host::ONCE: S->once = t.number != 0; S->gl.forget(); return true;
        case host::LOOK: S->look = int(t.number); S->dirty = true; return true;
        case host::SPLIT: S->split = t.number != 0; S->dirty = true; return true;
        case host::KEEP: return keep();
        case host::SAVE: { const size_t n = c.retro_serialize_size(); if (!n) return false; std::vector<uint8_t> b(n); return c.retro_serialize(b.data(), n) && pack(t.text, b.data(), n); }
        case host::LOAD: { auto b = unpack(t.text); return !b.empty() && c.retro_unserialize(b.data(), b.size()); }
        case host::SHOT: { S->gl.mine(); const bool ok = S->shown && S->gl.shot(S->shown, S->shownW, S->shownH, S->texW, S->texH, S->below, S->rotation, t.text.c_str()); if (S->hardware && !S->vulkan) S->gl.engines(); return ok; }
        case host::DEVICE: { const int port = int(t.number); const unsigned d = unsigned(strtoul(t.text.c_str(), nullptr, 10)); if (port < 0 || port > 3) return false; S->devices[port] = int(d); c.retro_set_controller_port_device(port, d); return true; }
        case host::DISC: {
            if (!S->hasDiscs) return false; auto& d = S->discs;
            if (!d.set_eject_state(true)) return false;
            const bool ok = d.set_image_index(unsigned(t.number)); 
            // The game has to see the open lid for a moment.
            for (int i = 0; i < 30; i++) c.retro_run();
            return d.set_eject_state(false) && ok;
        }
        case host::CHEATS: { c.retro_cheat_reset(); std::stringstream r(t.text); std::string one; unsigned n = 0; while (std::getline(r, one)) if (!one.empty()) c.retro_cheat_set(n++, true, one.c_str()); return true; }
        default: return false;
    }
}

void present() {
    auto& g = S->gl; if ((!g.shows() && !(S->split && g.showsOther())) || !S->shown) return;
    g.mine();
    // A few at most: a picture that stands still is still one.
    if (S->once && !S->paused && !g.fresh(S->shown, S->shownW, S->shownH, S->texW, S->texH) && ++S->same < 4) { if (S->vulkan) S->vk.drawn(); S->dirty = false; if (S->hardware && !S->vulkan) g.engines(); return; }
    S->same = 0; g.bindWindow();
    // The lower half first: only the first window waits for its display.
    if (S->split && g.showsOther()) { g.mineOther(); g.bindWindow(); g.draw(S->shown, S->shownW, S->shownH, S->texW, S->texH, S->below, S->rotation, S->look, g.otherW, g.otherH, 2); g.swapOther(); g.mine(); g.bindWindow(); }
    if (g.shows()) g.draw(S->shown, S->shownW, S->shownH, S->texW, S->texH, S->below, S->rotation, S->look, g.winW, g.winH, S->split ? 1 : 0);
    if (S->vulkan) S->vk.drawn();
    g.swap(); S->drawnFrames++;
    S->dirty = false;
    if (S->hardware && !S->vulkan) g.engines();
}

/** Once a second: what there is to see and to hear, written down at a few moments and when the first picture that is not black comes. */
void witness() {
    auto& s = *S; const int n = ++s.seconds;
    const bool moment = n == 3 || n == 10 || n == 20 || n == 40 || n % 60 == 0;
    if (!moment && (!s.black || n > 300)) return;
    if (!s.shown) { if (moment) say("after %d s: %lld runs, the engine has given no picture; sound: %s", n, static_cast<long long>(s.frames), s.loud > 60 ? "yes" : "silent"); return; }
    s.gl.mine(); const auto [light, seen] = s.gl.light(s.shown, s.shownW, s.shownH, s.texW, s.texH); if (s.hardware && !s.vulkan) s.gl.engines();
    const bool first = s.black && seen > 1; if (first) s.black = false;
    if (moment || first) say("after %d s: %lld runs, %lld shown, picture %dx%d %s (light %d of 255, %d %% not black)%s; sound: %s", n, static_cast<long long>(s.frames), static_cast<long long>(s.drawnFrames), s.shownW, s.shownH,
        seen > 1 ? "is there" : "is BLACK", light, seen, s.gl.shows() ? "" : ", NOTHING TO SHOW IT ON", s.loud > 60 ? "yes" : "silent");
    s.loud = 0;
}

}  // namespace

std::string host::run(const Start& start) {
    State* mine;
    { std::lock_guard l(life); if (S) return "An engine is already running"; mine = S = new State; }
    auto& s = *S; s.start = start;
    // Every pad starts as a plain one; an engine that needs another is told afterwards.
    { std::stringstream r(start.options); std::string line; while (std::getline(r, line)) { const size_t t = line.find('\t'); if (t != std::string::npos) s.values[line.substr(0, t)] = line.substr(t + 1); } }
    auto over = [&](std::string why) { std::lock_guard l(life); s.audio.close(); s.vk.stop(); s.gl.stop(); { std::lock_guard w(s.lock); if (s.window) { ANativeWindow_release(s.window); s.window = nullptr; } if (s.second) { ANativeWindow_release(s.second); s.second = nullptr; } s.windowChanged = s.secondChanged = false; s.changed.notify_all(); } S = nullptr; if (!why.empty()) say("%s", why.c_str()); return why; };
    // Android's limit of open files is low for engines with many textures.
    rlimit files{}; if (getrlimit(RLIMIT_NOFILE, &files) == 0) { files.rlim_cur = files.rlim_max; setrlimit(RLIMIT_NOFILE, &files); }
    setpriority(PRIO_PROCESS, 0, -10);
    s.audio.latency = start.latency;
    if (!s.gl.start()) return over("The picture could not be set up");
    auto& c = s.core;
    if (std::string e = c.load(start.core.c_str()); !e.empty()) return over(e);
    if (!start.driver.empty()) { s.vk.choose(start.driver, start.open); Vk::redirect(reinterpret_cast<void*>(c.retro_init)); }
    retro_system_info info{}; c.retro_get_system_info(&info);
    say("engine: %s %s", info.library_name, info.library_version);
    c.retro_set_environment(ask);
    c.retro_init();
    c.retro_set_video_refresh(video); c.retro_set_audio_sample(sound); c.retro_set_audio_sample_batch(sounds); c.retro_set_input_poll(poll); c.retro_set_input_state(state);
    std::vector<uint8_t> whole; retro_game_info game{}; game.path = start.game.c_str(); game.meta = "";
    if (!info.need_fullpath) { whole = read(start.game); if (whole.empty()) { c.retro_deinit(); return over("The game's file cannot be read"); } game.data = whole.data(); game.size = whole.size(); }
    if (!c.retro_load_game(&game)) { c.retro_deinit(); return over("The engine does not take this game"); }
    c.retro_get_system_av_info(&s.av);
    say("game: %ux%u (up to %ux%u), shape %.3f, %.3f pictures and %.0f sounds a second", s.av.geometry.base_width, s.av.geometry.base_height, s.av.geometry.max_width, s.av.geometry.max_height, s.av.geometry.aspect_ratio, s.av.timing.fps, s.av.timing.sample_rate);
    if (s.hardware) {
        if (s.vulkan) { if (!s.vk.start()) { c.retro_unload_game(); c.retro_deinit(); return over("The engine needs Vulkan, which could not be set up"); } }
        else if (!s.gl.lend(s.av.geometry.max_width, s.av.geometry.max_height, s.hw.depth, s.hw.stencil)) { c.retro_unload_game(); c.retro_deinit(); return over("The engine's drawing could not be set up"); }
        if (s.hw.context_reset) s.hw.context_reset();
    }
    // Some engines plug in what belongs to a controller, a memory card say, only when they are told of one.
    for (int p = 0; p < 4; p++) c.retro_set_controller_port_device(p, p == 0 && start.pad ? start.pad : RETRO_DEVICE_JOYPAD);
    s.saveFile = start.saves + "/" + start.name + ".srm";
    if (auto d = c.retro_get_memory_data(RETRO_MEMORY_SAVE_RAM)) {
        const size_t n = c.retro_get_memory_size(RETRO_MEMORY_SAVE_RAM); auto old = read(s.saveFile);
        if (!old.empty()) memcpy(d, old.data(), std::min(n, old.size()));
        s.saved.assign(static_cast<uint8_t*>(d), static_cast<uint8_t*>(d) + n);
    }
    s.audio.open(s.av.timing.sample_rate);
    s.running = true;

    auto next = Clock::now(), second = next, kept = next; int count = 0; double worst = 0, work = 0; auto before = next; int still = 0;
    while (!s.quit) {
        ANativeWindow *w = nullptr, *w2 = nullptr; bool change = false, change2 = false; std::deque<State::Task> todo;
        {
            std::unique_lock l(s.lock);
            if (s.paused && s.tasks.empty() && !s.windowChanged && !s.secondChanged && !s.dirty) s.changed.wait_for(l, std::chrono::milliseconds(200));
            todo.swap(s.tasks);
            if (s.windowChanged) { change = true; w = s.window; }
            if (s.secondChanged) { change2 = true; w2 = s.second; }
        }
        if (change) {
            s.gl.show(w); s.gl.forget(); if (s.hardware && !s.vulkan) s.gl.engines();
            { std::lock_guard l(s.lock); s.windowChanged = false; } s.changed.notify_all();
            s.dirty = true;
        }
        if (change2) {
            s.gl.showOther(w2); if (s.hardware && !s.vulkan) s.gl.engines();
            { std::lock_guard l(s.lock); s.secondChanged = false; } s.changed.notify_all();
            s.dirty = true;
        }
        for (auto& t : todo) { const bool ok = perform(t); if (!ok) say("order %d failed", t.what); std::lock_guard l(s.lock); s.outcomes[t.ticket] = ok ? 1 : -1; if (s.outcomes.size() > 60) s.outcomes.erase(s.outcomes.begin()); }
        if (s.paused) { if (s.dirty) present(); next = before = Clock::now(); continue; }

        const auto began = Clock::now();
        if (s.avChanged.exchange(false)) {
            say("now %ux%u, %.3f a second", s.av.geometry.base_width, s.av.geometry.base_height, s.av.timing.fps);
            if (s.hardware && !s.vulkan) s.gl.size(s.av.geometry.max_width, s.av.geometry.max_height, s.hw.depth, s.hw.stencil);
            s.audio.open(s.av.timing.sample_rate);
        }
        const float speed = s.faster.fastforward ? (s.faster.ratio > 1 ? s.faster.ratio : 20.f) : s.speed.load();
        if (s.frameTime.callback) s.frameTime.callback(speed == 1.f ? s.frameTime.reference : static_cast<retro_usec_t>(s.frameTime.reference / speed));
        if (s.audioStatus) { const int level = s.audio.level(); s.audioStatus(speed == 1.f, unsigned(level), level < 25); }
        if (s.sort.exchange(false) && s.updateDisplay) s.updateDisplay();
        s.framed = false;
        // A press shorter than a picture still counts; a finger's lasts a few, as games look at it only now and then.
        for (auto& p : s.pads) p.now = p.buttons | p.fresh.exchange(0);
        if (s.pfresh.exchange(false)) s.phold = 4;
        s.pnow = s.pdown || s.phold > 0; if (s.phold > 0) s.phold--;
        c.retro_run();
        s.frames++; count++;
        s.audio.mend();
        const double period = 1.0 / (std::clamp(s.av.timing.fps, 10.0, 240.0) * speed);
        // While it runs fast, only as many pictures are shown as a display can take.
        const bool show = speed <= 1.01f || s.frames % std::max(1, int(speed + 0.5f)) == 0;
        if (s.dirty && show) { present(); still = 0; }
        else if (show && s.gl.shows() && ++still > 60) still = 60;
        const auto done = Clock::now();
        work += std::chrono::duration<double>(done - began).count();
        worst = std::max(worst, std::chrono::duration<double>(done - before).count()); before = done;
        next += std::chrono::duration_cast<Clock::duration>(std::chrono::duration<double>(period));
        // Too late by more than a few pictures: it goes on from here instead of racing after them.
        if (next < done - std::chrono::milliseconds(60)) next = done;
        if (next > done) std::this_thread::sleep_until(next);
        if (const double t = std::chrono::duration<double>(Clock::now() - second).count(); t >= 1) { s.fps = float(count / t); s.slow = float(worst * 1000); s.busy = float(work / t * 100); count = 0; worst = work = 0; second = Clock::now(); witness();
            if (!s.states && s.frames < 1200) s.states = c.retro_serialize_size() > 0;
            if (s.hasDiscs && s.discs.get_num_images) { s.discCount = int(s.discs.get_num_images()); s.discNow = int(s.discs.get_image_index()); } }
        if (Clock::now() - kept > std::chrono::seconds(5)) { keep(); kept = Clock::now(); }
    }
    s.running = false;
    keep();
    if (s.hardware && !s.vulkan) s.gl.engines();
    if (s.hardware && s.hw.context_destroy) s.hw.context_destroy();
    c.retro_unload_game();
    c.retro_deinit();
    repeated();
    say("over after %lld pictures, %d times without sound, %d times too much of it", static_cast<long long>(s.frames), s.audio.starved.load(), s.audio.skipped.load());
    (void)mine;
    return over("");
}

void host::stop() { std::lock_guard l(life); if (S) { S->quit = true; S->changed.notify_all(); } }

void host::window(ANativeWindow* w) {
    State* s; { std::lock_guard l(life); s = S; if (!s) { if (w) ANativeWindow_release(w); return; } }
    std::unique_lock l(s->lock);
    ANativeWindow* old = s->window; s->window = w; s->windowChanged = true; s->changed.notify_all();
    if (s->running) s->changed.wait_for(l, std::chrono::seconds(2), [&] { return !s->windowChanged; });
    if (old) ANativeWindow_release(old);
}

void host::other(ANativeWindow* w) {
    State* s; { std::lock_guard l(life); s = S; if (!s) { if (w) ANativeWindow_release(w); return; } }
    std::unique_lock l(s->lock);
    ANativeWindow* old = s->second; s->second = w; s->secondChanged = true; s->changed.notify_all();
    if (s->running) s->changed.wait_for(l, std::chrono::seconds(2), [&] { return !s->secondChanged; });
    if (old) ANativeWindow_release(old);
}

void host::pad(int port, int buttons, float lx, float ly, float rx, float ry, float l2, float r2) {
    std::lock_guard l(life); if (!S || port < 0 || port > 3) return; auto& p = S->pads[port]; p.fresh |= buttons & ~p.buttons; p.buttons = buttons;
    int i = 0; for (float v : {lx, ly, rx, ry}) p.axis[i++] = static_cast<int16_t>(std::clamp(v, -1.f, 1.f) * 0x7fff);
    p.trigger[0] = static_cast<int16_t>(std::clamp(l2, 0.f, 1.f) * 0x7fff); p.trigger[1] = static_cast<int16_t>(std::clamp(r2, 0.f, 1.f) * 0x7fff);
}
void host::pointer(float x, float y, bool down) { std::lock_guard l(life); if (!S) return; S->px = std::clamp(x, 0.f, 1.f); S->py = std::clamp(y, 0.f, 1.f); if (down && !S->pdown) S->pfresh = true; S->pdown = down; }
void host::mouse(float dx, float dy, int b) { std::lock_guard l(life); if (!S) return; S->mx += int(dx); S->my += int(dy); S->mb = b; }
void host::key(int code, int letter, bool down) { std::lock_guard l(life); if (!S || code < 0 || code > 511) return; S->keys[code] = down; if (S->keyboard) S->keyboard(down, code, letter, 0); }
void host::set(const std::string& k, const std::string& v) { std::lock_guard l(life); if (!S) return; { std::lock_guard o(S->lock); S->values[k] = v; } S->fresh = S->sort = true; }
int host::order(int what, float number, const std::string& text) { std::lock_guard l(life); if (!S) return 0; std::lock_guard o(S->lock); S->tasks.push_back({++S->ticket, what, number, text}); S->changed.notify_all(); return S->ticket; }
int host::outcome(int t) { std::lock_guard l(life); if (!S) return -1; std::lock_guard o(S->lock); auto r = S->outcomes.find(t); return r == S->outcomes.end() ? 0 : r->second; }
std::string host::message() { std::lock_guard l(life); if (!S) return ""; std::lock_guard o(S->lock); if (S->messages.empty()) return ""; auto m = S->messages.front(); S->messages.pop_front(); return m; }
int host::rumble(int port) { std::lock_guard l(life); return S && port >= 0 && port < 4 ? S->rumble[port].load() : 0; }

std::string host::about() {
    std::lock_guard l(life); if (!S) return "{}";
    std::lock_guard o(S->lock); std::string j = "{\"groups\":[";
    for (size_t i = 0; i < S->groups.size(); i++) j += (i ? ",[" : "[") + json(S->groups[i].first) + "," + json(S->groups[i].second) + "]";
    j += "],\"options\":[";
    for (size_t i = 0; i < S->options.size(); i++) {
        auto& p = S->options[i]; auto v = S->values.find(p.key);
        j += (i ? ",{" : "{"); j += "\"key\":" + json(p.key) + ",\"name\":" + json(p.name) + ",\"info\":" + json(p.info) + ",\"group\":" + json(p.group) + ",\"standard\":" + json(p.standard) + ",\"now\":" + json(v == S->values.end() ? p.standard : v->second) + ",\"visible\":" + (p.visible ? "true" : "false") + ",\"values\":[";
        for (size_t k = 0; k < p.values.size(); k++) j += (k ? ",[" : "[") + json(p.values[k].first) + "," + json(p.values[k].second) + "]";
        j += "]}";
    }
    j += "],\"buttons\":{"; bool first = true; for (auto& [id, n] : S->buttons) { j += (first ? "\"" : ",\"") + std::to_string(id) + "\":" + json(n); first = false; }
    j += "},\"controllers\":[";
    for (size_t i = 0; i < S->controllers.size(); i++) { j += i ? ",[" : "["; for (size_t k = 0; k < S->controllers[i].size(); k++) j += (k ? ",[" : "[") + std::to_string(S->controllers[i][k].first) + "," + json(S->controllers[i][k].second) + "]"; j += "]"; }
    j += "],\"discs\":" + std::to_string(S->discCount) + ",\"disc\":" + std::to_string(S->discNow);
    j += std::string(",\"states\":") + (S->states ? "true" : "false") + ",\"vulkan\":" + (S->vulkan ? "true" : "false") + ",\"hardware\":" + (S->hardware ? "true" : "false") + ",\"chip\":" + json(S->vk.name) + "}";
    return j;
}

void host::stats(float out[16]) {
    std::lock_guard l(life); for (int i = 0; i < 16; i++) out[i] = 0; if (!S) return; auto& s = *S;
    const auto& g = s.av.geometry; const bool side = s.rotation & 1;
    float shape = g.aspect_ratio > 0 ? g.aspect_ratio : g.base_height ? float(g.base_width) / g.base_height : 1.333f;
    out[0] = s.running; out[1] = s.fps; out[2] = s.slow; out[3] = float(s.frames); out[4] = float(side ? s.shownH : s.shownW); out[5] = float(side ? s.shownW : s.shownH); out[6] = shape; out[7] = float(s.av.timing.fps);
    out[8] = float(s.drawnFrames); out[9] = s.busy; out[10] = s.hardware ? s.vulkan ? 2 : 1 : 0; out[11] = float(s.audio.starved); out[12] = s.speed; out[13] = s.paused; out[14] = float(s.audio.frames); out[15] = s.audio.level();
}
