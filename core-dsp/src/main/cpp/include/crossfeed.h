#pragma once

#include "radix2_fft.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace ontu {

/**
 * Optional Reference Natural Crossfeed (Bauer / Linkwitz ITD model).
 * Default OFF for strict headphone reference; when enabled, gently relieves
 * extreme hard-panned in-head localization without coloring tonal balance.
 */
class ReferenceCrossfeed {
public:
    void configure(int32_t sampleRate) {
        sampleRate_ = std::max(8000, sampleRate);
        // Natural interaural acoustic propagation delay (~220 microseconds)
        delaySamples_ = std::max<size_t>(1, static_cast<size_t>(std::llround(sampleRate_ * 0.00022)));
        delayBufL_.assign(delaySamples_, 0.0);
        delayBufR_.assign(delaySamples_, 0.0);
        delayPos_ = 0;

        // 1-pole head-shadow low-pass filter at 700 Hz
        const double x = std::exp(-kTwoPi * 700.0 / static_cast<double>(sampleRate_));
        lpA_ = 1.0 - x;
        lpB_ = x;
        reset();
    }

    void reset() noexcept {
        std::fill(delayBufL_.begin(), delayBufL_.end(), 0.0);
        std::fill(delayBufR_.begin(), delayBufR_.end(), 0.0);
        delayPos_ = 0;
        lpStateL_ = 0.0;
        lpStateR_ = 0.0;
    }

    void processInPlace(double* l, double* r, size_t frames, bool enabled, double amount) noexcept {
        if (!enabled || amount <= 1e-4) return;
        const double feed = std::clamp(amount, 0.0, 1.0) * 0.28; // Max -11 dB cross-feed for reference accuracy
        const double direct = 1.0 / (1.0 + feed);                 // Exact mono/DC loudness compensation

        for (size_t i = 0; i < frames; ++i) {
            const double inL = l[i];
            const double inR = r[i];

            const double delL = delayBufL_[delayPos_];
            const double delR = delayBufR_[delayPos_];
            delayBufL_[delayPos_] = inL;
            delayBufR_[delayPos_] = inR;
            delayPos_ = (delayPos_ + 1) % delaySamples_;

            lpStateL_ = lpA_ * delL + lpB_ * lpStateL_;
            lpStateR_ = lpA_ * delR + lpB_ * lpStateR_;

            l[i] = (inL + feed * lpStateR_) * direct;
            r[i] = (inR + feed * lpStateL_) * direct;
        }
    }

private:
    int32_t sampleRate_ = 96000;
    size_t delaySamples_ = 21;
    std::vector<double> delayBufL_;
    std::vector<double> delayBufR_;
    size_t delayPos_ = 0;
    double lpA_ = 0.05;
    double lpB_ = 0.95;
    double lpStateL_ = 0.0;
    double lpStateR_ = 0.0;
};

} // namespace ontu
