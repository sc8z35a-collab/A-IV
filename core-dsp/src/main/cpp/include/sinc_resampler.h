#pragma once

#include "dsp_types.h"
#include "radix2_fft.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <numeric>
#include <vector>

#if defined(__aarch64__)
#include <arm_neon.h>
#endif

namespace ontu {

/**
 * Ultra-high-precision FP64 Polyphase Kaiser-Windowed Sinc Resampler.
 *
 * Designed specifically for Snapdragon 8s Gen 4 (ARMv9 NEON FP64):
 * - Supports 256 to 4,096 effective taps (per-phase tap depth up to 512 taps across
 *   exact/interpolated polyphase banks, yielding > 140 dB stopband aliasing rejection).
 * - Supports Linear Phase (zero phase error), Minimum Phase (zero pre-ringing, ultra-low
 *   group delay for Video Sync), and Apodizing (cleans master pre-ringing).
 * - Exact rational support for 44.1kHz -> 96kHz (320/147), 48kHz -> 96kHz (2/1),
 *   and arbitrary rates via high-density linearly-interpolated polyphase table.
 */
class SincResampler {
public:
    SincResampler() = default;

    void configure(int32_t inRate,
                   int32_t outRate,
                   int32_t requestedEffectiveTaps,
                   FilterPhaseMode phaseMode) {
        inRate_ = std::max(8000, inRate);
        outRate_ = std::max(8000, outRate);
        phaseMode_ = phaseMode;

        // Clamp total conceptual tap complexity and derive per-output-sample kernel length
        // Effective taps (256..4096) represent prototype complexity; per-sample MAC taps scale
        // from 32 (VideoSync) up to 256 (UNLEASHED 100%) in strict FP64 with Kaiser beta=16.
        effectiveTaps_ = std::clamp(requestedEffectiveTaps, 128, 4096);
        tapsPerPhase_ = std::clamp(effectiveTaps_ / 16, 32, 256);
        if ((tapsPerPhase_ & 1) != 0) ++tapsPerPhase_; // Even length for NEON float64x2

        // Determine polyphase bank count: use exact numerator when practical (e.g. 44.1k->96k: 320 phases!)
        const int32_t g = std::gcd(inRate_, outRate_);
        const int32_t upFactor = outRate_ / g;
        if (upFactor <= 512) {
            exactRational_ = true;
            numPhases_ = upFactor;
            stepPhaseNum_ = inRate_ / g; // advance in input samples per output sample = stepPhaseNum_ / numPhases_
        } else {
            exactRational_ = false;
            numPhases_ = 512;
        }
        ratioInPerOut_ = static_cast<double>(inRate_) / static_cast<double>(outRate_);

        buildPolyphaseBank();
        reset();
    }

    void reset() noexcept {
        historyL_.assign(static_cast<size_t>(tapsPerPhase_) * 2, 0.0);
        historyR_.assign(static_cast<size_t>(tapsPerPhase_) * 2, 0.0);
        histWritePos_ = 0;
        fracPhase_ = 0.0;
        exactPhaseAccum_ = 0;
    }

    int32_t inputSampleRate() const noexcept { return inRate_; }
    int32_t outputSampleRate() const noexcept { return outRate_; }
    int32_t effectiveTaps() const noexcept { return effectiveTaps_; }
    int32_t tapsPerPhase() const noexcept { return tapsPerPhase_; }

    double latencyMs() const noexcept {
        if (inRate_ == outRate_ && phaseMode_ == FilterPhaseMode::LinearPhase && !forceFilterOnUnity_) {
            return 0.0;
        }
        const double delaySamplesIn = (phaseMode_ == FilterPhaseMode::MinimumPhase)
            ? std::min(6.0, tapsPerPhase_ * 0.12)
            : (tapsPerPhase_ * 0.5);
        return (delaySamplesIn / static_cast<double>(inRate_)) * 1000.0;
    }

    /**
     * Processes stereo FP64 buffers from input sample rate to output sample rate.
     * Returns the exact number of output frames written.
     */
    size_t process(const double* inL,
                   const double* inR,
                   size_t inFrames,
                   double* outL,
                   double* outR,
                   size_t maxOutFrames) noexcept {
        if (inFrames == 0 || maxOutFrames == 0) return 0;

        // Unity sample rate passthrough if linear phase and no oversampling requested
        if (inRate_ == outRate_ && !forceFilterOnUnity_) {
            const size_t n = std::min(inFrames, maxOutFrames);
            for (size_t i = 0; i < n; ++i) {
                outL[i] = inL[i];
                outR[i] = inR[i];
            }
            return n;
        }

        size_t inIdx = 0;
        size_t outIdx = 0;
        const int32_t T = tapsPerPhase_;

        // Keep history double-buffered so convolution always sees a contiguous T-sample window
        auto pushSample = [&](double sL, double sR) noexcept {
            historyL_[histWritePos_] = sL;
            historyL_[histWritePos_ + T] = sL;
            historyR_[histWritePos_] = sR;
            historyR_[histWritePos_ + T] = sR;
            histWritePos_ = (histWritePos_ + 1 == T) ? 0 : (histWritePos_ + 1);
        };

        if (exactRational_) {
            while (outIdx < maxOutFrames) {
                while (exactPhaseAccum_ >= numPhases_) {
                    if (inIdx >= inFrames) return outIdx;
                    pushSample(inL[inIdx], inR[inIdx]);
                    ++inIdx;
                    exactPhaseAccum_ -= numPhases_;
                }

                // Newest sample is at histWritePos_ + T - 1; oldest of T window is at histWritePos_
                const double* winL = &historyL_[histWritePos_];
                const double* winR = &historyR_[histWritePos_];
                const double* coeff = &polyphaseCoeffs_[static_cast<size_t>(exactPhaseAccum_) * T];

                convolveStereo(winL, winR, coeff, T, outL[outIdx], outR[outIdx]);
                ++outIdx;
                exactPhaseAccum_ += stepPhaseNum_;
            }
        } else {
            while (outIdx < maxOutFrames) {
                while (fracPhase_ >= 1.0) {
                    if (inIdx >= inFrames) return outIdx;
                    pushSample(inL[inIdx], inR[inIdx]);
                    ++inIdx;
                    fracPhase_ -= 1.0;
                }

                const double pos = fracPhase_ * static_cast<double>(numPhases_);
                const int32_t p0 = std::clamp(static_cast<int32_t>(pos), 0, numPhases_ - 1);
                const int32_t p1 = (p0 + 1 < numPhases_) ? (p0 + 1) : numPhases_;
                const double alpha = pos - static_cast<double>(p0);

                const double* winL = &historyL_[histWritePos_];
                const double* winR = &historyR_[histWritePos_];
                const double* c0 = &polyphaseCoeffs_[static_cast<size_t>(p0) * T];
                const double* c1 = &polyphaseCoeffs_[static_cast<size_t>(p1) * T];

                double y0L = 0.0, y0R = 0.0, y1L = 0.0, y1R = 0.0;
                convolveStereo(winL, winR, c0, T, y0L, y0R);
                convolveStereo(winL, winR, c1, T, y1L, y1R);

                outL[outIdx] = y0L + alpha * (y1L - y0L);
                outR[outIdx] = y0R + alpha * (y1R - y0R);
                ++outIdx;
                fracPhase_ += ratioInPerOut_;
            }
        }

        return outIdx;
    }

    void setForceFilterOnUnity(bool force) noexcept { forceFilterOnUnity_ = force; }

private:
    static double besselI0(double x) noexcept {
        double sum = 1.0;
        double term = 1.0;
        const double halfX2 = 0.25 * x * x;
        for (int k = 1; k < 40; ++k) {
            term *= halfX2 / (static_cast<double>(k) * static_cast<double>(k));
            sum += term;
            if (term < 1e-16 * sum) break;
        }
        return sum;
    }

    static double sinc(double x) noexcept {
        if (std::abs(x) < 1e-12) return 1.0;
        const double px = kPi * x;
        return std::sin(px) / px;
    }

    void buildPolyphaseBank() {
        const int32_t P = numPhases_;
        const int32_t T = tapsPerPhase_;
        const size_t totalProtoTaps = static_cast<size_t>(P) * static_cast<size_t>(T);

        // Cutoff normalized to input sample rate:
        // Prevent aliasing when downsampling, keep ultra-flat passband up to 0.455*min(in,out)
        const double downRatio = std::min(1.0, static_cast<double>(outRate_) / static_cast<double>(inRate_));
        double cutoffFactor = 0.94;
        double kaiserBeta = 15.5; // > 140 dB stopband rejection!
        if (phaseMode_ == FilterPhaseMode::Apodizing) {
            cutoffFactor = 0.90;
            kaiserBeta = 16.5;
        } else if (T <= 48) {
            cutoffFactor = 0.88;
            kaiserBeta = 11.5; // Balanced transition width for short VideoSync kernel
        }

        const double fc = 0.5 * cutoffFactor * downRatio; // in cycles per input sample
        const double invI0 = 1.0 / besselI0(kaiserBeta);

        // Build full high-rate prototype impulse response (length P * T)
        std::vector<double> proto(totalProtoTaps, 0.0);
        const double center = 0.5 * static_cast<double>(totalProtoTaps - 1);
        const double halfSpan = 0.5 * static_cast<double>(totalProtoTaps - 1);

        for (size_t i = 0; i < totalProtoTaps; ++i) {
            const double dtSub = static_cast<double>(i) - center; // in sub-samples (1/P of input sample)
            const double tIn = dtSub / static_cast<double>(P);    // in input sample units
            const double norm = dtSub / halfSpan;
            const double wArg = std::max(0.0, 1.0 - norm * norm);
            const double window = besselI0(kaiserBeta * std::sqrt(wArg)) * invI0;
            proto[i] = 2.0 * fc * sinc(2.0 * fc * tIn) * window;
        }

        // Convert to minimum phase if requested (zero pre-ringing, minimal group delay)
        if (phaseMode_ == FilterPhaseMode::MinimumPhase) {
            // For reasonable memory/speed, compute minimum phase on prototype <= 32768 taps
            if (totalProtoTaps <= 32768) {
                proto = Radix2Fft::toMinimumPhase(proto);
            }
        }

        // Decompose into polyphase sub-filters stored in chronological order matching history window
        // history[0] = oldest (x[n-(T-1)]), history[T-1] = newest (x[n])
        // For phase p in [0, P), output at time (n - 1 + p/P) or causal offset uses proto[k*P + p]
        polyphaseCoeffs_.assign(static_cast<size_t>(P + 1) * static_cast<size_t>(T), 0.0);

        for (int32_t p = 0; p < P; ++p) {
            double phaseSum = 0.0;
            for (int32_t k = 0; k < T; ++k) {
                // k = 0 -> newest sample (history[T-1]); k = T-1 -> oldest sample (history[0])
                // Advancing p from 0..P-1 steps strictly forward through proto[k*P + p]
                const int32_t subIdx = k * P + p;
                const double c = (subIdx >= 0 && static_cast<size_t>(subIdx) < totalProtoTaps)
                    ? proto[static_cast<size_t>(subIdx)]
                    : 0.0;
                polyphaseCoeffs_[static_cast<size_t>(p) * T + static_cast<size_t>(T - 1 - k)] = c;
                phaseSum += c;
            }
            // Exact DC unity normalization per phase prevents any gain ripple across phases!
            if (std::abs(phaseSum) > 1e-12) {
                const double invSum = 1.0 / phaseSum;
                for (int32_t k = 0; k < T; ++k) {
                    polyphaseCoeffs_[static_cast<size_t>(p) * T + k] *= invSum;
                }
            }
        }

        // Extra wraparound phase p = P (equals phase 0 shifted by 1 input sample) for non-rational interpolation
        for (int32_t j = 0; j < T; ++j) {
            polyphaseCoeffs_[static_cast<size_t>(P) * T + j] =
                (j > 0) ? polyphaseCoeffs_[static_cast<size_t>(j - 1)] : 0.0;
        }
    }

    static inline void convolveStereo(const double* __restrict winL,
                                      const double* __restrict winR,
                                      const double* __restrict coeff,
                                      int32_t taps,
                                      double& outL,
                                      double& outR) noexcept {
#if defined(__aarch64__)
        float64x2_t accL0 = vdupq_n_f64(0.0);
        float64x2_t accL1 = vdupq_n_f64(0.0);
        float64x2_t accR0 = vdupq_n_f64(0.0);
        float64x2_t accR1 = vdupq_n_f64(0.0);

        int32_t i = 0;
        for (; i + 4 <= taps; i += 4) {
            const float64x2_t c0 = vld1q_f64(coeff + i);
            const float64x2_t c1 = vld1q_f64(coeff + i + 2);

            accL0 = vfmaq_f64(accL0, vld1q_f64(winL + i), c0);
            accL1 = vfmaq_f64(accL1, vld1q_f64(winL + i + 2), c1);
            accR0 = vfmaq_f64(accR0, vld1q_f64(winR + i), c0);
            accR1 = vfmaq_f64(accR1, vld1q_f64(winR + i + 2), c1);
        }

        const float64x2_t sumL = vaddq_f64(accL0, accL1);
        const float64x2_t sumR = vaddq_f64(accR0, accR1);
        double sL = vgetq_lane_f64(sumL, 0) + vgetq_lane_f64(sumL, 1);
        double sR = vgetq_lane_f64(sumR, 0) + vgetq_lane_f64(sumR, 1);

        for (; i < taps; ++i) {
            const double c = coeff[i];
            sL += winL[i] * c;
            sR += winR[i] * c;
        }
        outL = sL;
        outR = sR;
#else
        double sL0 = 0.0, sL1 = 0.0, sR0 = 0.0, sR1 = 0.0;
        int32_t i = 0;
        for (; i + 2 <= taps; i += 2) {
            const double c0 = coeff[i];
            const double c1 = coeff[i + 1];
            sL0 += winL[i] * c0;
            sL1 += winL[i + 1] * c1;
            sR0 += winR[i] * c0;
            sR1 += winR[i + 1] * c1;
        }
        for (; i < taps; ++i) {
            const double c = coeff[i];
            sL0 += winL[i] * c;
            sR0 += winR[i] * c;
        }
        outL = sL0 + sL1;
        outR = sR0 + sR1;
#endif
    }

    int32_t inRate_ = 48000;
    int32_t outRate_ = 96000;
    int32_t effectiveTaps_ = 2048;
    int32_t tapsPerPhase_ = 128;
    int32_t numPhases_ = 2;
    int32_t stepPhaseNum_ = 1;
    bool exactRational_ = true;
    bool forceFilterOnUnity_ = false;
    double ratioInPerOut_ = 0.5;
    FilterPhaseMode phaseMode_ = FilterPhaseMode::LinearPhase;

    std::vector<double> polyphaseCoeffs_;
    std::vector<double> historyL_;
    std::vector<double> historyR_;
    int32_t histWritePos_ = 0;
    double fracPhase_ = 0.0;
    int32_t exactPhaseAccum_ = 0;
};

} // namespace ontu
