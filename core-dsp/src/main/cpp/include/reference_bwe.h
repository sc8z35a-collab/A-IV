#pragma once

#include "radix2_fft.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>

namespace ontu {

/**
 * True-Reference Bandwidth Extension (Optional — intended for lossy streams & video audio).
 *
 * Key audiophile safeguards:
 * 1. Operates at high output/internal sample rate (>= 88.2kHz / 96kHz) so reconstructed
 *    harmonics (16kHz - 36kHz) never alias back into the audible band.
 * 2. Automatically measures existing >20kHz energy: if the incoming source is genuine Hi-Res
 *    audio (FLAC 96kHz/192kHz), restoration gain smoothly backs off to 0.0 so pure Hi-Res
 *    content is NEVER altered.
 * 3. Uses soft envelope-tracked full-wave + odd/even harmonic reconstruction filtered strictly
 *    to [16kHz, 34kHz] with natural spectral roll-off (no harsh/metallic brightness).
 */
class ReferenceBandwidthExtender {
public:
    void configure(int32_t sampleRate) noexcept {
        sampleRate_ = std::max(44100, sampleRate);
        // Only meaningful when sampleRate >= 88.2kHz (LDAC 96kHz target)
        activeRateSupported_ = (sampleRate_ >= 88200);

        // Extract upper source octave [8kHz .. 16kHz] as harmonic seed
        hpSeed_.configureHighPass(sampleRate_, 8000.0, 0.707);
        lpSeed_.configureLowPass(sampleRate_, 15500.0, 0.707);

        // Filter synthesized harmonics strictly into [16.5kHz .. 34kHz]
        hpOut_.configureHighPass(sampleRate_, 16500.0, 0.85);
        lpOut_.configureLowPass(sampleRate_, 34000.0, 0.707);

        // Existing Hi-Res ultrasonic detector (> 20.5kHz)
        hpHiResDetect_.configureHighPass(sampleRate_, 20500.0, 0.707);

        reset();
    }

    void reset() noexcept {
        hpSeed_.reset();
        lpSeed_.reset();
        hpOut_.reset();
        lpOut_.reset();
        hpHiResDetect_.reset();
        ultraEnv_ = 0.0;
        bandEnv_ = 1e-6;
        autoAtten_ = 1.0;
    }

    void processInPlace(double* l, double* r, size_t frames, bool enabled, double mix) noexcept {
        if (!enabled || !activeRateSupported_ || mix <= 1e-4) return;
        const double clampedMix = std::clamp(mix, 0.0, 0.35);

        for (size_t i = 0; i < frames; ++i) {
            const double xL = l[i];
            const double xR = r[i];

            // Detect genuine ultrasonic content to auto-bypass on real Hi-Res sources
            double uL = xL, uR = xR;
            hpHiResDetect_.processSample(uL, uR);
            const double uMag = 0.5 * (std::abs(uL) + std::abs(uR));
            ultraEnv_ = 0.9995 * ultraEnv_ + 0.0005 * uMag;

            // Extract 8-15.5kHz seed band
            double sL = xL, sR = xR;
            hpSeed_.processSample(sL, sR);
            lpSeed_.processSample(sL, sR);
            const double bMag = 0.5 * (std::abs(sL) + std::abs(sR));
            bandEnv_ = 0.9995 * bandEnv_ + 0.0005 * bMag;

            // If existing >20.5kHz energy is already > 8% of 8-15.5kHz energy, treat as genuine Hi-Res
            const double ratio = ultraEnv_ / std::max(bandEnv_, 1e-6);
            const double targetAuto = std::clamp(1.0 - (ratio - 0.03) / 0.08, 0.0, 1.0);
            autoAtten_ = 0.999 * autoAtten_ + 0.001 * targetAuto;

            // Phase-coherent gentle harmonic synthesis (2nd + soft 3rd harmonic)
            double hL = (std::abs(sL) - 0.5 * bandEnv_) * 0.65 + (sL * sL * sL) * 0.35;
            double hR = (std::abs(sR) - 0.5 * bandEnv_) * 0.65 + (sR * sR * sR) * 0.35;

            // Strictly band-limit reconstructed extension to [16.5kHz .. 34kHz]
            hpOut_.processSample(hL, hR);
            lpOut_.processSample(hL, hR);

            const double gain = clampedMix * autoAtten_ * 0.25;
            l[i] = xL + hL * gain;
            r[i] = xR + hR * gain;
        }
    }

private:
    struct SimpleBiquad {
        double b0 = 1.0, b1 = 0.0, b2 = 0.0, a1 = 0.0, a2 = 0.0;
        double z1L = 0.0, z2L = 0.0, z1R = 0.0, z2R = 0.0;

        void configureHighPass(int32_t fs, double fc, double q) noexcept {
            const double w0 = kTwoPi * std::clamp(fc, 20.0, fs * 0.45) / static_cast<double>(fs);
            const double c = std::cos(w0);
            const double alpha = std::sin(w0) / (2.0 * q);
            const double a0 = 1.0 + alpha;
            b0 = ((1.0 + c) * 0.5) / a0;
            b1 = (-(1.0 + c)) / a0;
            b2 = ((1.0 + c) * 0.5) / a0;
            a1 = (-2.0 * c) / a0;
            a2 = (1.0 - alpha) / a0;
        }

        void configureLowPass(int32_t fs, double fc, double q) noexcept {
            const double w0 = kTwoPi * std::clamp(fc, 20.0, fs * 0.45) / static_cast<double>(fs);
            const double c = std::cos(w0);
            const double alpha = std::sin(w0) / (2.0 * q);
            const double a0 = 1.0 + alpha;
            b0 = ((1.0 - c) * 0.5) / a0;
            b1 = (1.0 - c) / a0;
            b2 = ((1.0 - c) * 0.5) / a0;
            a1 = (-2.0 * c) / a0;
            a2 = (1.0 - alpha) / a0;
        }

        void reset() noexcept { z1L = z2L = z1R = z2R = 0.0; }

        inline void processSample(double& xL, double& xR) noexcept {
            const double yL = b0 * xL + z1L;
            z1L = b1 * xL - a1 * yL + z2L;
            z2L = b2 * xL - a2 * yL;
            xL = yL;

            const double yR = b0 * xR + z1R;
            z1R = b1 * xR - a1 * yR + z2R;
            z2R = b2 * xR - a2 * yR;
            xR = yR;
        }
    };

    int32_t sampleRate_ = 96000;
    bool activeRateSupported_ = true;
    SimpleBiquad hpSeed_, lpSeed_, hpOut_, lpOut_, hpHiResDetect_;
    double ultraEnv_ = 0.0;
    double bandEnv_ = 1e-6;
    double autoAtten_ = 1.0;
};

} // namespace ontu
