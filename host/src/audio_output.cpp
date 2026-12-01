// SDL2 sound output for the RT64 build.
//
// The game's audio thread hands over each buffer the audio microcode mixed
// (osAiSetNextBuffer) and paces itself by how much is still queued
// (osAiGetLength), so the SDL device is used in queue mode: the reported
// remaining frames are what SDL hasn't played yet.
//
// The device is opened once, at a fixed rate, and an SDL_AudioStream converts from
// the game's rate, which it changes now and then (a cutscene, for one): reopening the
// device each time took long enough on Android that a cutscene's sound came in late.

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <mutex>
#include <vector>

#include <SDL.h>

#include "ultramodern/timeline.hpp"
#include "recompui/config.h"

#include "conker.hpp"

namespace {
    constexpr int channels = 2;
    constexpr uint32_t one_buffer = 736;
    // Deterministic mode is paced by the timeline. The device starts or resumes after two buffers.
    constexpr uint32_t timeline_cushion = 2 * one_buffer;
    constexpr uint32_t timeline_limit = 8 * one_buffer;

    std::mutex audio_mutex;
    SDL_AudioDeviceID device = 0;
    uint32_t game_rate = 0;
    std::vector<float> convert_buffer;

#if defined(__ANDROID__)
    constexpr uint32_t output_rate = 48000;
    SDL_AudioStream* stream = nullptr;
    std::vector<float> output_buffer;

    // Adapt the queue when it repeatedly runs dry after audible buffers (upstream issue #136).
    // Keep at most one extra game buffer and reduce the cushion once playback settles.
    using AudioClock = std::chrono::steady_clock;
    constexpr uint32_t cushion_step = one_buffer / 4;
    uint32_t cushion = 0;
    AudioClock::time_point last_queued;
    AudioClock::time_point last_change;
    AudioClock::time_point last_logged;
    float last_peak = 0.0f;

    void adjust_cushion(float peak) {
        const auto now = AudioClock::now();
        const bool underrun = last_peak > (4.0f / 32768.0f) &&
            now - last_queued < std::chrono::milliseconds(250) && SDL_GetQueuedAudioSize(device) == 0;
        last_queued = now;
        last_peak = peak;
        if (underrun) {
            cushion = std::min(cushion + cushion_step, one_buffer);
            last_change = now;
            if (now - last_logged >= std::chrono::seconds(1)) {
                last_logged = now;
                std::printf("[audio] output underrun, keeping %u ms extra queued\n", cushion * 1000 / game_rate);
            }
        }
        else if (cushion > 0 && now - last_change >= std::chrono::minutes(1)) {
            cushion -= cushion_step;
            last_change = now;
        }
    }
#endif

    void open_device(uint32_t frequency) {
#if defined(__ANDROID__)
        if (device != 0) {
            return;
        }
        // AAudio: Android's low-latency output (SDL would otherwise pick OpenSL ES).
        SDL_SetHint(SDL_HINT_AUDIODRIVER, "aaudio,openslES");
#endif
        if (!SDL_WasInit(SDL_INIT_AUDIO) && SDL_InitSubSystem(SDL_INIT_AUDIO) != 0) {
            std::fprintf(stderr, "[audio] SDL audio init failed: %s\n", SDL_GetError());
            return;
        }
#if !defined(__ANDROID__)
        if (device != 0) {
            SDL_CloseAudioDevice(device);
            device = 0;
        }
#endif
        SDL_AudioSpec want{};
#if defined(__ANDROID__)
        want.freq = output_rate;
        want.samples = 512;
#else
        want.freq = static_cast<int>(frequency);
        want.samples = 256;
#endif
        want.format = AUDIO_F32SYS;
        want.channels = channels;
        // No allowed changes: SDL converts to whatever the output device uses.
        device = SDL_OpenAudioDevice(nullptr, 0, &want, nullptr, 0);
        if (device == 0) {
            std::fprintf(stderr, "[audio] SDL_OpenAudioDevice failed: %s\n", SDL_GetError());
            return;
        }
#if defined(__ANDROID__)
        std::printf("[audio] output: %s at %d Hz\n", SDL_GetCurrentAudioDriver(), want.freq);
#endif
        if (!ultramodern::timeline::enabled()) {
            SDL_PauseAudioDevice(device, 0);
        }
    }

    uint64_t queued_game_frames() {
        const uint64_t frames = SDL_GetQueuedAudioSize(device) / (channels * sizeof(float));
#if defined(__ANDROID__)
        return frames * game_rate / output_rate;
#else
        return frames;
#endif
    }
}

void conker::audio::set_frequency(uint32_t frequency) {
    std::lock_guard lock{audio_mutex};
    open_device(frequency);
#if defined(__ANDROID__)
    if (frequency == game_rate && stream != nullptr) {
        return;
    }
    // Only the conversion changes; what's already queued plays out.
    if (stream != nullptr) {
        SDL_FreeAudioStream(stream);
    }
    // The new converter has to accumulate samples again. Don't count that gap as an underrun.
    last_peak = 0.0f;
    stream = SDL_NewAudioStream(AUDIO_F32SYS, channels, (int)frequency, AUDIO_F32SYS, channels, output_rate);
    if (stream == nullptr) {
        std::fprintf(stderr, "[audio] SDL_NewAudioStream failed: %s\n", SDL_GetError());
    }
#endif
    game_rate = frequency;
}

void conker::audio::queue_samples(int16_t* samples, size_t sample_count) {
    std::lock_guard lock{audio_mutex};
    sample_count -= sample_count % channels;
    if (device == 0 || game_rate == 0 || sample_count == 0) {
        return;
    }
#if defined(__ANDROID__)
    if (stream == nullptr) {
        return;
    }
#endif
    const bool deterministic = ultramodern::timeline::enabled();
    if (deterministic) {
        const uint64_t queued = queued_game_frames();
        if (queued + sample_count / channels > timeline_limit) {
            return;
        }
        if (queued == 0) {
            SDL_PauseAudioDevice(device, 1);
        }
    }
    // RDRAM is kept as native-endian 32-bit words, so each stereo frame's two 16-bit
    // samples read back swapped: [i + 1] is the left channel and [i] the right.
    // Scaled by the main volume from the Sound settings (0-100).
    const float scale = static_cast<float>(recompui::config::sound::get_main_volume()) / (100.0f * 32768.0f);
    convert_buffer.resize(sample_count);
    for (size_t i = 0; i + 1 < sample_count; i += channels) {
        convert_buffer[i + 0] = samples[i + 1] * scale;
        convert_buffer[i + 1] = samples[i + 0] * scale;
    }
#if defined(__ANDROID__)
    if (SDL_AudioStreamPut(stream, convert_buffer.data(), static_cast<int>(sample_count * sizeof(float))) != 0) {
        return;
    }
    const int available = SDL_AudioStreamAvailable(stream);
    if (available <= 0) {
        return;
    }
    output_buffer.resize(static_cast<size_t>(available) / sizeof(float));
    const int got = SDL_AudioStreamGet(stream, output_buffer.data(), available);
    if (got <= 0) {
        return;
    }
    if (!deterministic) {
        float peak = 0.0f;
        for (int i = 0; i < got / static_cast<int>(sizeof(float)); ++i) {
            peak = std::max(peak, std::abs(output_buffer[i]));
        }
        adjust_cushion(peak);
    }
    SDL_QueueAudio(device, output_buffer.data(), static_cast<Uint32>(got));
#else
    SDL_QueueAudio(device, convert_buffer.data(), static_cast<Uint32>(sample_count * sizeof(float)));
#endif
    if (deterministic && SDL_GetAudioDeviceStatus(device) == SDL_AUDIO_PAUSED &&
        queued_game_frames() >= timeline_cushion) {
        SDL_PauseAudioDevice(device, 0);
    }
}

size_t conker::audio::get_frames_remaining() {
    std::lock_guard lock{audio_mutex};
    if (device == 0 || game_rate == 0) {
        return 0;
    }
    // On hardware AI_LEN only counts what is left of the buffer playing now, not the
    // one queued behind it. Conker's audio thread (func_100095A0) makes its next
    // buffer short (552 frames instead of 736) whenever 249 or more samples are
    // left, so reporting the whole SDL queue makes it underrun and pop. Leave one
    // buffer out, so the queue settles at about a buffer and a half.
    uint32_t left_out = one_buffer;
#if defined(__ANDROID__)
    left_out += cushion;
#endif
    const uint64_t queued = queued_game_frames();
    return queued > left_out ? static_cast<size_t>(queued - left_out) : 0;
}
