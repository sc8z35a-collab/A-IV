#pragma once

#include "adpf_manager.h"
#include "crossfeed.h"
#include "dsp_thread_pool.h"
#include "dsp_types.h"
#include "noise_shaper_dither.h"
#include "partitioned_convolver.h"
#include "reference_bwe.h"
#include "sinc_resampler.h"
#include "spectrum_analyzer.h"
#include "true_peak_limiter.h"

#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <mutex>
#include <vector>

namespace ontu {

enum class TestToneMode : int32_t {
    Off = 0,
    Sine1kHz = 1,
    PinkNoise = 2,
    LogSweep = 3
};

/**
 * Unified ONTU FP64 Real-Time Audio Enhancement Pipeline.
 *
 * Shared between:
 *  - System-wide Audio Capture -> Oboe/AAudio 96kHz Bluetooth output (WH-H800 LDAC)
 *  - ONTU Pure Direct Media3 AudioProcessor (local Hi-Res FLAC/WAV & local MP4/MKV video)
 *  - Host Linux quantitative audio verification suite (THD+N, Aliasing, True-Peak, FIR)
 */
class OntuDspPipeline {
public:
    OntuDspPipeline();
    ~OntuDspPipeline();

    void initialize(int32_t inputSampleRate, int32_t outputSampleRate);
    void reset();

    // Thread-safe configuration updates (can be called from UI thread at any time)
    void setConfig(const DspConfig& config);
    DspConfig getConfig() const;

    void setPeqBands(const std::array<PeqBand, kMaxPeqBands>& bands);
    bool loadFirImpulseResponse(const std::vector<double>& irL, const std::vector<double>& irR);
    void clearFirImpulseResponse();

    void setTestToneMode(TestToneMode mode) noexcept;
    bool isTestToneActive() const noexcept { return testToneMode_.load(std::memory_order_relaxed) != 0; }
    void setThermalGuard(ThermalGuardLevel level);

    /**
     * Processes stereo interleaved float input frames at inputSampleRate
     * and writes stereo interleaved float output frames at outputSampleRate.
     * Returns number of output frames written.
     */
    size_t processInterleaved(const float* inInterleaved,
                              size_t inFrames,
                              float* outInterleaved,
                              size_t maxOutFrames) noexcept;

    /**
     * Snapshot of real-time telemetry & 64-band 20Hz-40kHz FFT spectrum.
     */
    DspTelemetry getTelemetry() const;

    /**
     * Returns worker pool Linux TIDs so OboeAudioEngine can register them in ADPF.
     */
    std::vector<int32_t> getWorkerThreadIds() const { return threadPool_.getWorkerTids(); }

    void setExternalMetrics(float callbackUs, float targetBudgetUs, uint32_t xruns, bool adpfActive, float thermalHeadroom) noexcept;

    // Exposed for quantitative True-Peak verification
    const TruePeakLimiter& limiter() const noexcept { return limiter_; }

private:
    struct ProfileParams {
        int32_t sincTaps = 2048;
        int32_t oversamplingFactor = 4;
        size_t maxFirTaps = 32768;
        size_t firBlockSize = 512;
        double limiterLookaheadMs = 5.0;
        int32_t workerThreads = 4;
        FilterPhaseMode effectivePhase = FilterPhaseMode::LinearPhase;
    };

    ProfileParams resolveProfileParams(const DspConfig& cfg) const noexcept;
    void applyPendingConfigurationLocked();
    void generateTestTone(double* l, double* r, size_t frames, int32_t sampleRate) noexcept;

    mutable std::mutex configMutex_;
    DspConfig pendingConfig_{};
    DspConfig activeConfig_{};
    std::array<PeqBand, kMaxPeqBands> pendingPeq_{};
    std::vector<double> storedIrL_;
    std::vector<double> storedIrR_;
    std::atomic<bool> configDirty_{true};
    std::atomic<bool> peqDirty_{false};
    std::atomic<bool> firDirty_{false};
    std::atomic<int32_t> testToneMode_{0};
    bool initialized_ = false;

    ProfileParams activeParams_{};
    DspThreadPool threadPool_;

    // Core FP64 DSP stages
    SincResampler resampler_;
    SincResampler bypassResampler_; // Ultra-clean unity-level reference path for loudness-matched A/B bypass
    ReferenceBandwidthExtender bwe_;
    PrecisionPeqCascade peq_;
    PartitionedFftConvolver convolver_;
    ReferenceCrossfeed crossfeed_;
    TruePeakLimiter limiter_;
    NoiseShaperDither24 dither_;
    SpectrumAnalyzer analyzer_;

    // Preallocated scratch buffers (zero heap allocations during real-time processInterleaved)
    static constexpr size_t kMaxScratchFrames = 16384;
    std::vector<double> inBufL_;
    std::vector<double> inBufR_;
    std::vector<double> procBufL_;
    std::vector<double> procBufR_;
    std::vector<double> dryBufL_;
    std::vector<double> dryBufR_;

    // Click-free 10ms bypass crossfade state
    double bypassMix_ = 0.0; // 0.0 = wet (ONTU active), 1.0 = dry (A/B bypass)

    // Test tone generator state
    double tonePhase_ = 0.0;
    double sweepTime_ = 0.0;
    std::array<double, 7> pinkB_{};
    uint64_t pinkSeed_ = 0x123456789ABCDEF0ULL;

    // Telemetry state
    mutable std::mutex telemetryMutex_;
    DspTelemetry telemetry_{};
    std::atomic<uint64_t> processedFrames_{0};
    std::atomic<float> extCallbackUs_{0.0f};
    std::atomic<float> extTargetBudgetUs_{0.0f};
    std::atomic<uint32_t> extXruns_{0};
    std::atomic<bool> extAdpfActive_{false};
    std::atomic<float> extThermalHeadroom_{0.0f};
};

} // namespace ontu
