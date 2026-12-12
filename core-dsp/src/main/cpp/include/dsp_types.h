#pragma once

#include <array>
#include <atomic>
#include <cstdint>

namespace ontu {

constexpr int32_t kMaxChannels = 2;
constexpr int32_t kSpectrumBands = 64;
constexpr int32_t kMaxPeqBands = 16;
constexpr int32_t kMaxFirTaps = 131072; // 131K taps for UNLEASHED 100% mode
constexpr int32_t kDefaultLdacSampleRate = 96000; // Sony WH-H800 LDAC 96kHz/990kbps

enum class PerformanceProfile : int32_t {
    EcoHiFi = 0,         // ~15% CPU, 2x OS, 512-tap MinPhase Sinc, 4x True-Peak
    StudioReference = 1, // ~50% CPU, 4x OS, 2048-tap Sinc, up to 32K FIR, 8x True-Peak (Default)
    Unleashed100 = 2,    // 100% ADPF All-Big-Core, 8x OS, 4096-tap Sinc, up to 131K FIR, 8x True-Peak
    VideoSync = 3        // <10ms DSP latency, 256-tap MinPhase Sinc, 1.5ms 8x True-Peak
};

enum class FilterPhaseMode : int32_t {
    LinearPhase = 0,
    MinimumPhase = 1,
    Apodizing = 2
};

enum class ThermalGuardLevel : int32_t {
    Normal = 0,
    ModerateScaling = 1,
    SevereScaling = 2
};

enum class PeqFilterType : int32_t {
    Peaking = 0,
    LowShelf = 1,
    HighShelf = 2
};

struct PeqBand {
    bool enabled = false;
    PeqFilterType type = PeqFilterType::Peaking;
    double freqHz = 1000.0;
    double gainDb = 0.0;
    double q = 1.0;
};

struct DspConfig {
    PerformanceProfile profile = PerformanceProfile::StudioReference;
    FilterPhaseMode phaseMode = FilterPhaseMode::LinearPhase;
    ThermalGuardLevel thermalGuard = ThermalGuardLevel::Normal;

    // True Reference defaults: zero coloration, bit-transparent below True-Peak ceiling
    bool bypass = false;                 // Loudness-matched A/B bypass
    double preampGainDb = 0.0;           // Manual headroom gain (-12 to +6 dB)
    double truePeakCeilingDb = -1.0;     // -1.0 dBTP protects Sony WH-H800 LDAC encoder from ISP clipping
    bool truePeakLimiterEnabled = true;

    bool ditherEnabled = true;           // 24-bit TPDF dither
    int32_t noiseShapingOrder = 5;       // 0 = pure TPDF, 3 = light, 5 = 96kHz psychoacoustic

    // Optional lossy-source restoration (OFF by default for pure reference)
    bool referenceBweEnabled = false;
    double referenceBweMix = 0.18;       // Subtle reference range (0.0 - 0.35)

    // Optional natural reference crossfeed (OFF by default)
    bool crossfeedEnabled = false;
    double crossfeedAmount = 0.25;       // 0.0 - 1.0

    // Optional precision FIR convolution & PEQ (OFF/flat by default)
    bool firEnabled = false;
    bool eqEnabled = false;

    int32_t inputSampleRate = 48000;
    int32_t outputSampleRate = kDefaultLdacSampleRate;
};

struct DspTelemetry {
    int32_t inputSampleRate = 48000;
    int32_t internalSampleRate = 384000;
    int32_t outputSampleRate = 96000;
    int32_t activeSincTaps = 2048;
    int32_t activeFirTaps = 0;
    int32_t oversamplingFactor = 4;
    int32_t activeWorkerThreads = 4;
    int32_t activeProfile = static_cast<int32_t>(PerformanceProfile::StudioReference);
    int32_t thermalGuardLevel = 0;

    float truePeakDbL = -120.0f;
    float truePeakDbR = -120.0f;
    float rmsDbL = -120.0f;
    float rmsDbR = -120.0f;
    float gainReductionDb = 0.0f;
    float cpuLoadPercent = 0.0f;
    float callbackTimeUs = 0.0f;
    float targetBudgetUs = 0.0f;
    float latencyMs = 0.0f;
    float thermalHeadroom = 1.0f;

    uint64_t processedFrames = 0;
    uint32_t xrunCount = 0;
    bool adpfActive = false;
    bool bypassActive = false;

    std::array<float, kSpectrumBands> spectrumDb{};
};

} // namespace ontu
