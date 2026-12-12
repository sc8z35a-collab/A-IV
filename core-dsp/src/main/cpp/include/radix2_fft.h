#pragma once

#include <cmath>
#include <complex>
#include <cstddef>
#include <vector>

namespace ontu {

constexpr double kPi = 3.141592653589793238462643383279502884;
constexpr double kTwoPi = 2.0 * kPi;

/**
 * High-precision IEEE-754 double (FP64) Radix-2 iterative Cooley-Tukey FFT.
 * Precomputes bit-reversal permutation and twiddle factors for zero runtime allocations.
 */
class Radix2Fft {
public:
    Radix2Fft() = default;

    explicit Radix2Fft(size_t size) { init(size); }

    void init(size_t size) {
        size_t pow2 = 2;
        while (pow2 < size) pow2 <<= 1;
        n_ = pow2;
        log2n_ = 0;
        for (size_t tmp = n_; tmp > 1; tmp >>= 1) ++log2n_;

        bitRev_.resize(n_);
        for (size_t i = 0; i < n_; ++i) {
            size_t rev = 0;
            size_t x = i;
            for (size_t b = 0; b < log2n_; ++b) {
                rev = (rev << 1) | (x & 1u);
                x >>= 1;
            }
            bitRev_[i] = rev;
        }

        twiddlesFwd_.resize(n_ / 2);
        twiddlesInv_.resize(n_ / 2);
        for (size_t k = 0; k < n_ / 2; ++k) {
            const double angle = -kTwoPi * static_cast<double>(k) / static_cast<double>(n_);
            const double c = std::cos(angle);
            const double s = std::sin(angle);
            twiddlesFwd_[k] = {c, s};
            twiddlesInv_[k] = {c, -s};
        }
    }

    size_t size() const noexcept { return n_; }

    void forward(std::complex<double>* data) const noexcept {
        transform(data, twiddlesFwd_.data(), false);
    }

    void inverse(std::complex<double>* data) const noexcept {
        transform(data, twiddlesInv_.data(), true);
    }

    /**
     * Converts a linear-phase FIR impulse response into an exact minimum-phase FIR
     * via the real cepstrum / analytic Hilbert transform in FP64.
     * Eliminates pre-ringing while preserving the exact magnitude response.
     */
    static std::vector<double> toMinimumPhase(const std::vector<double>& linearFir) {
        if (linearFir.empty()) return {};
        const size_t taps = linearFir.size();
        // Zero-pad generously (at least 8x taps) to prevent cepstral time-aliasing
        size_t fftSize = 1024;
        while (fftSize < taps * 8) fftSize <<= 1;

        Radix2Fft fft(fftSize);
        std::vector<std::complex<double>> spec(fftSize, {0.0, 0.0});
        for (size_t i = 0; i < taps; ++i) {
            spec[i] = {linearFir[i], 0.0};
        }
        fft.forward(spec.data());

        // Compute log magnitude with -240 dB floor for numerical stability
        constexpr double kFloor = 1e-12;
        for (size_t k = 0; k < fftSize; ++k) {
            const double mag = std::max(std::abs(spec[k]), kFloor);
            spec[k] = {std::log(mag), 0.0};
        }

        // Inverse FFT -> real cepstrum
        fft.inverse(spec.data());

        // Fold cepstrum causally: keep DC & Nyquist, double positive quefrencies, zero negative
        spec[0] = {spec[0].real(), 0.0};
        for (size_t n = 1; n < fftSize / 2; ++n) {
            spec[n] = {2.0 * spec[n].real(), 0.0};
        }
        spec[fftSize / 2] = {spec[fftSize / 2].real(), 0.0};
        for (size_t n = fftSize / 2 + 1; n < fftSize; ++n) {
            spec[n] = {0.0, 0.0};
        }

        // Forward FFT -> analytic log spectrum, exponentiate -> minimum-phase spectrum
        fft.forward(spec.data());
        for (size_t k = 0; k < fftSize; ++k) {
            spec[k] = std::exp(spec[k]);
        }

        // Inverse FFT -> minimum-phase impulse response
        fft.inverse(spec.data());

        std::vector<double> minPhase(taps);
        for (size_t i = 0; i < taps; ++i) {
            minPhase[i] = spec[i].real();
        }
        return minPhase;
    }

private:
    void transform(std::complex<double>* data,
                   const std::complex<double>* twiddles,
                   bool scaleInverse) const noexcept {
        for (size_t i = 0; i < n_; ++i) {
            const size_t j = bitRev_[i];
            if (i < j) {
                std::swap(data[i], data[j]);
            }
        }

        for (size_t len = 2; len <= n_; len <<= 1) {
            const size_t half = len >> 1;
            const size_t step = n_ / len;
            for (size_t i = 0; i < n_; i += len) {
                for (size_t j = 0; j < half; ++j) {
                    const std::complex<double> w = twiddles[j * step];
                    const std::complex<double> u = data[i + j];
                    const std::complex<double> v = data[i + j + half] * w;
                    data[i + j] = u + v;
                    data[i + j + half] = u - v;
                }
            }
        }

        if (scaleInverse) {
            const double invN = 1.0 / static_cast<double>(n_);
            for (size_t i = 0; i < n_; ++i) {
                data[i] *= invN;
            }
        }
    }

    size_t n_ = 0;
    size_t log2n_ = 0;
    std::vector<size_t> bitRev_;
    std::vector<std::complex<double>> twiddlesFwd_;
    std::vector<std::complex<double>> twiddlesInv_;
};

} // namespace ontu
