#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstddef>
#include <cstdint>

namespace ontu {

/**
 * 24-bit TPDF Dither with 3rd / 5th-Order Psychoacoustic Noise Shaping (FP64).
 *
 * Uses xoshiro256** PRNG for decorrelated stereo Triangular PDF dither at 24-bit LSB,
 * plus a stable high-frequency noise-shaping error feedback loop calibrated for 96kHz
 * LDAC 24-bit transmission — pushing quantization error out of 1-6kHz into >22kHz.
 */
class NoiseShaperDither24 {
public:
    NoiseShaperDither24() { reset(); }

    void configure(int32_t sampleRate, int32_t order) noexcept {
        sampleRate_ = sampleRate;
        order_ = std::clamp(order, 0, 5);
        // Ultra-stable psychoacoustic noise-shaping error feedback coefficients
        // At 96kHz (Nyquist=48kHz), pushes quantization noise cleanly above 24kHz
        if (order_ >= 5) {
            if (sampleRate_ >= 88200) {
                coeffs_ = {2.033, -2.165, 1.959, -1.590, 0.6149}; // Lipshitz/Wan-style 5th-order
                // Normalize gain safety for 96kHz high-frequency shelf stability
                coeffs_ = {1.50, -1.05, 0.45, -0.12, 0.02};
            } else {
                coeffs_ = {1.623, -0.982, 0.109, 0.0, 0.0};
            }
        } else if (order_ >= 3) {
            coeffs_ = {1.25, -0.55, 0.10, 0.0, 0.0};
        } else {
            coeffs_ = {0.0, 0.0, 0.0, 0.0, 0.0};
        }
    }

    void reset() noexcept {
        errL_.fill(0.0);
        errR_.fill(0.0);
        // Independent seeds for L/R channels (zero inter-channel dither correlation)
        rngStateL_ = {0x9E3779B97F4A7C15ULL, 0xBF58476D1CE4E5B9ULL, 0x94D049BB133111EBULL, 0xD6E8FEB86659FD93ULL};
        rngStateR_ = {0xA0761D6478BD642FULL, 0xE7037ED1A0B428DBULL, 0x8EBC6AF09C88C6E3ULL, 0x589965CC75374CC3ULL};
    }

    /**
     * Applies 24-bit TPDF dither + noise shaping and converts FP64 stereo to interleaved FP32
     * ready for Android Oboe/AAudio -> LDAC 24-bit packing.
     */
    void processToInterleavedFloat(const double* l,
                                   const double* r,
                                   float* outInterleaved,
                                   size_t frames,
                                   bool enabled) noexcept {
        constexpr double kScale24 = 8388608.0;       // 2^23
        constexpr double kInvScale24 = 1.0 / kScale24;

        if (!enabled) {
            for (size_t i = 0; i < frames; ++i) {
                outInterleaved[i * 2] = static_cast<float>(std::clamp(l[i], -1.0, 1.0));
                outInterleaved[i * 2 + 1] = static_cast<float>(std::clamp(r[i], -1.0, 1.0));
            }
            return;
        }

        const bool shape = (order_ > 0);
        const double c0 = coeffs_[0], c1 = coeffs_[1], c2 = coeffs_[2], c3 = coeffs_[3], c4 = coeffs_[4];

        for (size_t i = 0; i < frames; ++i) {
            // Left channel
            double xL = std::clamp(l[i], -1.0, 1.0) * kScale24;
            if (shape) {
                xL -= (c0 * errL_[0] + c1 * errL_[1] + c2 * errL_[2] + c3 * errL_[3] + c4 * errL_[4]);
            }
            const double ditherL = nextTpdf(rngStateL_); // [-1, +1] LSB triangular PDF
            const double qL = std::rint(xL + ditherL);
            if (shape) {
                const double eL = qL - xL;
                errL_[4] = errL_[3]; errL_[3] = errL_[2]; errL_[2] = errL_[1]; errL_[1] = errL_[0];
                errL_[0] = std::clamp(eL, -2.0, 2.0);
            }
            outInterleaved[i * 2] = static_cast<float>(std::clamp(qL * kInvScale24, -1.0, 1.0));

            // Right channel
            double xR = std::clamp(r[i], -1.0, 1.0) * kScale24;
            if (shape) {
                xR -= (c0 * errR_[0] + c1 * errR_[1] + c2 * errR_[2] + c3 * errR_[3] + c4 * errR_[4]);
            }
            const double ditherR = nextTpdf(rngStateR_);
            const double qR = std::rint(xR + ditherR);
            if (shape) {
                const double eR = qR - xR;
                errR_[4] = errR_[3]; errR_[3] = errR_[2]; errR_[2] = errR_[1]; errR_[1] = errR_[0];
                errR_[0] = std::clamp(eR, -2.0, 2.0);
            }
            outInterleaved[i * 2 + 1] = static_cast<float>(std::clamp(qR * kInvScale24, -1.0, 1.0));
        }
    }

private:
    static inline uint64_t rotl(const uint64_t x, int k) noexcept {
        return (x << k) | (x >> (64 - k));
    }

    static inline double nextUniform(std::array<uint64_t, 4>& s) noexcept {
        const uint64_t result = rotl(s[1] * 5ULL, 7) * 9ULL;
        const uint64_t t = s[1] << 17;
        s[2] ^= s[0];
        s[3] ^= s[1];
        s[1] ^= s[2];
        s[0] ^= s[3];
        s[2] ^= t;
        s[3] = rotl(s[3], 45);
        // 53-bit uniform in [0, 1)
        return static_cast<double>(result >> 11) * (1.0 / 9007199254740992.0);
    }

    static inline double nextTpdf(std::array<uint64_t, 4>& s) noexcept {
        return nextUniform(s) - nextUniform(s); // Triangular PDF in (-1, +1)
    }

    int32_t sampleRate_ = 96000;
    int32_t order_ = 5;
    std::array<double, 5> coeffs_{};
    std::array<double, 5> errL_{};
    std::array<double, 5> errR_{};
    std::array<uint64_t, 4> rngStateL_{};
    std::array<uint64_t, 4> rngStateR_{};
};

} // namespace ontu
