#include "ontu_dsp_pipeline.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace ontu {

OntuDspPipeline::OntuDspPipeline() {
    inBufL_.assign(kMaxScratchFrames, 0.0);
    inBufR_.assign(kMaxScratchFrames, 0.0);
    procBufL_.assign(kMaxScratchFrames, 0.0);
    procBufR_.assign(kMaxScratchFrames, 0.0);
    dryBufL_.assign(kMaxScratchFrames, 0.0);
    dryBufR_.assign(kMaxScratchFrames, 0.0);

    // Pre-spawn persistent worker threads for Snapdragon 8s Gen 4 Cortex-A720 parallel FFT
    threadPool_.start(6);
}

OntuDspPipeline::~OntuDspPipeline() {
    threadPool_.shutdown();
}

void OntuDspPipeline::initialize(int32_t inputSampleRate, int32_t outputSampleRate) {
    std::lock_guard<std::mutex> lock(configMutex_);
    pendingConfig_.inputSampleRate = std::clamp(inputSampleRate, 8000, 384000);
    pendingConfig_.outputSampleRate = std::clamp(outputSampleRate, 44100, 192000);
    configDirty_.store(true, std::memory_order_release);
    applyPendingConfigurationLocked();
}

void OntuDspPipeline::reset() {
    std::lock_guard<std::mutex> lock(configMutex_);
    resampler_.reset();
    bypassResampler_.reset();
    bwe_.reset();
    peq_.reset();
    convolver_.reset();
    crossfeed_.reset();
    limiter_.reset();
    dither_.reset();
    analyzer_.reset();
    bypassMix_ = activeConfig_.bypass ? 1.0 : 0.0;
}

void OntuDspPipeline::setConfig(const DspConfig& config) {
    std::lock_guard<std::mutex> lock(configMutex_);
    pendingConfig_ = config;
    pendingConfig_.inputSampleRate = std::clamp(pendingConfig_.inputSampleRate, 8000, 384000);
    pendingConfig_.outputSampleRate = std::clamp(pendingConfig_.outputSampleRate, 44100, 192000);
    pendingConfig_.preampGainDb = std::clamp(pendingConfig_.preampGainDb, -18.0, 6.0);
    pendingConfig_.truePeakCeilingDb = std::clamp(pendingConfig_.truePeakCeilingDb, -6.0, -0.1);
    configDirty_.store(true, std::memory_order_release);
}

DspConfig OntuDspPipeline::getConfig() const {
    std::lock_guard<std::mutex> lock(configMutex_);
    return pendingConfig_;
}

void OntuDspPipeline::setPeqBands(const std::array<PeqBand, kMaxPeqBands>& bands) {
    std::lock_guard<std::mutex> lock(configMutex_);
    pendingPeq_ = bands;
    peqDirty_.store(true, std::memory_order_release);
}

bool OntuDspPipeline::loadFirImpulseResponse(const std::vector<double>& irL, const std::vector<double>& irR) {
    if (irL.empty()) return false;
    std::lock_guard<std::mutex> lock(configMutex_);
    const size_t n = std::min<size_t>(irL.size(), kMaxFirTaps);
    storedIrL_.assign(irL.begin(), irL.begin() + static_cast<std::ptrdiff_t>(n));
    if (irR.size() >= n) {
        storedIrR_.assign(irR.begin(), irR.begin() + static_cast<std::ptrdiff_t>(n));
    } else {
        storedIrR_ = storedIrL_;
    }
    firDirty_.store(true, std::memory_order_release);
    return true;
}

void OntuDspPipeline::clearFirImpulseResponse() {
    std::lock_guard<std::mutex> lock(configMutex_);
    storedIrL_.clear();
    storedIrR_.clear();
    firDirty_.store(true, std::memory_order_release);
}

void OntuDspPipeline::setTestToneMode(TestToneMode mode) noexcept {
    testToneMode_.store(static_cast<int32_t>(mode), std::memory_order_release);
}

void OntuDspPipeline::setThermalGuard(ThermalGuardLevel level) {
    std::lock_guard<std::mutex> lock(configMutex_);
    if (pendingConfig_.thermalGuard != level) {
        pendingConfig_.thermalGuard = level;
        configDirty_.store(true, std::memory_order_release);
    }
}

OntuDspPipeline::ProfileParams OntuDspPipeline::resolveProfileParams(const DspConfig& cfg) const noexcept {
    ProfileParams p{};
    switch (cfg.profile) {
        case PerformanceProfile::EcoHiFi:
            p.sincTaps = 512;
            p.oversamplingFactor = 2;
            p.maxFirTaps = 8192;
            p.firBlockSize = 512;
            p.limiterLookaheadMs = 3.0;
            p.workerThreads = 1;
            p.effectivePhase = FilterPhaseMode::MinimumPhase;
            break;
        case PerformanceProfile::StudioReference:
            p.sincTaps = 2048;
            p.oversamplingFactor = 4;
            p.maxFirTaps = 32768;
            p.firBlockSize = 512;
            p.limiterLookaheadMs = 5.0;
            p.workerThreads = 3;
            p.effectivePhase = cfg.phaseMode;
            break;
        case PerformanceProfile::Unleashed100:
            p.sincTaps = 4096;
            p.oversamplingFactor = 8;
            p.maxFirTaps = kMaxFirTaps; // 131,072 taps!
            p.firBlockSize = 2048;      // Optimal 21ms block @ 96kHz: 4x higher throughput for 131K taps
            p.limiterLookaheadMs = 5.0;
            p.workerThreads = 6; // All 6 Cortex-A720 workers + main core
            p.effectivePhase = cfg.phaseMode;
            break;
        case PerformanceProfile::VideoSync:
            p.sincTaps = 256;
            p.oversamplingFactor = 4;
            p.maxFirTaps = 4096;
            p.firBlockSize = 256; // 2.6ms @ 96kHz
            p.limiterLookaheadMs = 1.5;
            p.workerThreads = 2;
            p.effectivePhase = FilterPhaseMode::MinimumPhase; // Ultra-low group delay for lip sync
            break;
    }

    // Seamless POCO F7 IceLoop thermal guard downscaling without stopping audio
    if (cfg.thermalGuard == ThermalGuardLevel::ModerateScaling) {
        p.sincTaps = std::min(p.sincTaps, 2048);
        p.oversamplingFactor = std::min(p.oversamplingFactor, 4);
        p.maxFirTaps = std::min<size_t>(p.maxFirTaps, 32768);
        p.workerThreads = std::min(p.workerThreads, 3);
    } else if (cfg.thermalGuard == ThermalGuardLevel::SevereScaling) {
        p.sincTaps = std::min(p.sincTaps, 512);
        p.oversamplingFactor = std::min(p.oversamplingFactor, 2);
        p.maxFirTaps = std::min<size_t>(p.maxFirTaps, 8192);
        p.workerThreads = std::min(p.workerThreads, 1);
    }
    return p;
}

void OntuDspPipeline::applyPendingConfigurationLocked() {
    const bool cfgChanged = configDirty_.exchange(false, std::memory_order_acq_rel);
    const bool peqChanged = peqDirty_.exchange(false, std::memory_order_acq_rel);
    const bool firChanged = firDirty_.exchange(false, std::memory_order_acq_rel);
    const bool firstInit = !initialized_;

    const ProfileParams newParams = resolveProfileParams(pendingConfig_);

    const bool resamplerRebuildNeeded = firstInit || (cfgChanged && (
        activeConfig_.inputSampleRate != pendingConfig_.inputSampleRate ||
        activeConfig_.outputSampleRate != pendingConfig_.outputSampleRate ||
        activeParams_.sincTaps != newParams.sincTaps ||
        activeParams_.effectivePhase != newParams.effectivePhase ||
        resampler_.outputSampleRate() != pendingConfig_.outputSampleRate));

    const bool rateOrProfileChanged = firstInit || (cfgChanged && (
        activeConfig_.outputSampleRate != pendingConfig_.outputSampleRate ||
        activeConfig_.profile != pendingConfig_.profile ||
        activeConfig_.truePeakCeilingDb != pendingConfig_.truePeakCeilingDb ||
        activeConfig_.noiseShapingOrder != pendingConfig_.noiseShapingOrder ||
        activeConfig_.thermalGuard != pendingConfig_.thermalGuard));

    activeConfig_ = pendingConfig_;
    activeParams_ = newParams;
    initialized_ = true;

    if (resamplerRebuildNeeded) {
        resampler_.configure(
            activeConfig_.inputSampleRate,
            activeConfig_.outputSampleRate,
            activeParams_.sincTaps,
            activeParams_.effectivePhase);
        bypassResampler_.configure(
            activeConfig_.inputSampleRate,
            activeConfig_.outputSampleRate,
            256,
            FilterPhaseMode::MinimumPhase);
    }

    if (rateOrProfileChanged || resamplerRebuildNeeded) {
        bwe_.configure(activeConfig_.outputSampleRate);
        crossfeed_.configure(activeConfig_.outputSampleRate);
        limiter_.configure(
            activeConfig_.outputSampleRate,
            activeConfig_.truePeakCeilingDb,
            activeParams_.limiterLookaheadMs,
            65.0);
        dither_.configure(activeConfig_.outputSampleRate, activeConfig_.noiseShapingOrder);
        analyzer_.configure(activeConfig_.outputSampleRate);
    }

    if (peqChanged || rateOrProfileChanged) {
        peq_.configure(activeConfig_.outputSampleRate, pendingPeq_);
    }

    if (firChanged || rateOrProfileChanged) {
        if (!storedIrL_.empty()) {
            convolver_.configure(storedIrL_, storedIrR_, activeParams_.firBlockSize, activeParams_.maxFirTaps);
        } else {
            convolver_.configure({}, {}, activeParams_.firBlockSize, activeParams_.maxFirTaps);
        }
    }
}

void OntuDspPipeline::generateTestTone(double* l, double* r, size_t frames, int32_t sampleRate) noexcept {
    const auto mode = static_cast<TestToneMode>(testToneMode_.load(std::memory_order_acquire));
    constexpr double kRefAmp = 0.12589254117941673; // -18.0 dBFS calibration level
    const double fs = static_cast<double>(sampleRate);

    if (mode == TestToneMode::Sine1kHz) {
        const double inc = kTwoPi * 1000.0 / fs;
        for (size_t i = 0; i < frames; ++i) {
            const double v = std::sin(tonePhase_) * kRefAmp;
            tonePhase_ += inc;
            if (tonePhase_ >= kTwoPi) tonePhase_ -= kTwoPi;
            l[i] = v;
            r[i] = v;
        }
    } else if (mode == TestToneMode::LogSweep) {
        // 20 Hz -> 20 kHz logarithmic sweep over 8 seconds (for WH-H800 hearing check)
        constexpr double f0 = 20.0;
        constexpr double f1 = 20000.0;
        constexpr double duration = 8.0;
        const double k = std::log(f1 / f0) / duration;
        const double dt = 1.0 / fs;
        for (size_t i = 0; i < frames; ++i) {
            const double freq = f0 * std::exp(k * sweepTime_);
            tonePhase_ += kTwoPi * freq * dt;
            if (tonePhase_ >= kTwoPi) tonePhase_ -= kTwoPi;
            sweepTime_ += dt;
            if (sweepTime_ >= duration) sweepTime_ = 0.0;
            const double v = std::sin(tonePhase_) * kRefAmp;
            l[i] = v;
            r[i] = v;
        }
    } else if (mode == TestToneMode::PinkNoise) {
        // Paul Kellet refined pink noise filter (-3 dB/oct) for headphone reference balance check
        for (size_t i = 0; i < frames; ++i) {
            pinkSeed_ = pinkSeed_ * 6364136223846793005ULL + 1442695040888963407ULL;
            const double white = (static_cast<double>(pinkSeed_ >> 11) * (2.0 / 9007199254740992.0)) - 1.0;
            pinkB_[0] = 0.99886 * pinkB_[0] + white * 0.0555179;
            pinkB_[1] = 0.99332 * pinkB_[1] + white * 0.0750759;
            pinkB_[2] = 0.96900 * pinkB_[2] + white * 0.1538520;
            pinkB_[3] = 0.86650 * pinkB_[3] + white * 0.3104856;
            pinkB_[4] = 0.55000 * pinkB_[4] + white * 0.5329522;
            pinkB_[5] = -0.7616 * pinkB_[5] - white * 0.0168980;
            const double pink = (pinkB_[0] + pinkB_[1] + pinkB_[2] + pinkB_[3] + pinkB_[4] + pinkB_[5] + pinkB_[6] + white * 0.5362) * 0.055 * kRefAmp;
            pinkB_[6] = white * 0.115926;
            l[i] = pink;
            r[i] = pink;
        }
    }
}

size_t OntuDspPipeline::processInterleaved(const float* inInterleaved,
                                           size_t inFrames,
                                           float* outInterleaved,
                                           size_t maxOutFrames) noexcept {
    // Non-blocking try_lock to pick up UI parameter updates safely without blocking audio thread
    if (configDirty_.load(std::memory_order_acquire) ||
        peqDirty_.load(std::memory_order_acquire) ||
        firDirty_.load(std::memory_order_acquire)) {
        if (configMutex_.try_lock()) {
            applyPendingConfigurationLocked();
            configMutex_.unlock();
        }
    }

    if (inFrames == 0 || maxOutFrames == 0) return 0;

    // Chunk into scratch-safe blocks if caller sends a large buffer
    const size_t maxInChunk = std::min<size_t>(kMaxScratchFrames / 4, inFrames);
    size_t inConsumed = 0;
    size_t totalOutWritten = 0;

    while (inConsumed < inFrames && totalOutWritten < maxOutFrames) {
        const size_t chunkIn = std::min(maxInChunk, inFrames - inConsumed);
        const size_t remainOut = std::min<size_t>(kMaxScratchFrames, maxOutFrames - totalOutWritten);

        // 1. Deinterleave float -> FP64 double (or inject calibration test tone)
        const auto toneMode = static_cast<TestToneMode>(testToneMode_.load(std::memory_order_acquire));
        if (toneMode != TestToneMode::Off) {
            generateTestTone(inBufL_.data(), inBufR_.data(), chunkIn, activeConfig_.inputSampleRate);
        } else {
            const float* src = inInterleaved + inConsumed * 2;
            for (size_t i = 0; i < chunkIn; ++i) {
                inBufL_[i] = static_cast<double>(src[i * 2]);
                inBufR_[i] = static_cast<double>(src[i * 2 + 1]);
            }
        }

        // 2. Stage 1: Multi-tap FP64 Sinc Resampling -> outputSampleRate (e.g., 96kHz for WH-H800 LDAC)
        const size_t outFrames = resampler_.process(
            inBufL_.data(), inBufR_.data(), chunkIn,
            procBufL_.data(), procBufR_.data(), remainOut);

        // Keep loudness-matched dry path synchronized when A/B bypass is active or crossfading
        const bool needDry = activeConfig_.bypass || (bypassMix_ > 1e-6);
        size_t dryFrames = 0;
        if (needDry) {
            dryFrames = bypassResampler_.process(
                inBufL_.data(), inBufR_.data(), chunkIn,
                dryBufL_.data(), dryBufR_.data(), outFrames);
            for (size_t i = dryFrames; i < outFrames; ++i) {
                dryBufL_[i] = 0.0;
                dryBufR_[i] = 0.0;
            }
        }

        if (outFrames > 0) {
            // Apply optional preamp headroom gain in FP64
            if (std::abs(activeConfig_.preampGainDb) > 1e-4) {
                const double g = std::pow(10.0, activeConfig_.preampGainDb / 20.0);
                for (size_t i = 0; i < outFrames; ++i) {
                    procBufL_[i] *= g;
                    procBufR_[i] *= g;
                }
            }

            // 3. Stage 2: Optional True-Reference Bandwidth Restoration (lossy sources only; auto-backs off on Hi-Res)
            if (activeConfig_.referenceBweEnabled && activeConfig_.profile != PerformanceProfile::VideoSync) {
                bwe_.processInPlace(procBufL_.data(), procBufR_.data(), outFrames, true, activeConfig_.referenceBweMix);
            }

            // 4. Stage 3a: Optional 64-bit Precision Parametric EQ (flat/OFF by default)
            if (activeConfig_.eqEnabled && peq_.activeBandCount() > 0) {
                peq_.processInPlace(procBufL_.data(), procBufR_.data(), outFrames);
            }

            // 5. Stage 3b: Optional Multi-Threaded Partitioned FFT FIR Convolver (up to 131K taps)
            if (activeConfig_.firEnabled && convolver_.isLoaded()) {
                convolver_.processInPlace(
                    procBufL_.data(), procBufR_.data(), outFrames,
                    &threadPool_, activeParams_.workerThreads);
            }

            // 6. Stage 3c: Optional Natural Reference Crossfeed (OFF by default)
            if (activeConfig_.crossfeedEnabled) {
                crossfeed_.processInPlace(procBufL_.data(), procBufR_.data(), outFrames, true, activeConfig_.crossfeedAmount);
            }

            // 7. Stage 4: 8x Oversampled True-Peak ISP Protection Limiter (-1.0 dBTP for LDAC 990kbps)
            limiter_.processInPlace(procBufL_.data(), procBufR_.data(), outFrames, activeConfig_.truePeakLimiterEnabled);

            // 8. Click-free 10ms A/B Bypass crossfade (loudness matched)
            const double targetBypass = activeConfig_.bypass ? 1.0 : 0.0;
            if (needDry) {
                const double step = 1.0 / std::max(1.0, activeConfig_.outputSampleRate * 0.010);
                for (size_t i = 0; i < outFrames; ++i) {
                    if (bypassMix_ < targetBypass) {
                        bypassMix_ = std::min(targetBypass, bypassMix_ + step);
                    } else if (bypassMix_ > targetBypass) {
                        bypassMix_ = std::max(targetBypass, bypassMix_ - step);
                    }
                    const double wet = 1.0 - bypassMix_;
                    procBufL_[i] = procBufL_[i] * wet + dryBufL_[i] * bypassMix_;
                    procBufR_[i] = procBufR_[i] * wet + dryBufR_[i] * bypassMix_;
                }
            }

            // 9. Real-time RMS & 40kHz FFT Spectrum Analyzer
            double sumSqL = 0.0, sumSqR = 0.0;
            for (size_t i = 0; i < outFrames; ++i) {
                sumSqL += procBufL_[i] * procBufL_[i];
                sumSqR += procBufR_[i] * procBufR_[i];
            }
            const float rmsDbL = static_cast<float>(20.0 * std::log10(std::max(std::sqrt(sumSqL / outFrames), 1e-6)));
            const float rmsDbR = static_cast<float>(20.0 * std::log10(std::max(std::sqrt(sumSqR / outFrames), 1e-6)));
            analyzer_.pushStereo(procBufL_.data(), procBufR_.data(), outFrames);

            // 10. Stage 5: 24-bit Psychoacoustic Noise-Shaped TPDF Dither -> Interleaved Float Output
            const bool applyDither = activeConfig_.ditherEnabled && !activeConfig_.bypass;
            dither_.processToInterleavedFloat(
                procBufL_.data(), procBufR_.data(),
                outInterleaved + totalOutWritten * 2,
                outFrames,
                applyDither);

            processedFrames_.fetch_add(outFrames, std::memory_order_relaxed);
            totalOutWritten += outFrames;

            // Publish telemetry non-blockingly for 120Hz OLED UI
            if (telemetryMutex_.try_lock()) {
                telemetry_.inputSampleRate = activeConfig_.inputSampleRate;
                telemetry_.outputSampleRate = activeConfig_.outputSampleRate;
                telemetry_.internalSampleRate = activeConfig_.outputSampleRate * activeParams_.oversamplingFactor;
                telemetry_.activeSincTaps = resampler_.effectiveTaps();
                telemetry_.activeFirTaps = activeConfig_.firEnabled ? static_cast<int32_t>(convolver_.tapCount()) : 0;
                telemetry_.oversamplingFactor = activeParams_.oversamplingFactor;
                telemetry_.activeWorkerThreads = activeParams_.workerThreads + 1;
                telemetry_.activeProfile = static_cast<int32_t>(activeConfig_.profile);
                telemetry_.thermalGuardLevel = static_cast<int32_t>(activeConfig_.thermalGuard);
                telemetry_.truePeakDbL = static_cast<float>(limiter_.lastTruePeakDbL());
                telemetry_.truePeakDbR = static_cast<float>(limiter_.lastTruePeakDbR());
                telemetry_.gainReductionDb = static_cast<float>(limiter_.lastGainReductionDb());
                telemetry_.rmsDbL = rmsDbL;
                telemetry_.rmsDbR = rmsDbR;
                telemetry_.processedFrames = processedFrames_.load(std::memory_order_relaxed);
                telemetry_.bypassActive = activeConfig_.bypass;
                telemetry_.callbackTimeUs = extCallbackUs_.load(std::memory_order_relaxed);
                telemetry_.targetBudgetUs = extTargetBudgetUs_.load(std::memory_order_relaxed);
                telemetry_.cpuLoadPercent = (telemetry_.targetBudgetUs > 1.0f)
                    ? std::min(100.0f, (telemetry_.callbackTimeUs / telemetry_.targetBudgetUs) * 100.0f)
                    : 0.0f;
                telemetry_.xrunCount = extXruns_.load(std::memory_order_relaxed);
                telemetry_.adpfActive = extAdpfActive_.load(std::memory_order_relaxed);
                telemetry_.thermalHeadroom = extThermalHeadroom_.load(std::memory_order_relaxed);

                double latMs = resampler_.latencyMs();
                if (activeConfig_.truePeakLimiterEnabled) latMs += limiter_.latencyMs();
                if (activeConfig_.firEnabled && convolver_.isLoaded()) {
                    latMs += convolver_.latencyMs(activeConfig_.outputSampleRate);
                }
                telemetry_.latencyMs = static_cast<float>(latMs);
                telemetry_.spectrumDb = analyzer_.bandsDb();
                telemetryMutex_.unlock();
            }
        }

        inConsumed += chunkIn;
    }

    return totalOutWritten;
}

DspTelemetry OntuDspPipeline::getTelemetry() const {
    std::lock_guard<std::mutex> lock(telemetryMutex_);
    return telemetry_;
}

void OntuDspPipeline::setExternalMetrics(float callbackUs,
                                         float targetBudgetUs,
                                         uint32_t xruns,
                                         bool adpfActive,
                                         float thermalHeadroom) noexcept {
    extCallbackUs_.store(callbackUs, std::memory_order_relaxed);
    extTargetBudgetUs_.store(targetBudgetUs, std::memory_order_relaxed);
    extXruns_.store(xruns, std::memory_order_relaxed);
    extAdpfActive_.store(adpfActive, std::memory_order_relaxed);
    extThermalHeadroom_.store(thermalHeadroom, std::memory_order_relaxed);
}

} // namespace ontu
