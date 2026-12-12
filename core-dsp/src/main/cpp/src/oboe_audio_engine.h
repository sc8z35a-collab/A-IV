#pragma once

#include "adpf_manager.h"
#include "lock_free_ring_buffer.h"
#include "ontu_dsp_pipeline.h"

#include <oboe/Oboe.h>

#include <atomic>
#include <cstdint>
#include <memory>
#include <vector>

namespace ontu {

/**
 * Real-Time Oboe / AAudio Output Engine for System-Wide Audio Capture -> Bluetooth LDAC 96kHz.
 *
 * - Reads captured PCM from wait-free SPSC ring buffer (zero locks in audio callback).
 * - Processes through OntuDspPipeline (FP64 Sinc + FIR + 8x True-Peak + 24-bit Noise Shaper).
 * - Registers callback TID + worker pool TIDs into Android ADPF PerformanceHintSession to keep
 *   Snapdragon 8s Gen 4's Cortex-X4 & Cortex-A720 cores boosted with 0 XRuns.
 * - Monitors AThermal headroom and seamlessly engages ThermalGuard if POCO F7 gets hot.
 */
class OboeAudioEngine : public oboe::AudioStreamDataCallback,
                        public oboe::AudioStreamErrorCallback {
public:
    explicit OboeAudioEngine(OntuDspPipeline& pipeline);
    ~OboeAudioEngine() override;

    bool start(int32_t captureSampleRate, int32_t targetOutputSampleRate, bool lowLatencyMode);
    void stop();
    bool isRunning() const noexcept { return running_.load(std::memory_order_acquire); }

    /**
     * Click-free anti-double-audio safety gate: when true (and no calibration test tone is active),
     * smoothly fades Oboe output to silence so ONTU never plays on top of an unmuted external app.
     */
    void setOutputMuted(bool muted) noexcept { outputMuted_.store(muted, std::memory_order_release); }
    bool isOutputMuted() const noexcept { return outputMuted_.load(std::memory_order_acquire); }

    size_t pushCapturedStereoFloat(const float* interleavedStereo, size_t numFrames) noexcept;
    size_t pushCapturedStereoPcm16(const int16_t* interleavedStereo, size_t numFrames) noexcept;

    int32_t actualOutputSampleRate() const noexcept { return actualOutSampleRate_.load(std::memory_order_relaxed); }

    // oboe::AudioStreamDataCallback
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* audioStream,
                                          void* audioData,
                                          int32_t numFrames) override;

    // oboe::AudioStreamErrorCallback
    void onErrorAfterClose(oboe::AudioStream* audioStream, oboe::Result error) override;

private:
    void ensureAdpfRegisteredOnAudioThread();

    OntuDspPipeline& pipeline_;
    LockFreeStereoRingBuffer inputRing_;
    LockFreeStereoRingBuffer outputRing_;
    AdpfManager adpf_;

    std::shared_ptr<oboe::AudioStream> stream_;
    std::atomic<bool> running_{false};
    std::atomic<bool> outputMuted_{false};
    std::atomic<bool> adpfInitialized_{false};
    std::atomic<int32_t> captureSampleRate_{48000};
    std::atomic<int32_t> actualOutSampleRate_{96000};
    std::atomic<bool> lowLatencyMode_{false};
    std::atomic<uint32_t> thermalCheckCounter_{0};
    float outputGateGain_{1.0f};

    // Preallocated scratch buffers used strictly inside audio callback
    std::vector<float> pullBuf_;
    std::vector<float> procOutBuf_;
    std::vector<float> pcm16ConvertBuf_;
};

} // namespace ontu
