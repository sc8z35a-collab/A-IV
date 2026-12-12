#pragma once

#include "dsp_types.h"
#include "radix2_fft.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <complex>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace ontu {

/**
 * Real-time 4096-point Hann-windowed FP64 FFT Spectrum Analyzer (20 Hz - 40 kHz).
 * Designed for 120Hz AMOLED visualization of WH-H800 Hi-Res ultrasonic bandwidth.
 */
class SpectrumAnalyzer {
public:
    static constexpr size_t kFftSize = 4096;

    SpectrumAnalyzer() {
        fft_.init(kFftSize);
        window_.resize(kFftSize);
        for (size_t i = 0; i < kFftSize; ++i) {
            window_[i] = 0.5 * (1.0 - std::cos(kTwoPi * static_cast<double>(i) / static_cast<double>(kFftSize - 1)));
        }
        ring_.assign(kFftSize, 0.0);
        work_.assign(kFftSize, {0.0, 0.0});
        smoothedDb_.fill(-120.0f);
    }

    void configure(int32_t sampleRate) noexcept {
        sampleRate_ = std::max(8000, sampleRate);
        // Precompute log-spaced bin edges from 20 Hz to min(40 kHz, Nyquist)
        const double fMin = 20.0;
        const double fMax = std::min(40000.0, sampleRate_ * 0.49);
        const double binHz = static_cast<double>(sampleRate_) / static_cast<double>(kFftSize);

        for (int32_t b = 0; b < kSpectrumBands; ++b) {
            const double t0 = static_cast<double>(b) / static_cast<double>(kSpectrumBands);
            const double t1 = static_cast<double>(b + 1) / static_cast<double>(kSpectrumBands);
            const double hz0 = fMin * std::pow(fMax / fMin, t0);
            const double hz1 = fMin * std::pow(fMax / fMin, t1);
            size_t k0 = static_cast<size_t>(std::floor(hz0 / binHz));
            size_t k1 = static_cast<size_t>(std::ceil(hz1 / binHz));
            k0 = std::clamp<size_t>(k0, 1, kFftSize / 2 - 1);
            k1 = std::clamp<size_t>(std::max(k0 + 1, k1), 2, kFftSize / 2);
            bandStart_[static_cast<size_t>(b)] = k0;
            bandEnd_[static_cast<size_t>(b)] = k1;
        }
    }

    void reset() noexcept {
        std::fill(ring_.begin(), ring_.end(), 0.0);
        writePos_ = 0;
        samplesSinceFft_ = 0;
        smoothedDb_.fill(-120.0f);
    }

    void pushStereo(const double* l, const double* r, size_t frames) noexcept {
        for (size_t i = 0; i < frames; ++i) {
            ring_[writePos_] = 0.5 * (l[i] + r[i]);
            writePos_ = (writePos_ + 1) & (kFftSize - 1);
        }
        samplesSinceFft_ += frames;
        // Refresh spectrum roughly every ~1024-2048 samples (~50-90 Hz update rate @ 96kHz)
        if (samplesSinceFft_ >= 1536) {
            samplesSinceFft_ = 0;
            computeSpectrum();
        }
    }

    const std::array<float, kSpectrumBands>& bandsDb() const noexcept { return smoothedDb_; }

private:
    void computeSpectrum() noexcept {
        for (size_t i = 0; i < kFftSize; ++i) {
            const size_t idx = (writePos_ + i) & (kFftSize - 1);
            work_[i] = {ring_[idx] * window_[i], 0.0};
        }
        fft_.forward(work_.data());

        // Hann coherent gain compensation = 2.0 / (0.5 * kFftSize) = 4.0 / kFftSize
        const double norm = 4.0 / static_cast<double>(kFftSize);
        for (int32_t b = 0; b < kSpectrumBands; ++b) {
            const size_t k0 = bandStart_[static_cast<size_t>(b)];
            const size_t k1 = bandEnd_[static_cast<size_t>(b)];
            double maxMag = 0.0;
            for (size_t k = k0; k < k1; ++k) {
                const double mag = std::abs(work_[k]) * norm;
                if (mag > maxMag) maxMag = mag;
            }
            const float db = static_cast<float>(std::clamp(20.0 * std::log10(std::max(maxMag, 1e-6)), -120.0, 0.0));
            const float prev = smoothedDb_[static_cast<size_t>(b)];
            smoothedDb_[static_cast<size_t>(b)] = (db > prev)
                ? (prev * 0.35f + db * 0.65f)
                : (prev * 0.82f + db * 0.18f);
        }
    }

    int32_t sampleRate_ = 96000;
    Radix2Fft fft_;
    std::vector<double> window_;
    std::vector<double> ring_;
    std::vector<std::complex<double>> work_;
    std::array<size_t, kSpectrumBands> bandStart_{};
    std::array<size_t, kSpectrumBands> bandEnd_{};
    std::array<float, kSpectrumBands> smoothedDb_{};
    size_t writePos_ = 0;
    size_t samplesSinceFft_ = 0;
};

} // namespace ontu
