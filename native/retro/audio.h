// Sound of an engine: at its own rate into a ring, out of it at the phone's. The speed is trimmed by less than
// half a percent so that the ring neither runs dry nor full, whatever the two clocks say.
#pragma once
#include <aaudio/AAudio.h>
#include <atomic>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

class Audio {
    static constexpr int FRAMES = 1 << 15;
    std::vector<int16_t> ring = std::vector<int16_t>(FRAMES * 2);
    std::atomic<uint32_t> in{0}, out{0};
    AAudioStream* stream = nullptr;
    double at = 0, rate = 48000;
    float last[2] = {0, 0};
    bool filling = true;
    int device = 48000;
    std::atomic<bool> lost{false};

    static aaudio_data_callback_result_t give(AAudioStream*, void* me, void* data, int32_t n) { static_cast<Audio*>(me)->fill(static_cast<int16_t*>(data), n); return AAUDIO_CALLBACK_RESULT_CONTINUE; }
    static void error(AAudioStream*, void* me, aaudio_result_t) { static_cast<Audio*>(me)->lost = true; }

    void fill(int16_t* to, int n) {
        uint32_t r = out.load(std::memory_order_relaxed);
        const uint32_t w = in.load(std::memory_order_acquire);
        const int want = static_cast<int>(rate * latency.load() / 1000);
        int have = static_cast<int>(w - r);
        if (filling && have >= want) filling = false;
        // Far too much waits, after running fast or a stop of the phone's sound: half a percent would take minutes
        // to catch up, and all that time the sound would come late. So the oldest goes.
        // What this call takes stays in any case.
        const int keep = std::max(want, static_cast<int>(n * rate / device * 1.005) + 8);
        if (const int most = keep + std::max(want, static_cast<int>(rate * 0.1)); have > most) { r += static_cast<uint32_t>(have - keep); have = keep; skipped++; }
        const double lean = std::clamp((have - want) / double(std::max(want, 1)), -1.0, 1.0) * 0.005;
        const double step = rate / device * (1 + lean);
        const float v = volume.load();
        for (int i = 0; i < n; i++) {
            if (!filling && static_cast<int>(w - r) < 4) { filling = true; starved++; }
            if (filling) { for (float& s : last) s *= 0.995f; }
            else {
                const float t = static_cast<float>(at);
                for (int c = 0; c < 2; c++) {
                    auto s = [&](int k) { return static_cast<float>(ring[((r + k) % FRAMES) * 2 + c]); };
                    const float a = s(0), b = s(1), d = s(2), e = s(3);
                    last[c] = b + 0.5f * t * (d - a + t * (2 * a - 5 * b + 4 * d - e + t * (3 * (b - d) + e - a)));
                }
                at += step;
                while (at >= 1) { at -= 1; r++; }
            }
            for (int c = 0; c < 2; c++) to[i * 2 + c] = static_cast<int16_t>(std::clamp(last[c] * v, -32768.f, 32767.f));
        }
        out.store(r, std::memory_order_release);
    }

public:
    std::atomic<float> volume{1};
    /** Milliseconds kept ready. */
    std::atomic<int> latency{64};
    std::atomic<int> starved{0};
    /** How often too much was waiting. */
    std::atomic<int> skipped{0};
    std::atomic<long long> frames{0};

    void open(double r) {
        close();
        rate = r > 1000 ? r : 48000;
        in = out = 0; at = 0; filling = true;
        AAudioStreamBuilder* b = nullptr;
        if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return;
        AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
        AAudioStreamBuilder_setChannelCount(b, 2);
        AAudioStreamBuilder_setSampleRate(b, 48000);
        AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
        AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_GAME);
        AAudioStreamBuilder_setDataCallback(b, give, this);
        AAudioStreamBuilder_setErrorCallback(b, error, this);
        if (AAudioStreamBuilder_openStream(b, &stream) == AAUDIO_OK) {
            device = AAudioStream_getSampleRate(stream);
            AAudioStream_setBufferSizeInFrames(stream, AAudioStream_getFramesPerBurst(stream) * 3);
            AAudioStream_requestStart(stream);
        } else stream = nullptr;
        AAudioStreamBuilder_delete(b);
        lost = false;
    }
    void close() { if (stream) { AAudioStream_requestStop(stream); AAudioStream_close(stream); stream = nullptr; } }
    /** The headphones were pulled out, say: open again on what is there now. */
    void mend() { if (lost.exchange(false)) open(rate); }
    void pause(bool on) { if (stream) { if (on) AAudioStream_requestPause(stream); else AAudioStream_requestStart(stream); } }
    void put(const int16_t* s, size_t n) {
        frames += n;
        uint32_t w = in.load(std::memory_order_relaxed);
        const uint32_t r = out.load(std::memory_order_acquire);
        // Full: the oldest would be overtaken, so the newest goes.
        n = std::min<size_t>(n, FRAMES - 8 - std::min<uint32_t>(w - r, FRAMES - 8));
        for (size_t i = 0; i < n; i++, w++) std::memcpy(&ring[(w % FRAMES) * 2], s + i * 2, 4);
        in.store(w, std::memory_order_release);
    }
    /** How full it is, in percent of twice what is wanted. */
    int level() { return std::clamp<int>(static_cast<int>((in - out) * 50 / std::max(1.0, rate * latency / 1000)), 0, 100); }
};
