#pragma once

#include "dsp_thread_pool.h"
#include "dsp_types.h"
#include "radix2_fft.h"

#include <algorithm>
#include <cmath>
#include <complex>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

namespace ontu {

/**
 * 64-bit IEEE-754 double Transposed Direct Form II Biquad Parametric EQ cascade.
 * Zero coloration when all bands disabled or gain == 0.0 dB.
 */
class PrecisionPeqCascade {
public:
    void configure(int32_t sampleRate, const std::array<PeqBand, kMaxPeqBands>& bands) {
        sampleRate_ = std::max(8000, sampleRate);
        activeBands_ = 0;

        for (const auto& b : bands) {
            if (!b.enabled || std::abs(b.gainDb) < 1e-4) continue;
            if (activeBands_ >= kMaxPeqBands) break;

            const double fs = static_cast<double>(sampleRate_);
            const double fc = std::clamp(b.freqHz, 10.0, fs * 0.48);
            const double q = std::clamp(b.q, 0.1, 24.0);
            const double A = std::pow(10.0, b.gainDb / 40.0);
            const double w0 = kTwoPi * fc / fs;
            const double cosW0 = std::cos(w0);
            const double sinW0 = std::sin(w0);
            const double alpha = sinW0 / (2.0 * q);

            double b0 = 1.0, b1 = 0.0, b2 = 0.0, a0 = 1.0, a1 = 0.0, a2 = 0.0;
            if (b.type == PeqFilterType::Peaking) {
                b0 = 1.0 + alpha * A;
                b1 = -2.0 * cosW0;
                b2 = 1.0 - alpha * A;
                a0 = 1.0 + alpha / A;
                a1 = -2.0 * cosW0;
                a2 = 1.0 - alpha / A;
            } else if (b.type == PeqFilterType::LowShelf) {
                const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha);
                b1 = 2.0 * A * ((A - 1.0) - (A + 1.0) * cosW0);
                b2 = A * ((A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha);
                a0 = (A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha;
                a1 = -2.0 * ((A - 1.0) + (A + 1.0) * cosW0);
                a2 = (A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha;
            } else { // HighShelf
                const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha);
                b1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * cosW0);
                b2 = A * ((A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha);
                a0 = (A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha;
                a1 = 2.0 * ((A - 1.0) - (A + 1.0) * cosW0);
                a2 = (A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha;
            }

            const double invA0 = 1.0 / a0;
            auto& s = stages_[static_cast<size_t>(activeBands_)];
            s.b0 = b0 * invA0;
            s.b1 = b1 * invA0;
            s.b2 = b2 * invA0;
            s.a1 = a1 * invA0;
            s.a2 = a2 * invA0;
            ++activeBands_;
        }
    }

    void reset() noexcept {
        for (auto& s : stages_) {
            s.z1L = s.z2L = s.z1R = s.z2R = 0.0;
        }
    }

    int32_t activeBandCount() const noexcept { return activeBands_; }

    void processInPlace(double* l, double* r, size_t frames) noexcept {
        if (activeBands_ == 0) return;
        for (int32_t b = 0; b < activeBands_; ++b) {
            auto& s = stages_[static_cast<size_t>(b)];
            const double b0 = s.b0, b1 = s.b1, b2 = s.b2, a1 = s.a1, a2 = s.a2;
            double z1L = s.z1L, z2L = s.z2L;
            double z1R = s.z1R, z2R = s.z2R;

            for (size_t i = 0; i < frames; ++i) {
                const double xL = l[i];
                const double yL = b0 * xL + z1L;
                z1L = b1 * xL - a1 * yL + z2L;
                z2L = b2 * xL - a2 * yL;
                l[i] = yL;

                const double xR = r[i];
                const double yR = b0 * xR + z1R;
                z1R = b1 * xR - a1 * yR + z2R;
                z2R = b2 * xR - a2 * yR;
                r[i] = yR;
            }
            s.z1L = z1L;
            s.z2L = z2L;
            s.z1R = z1R;
            s.z2R = z2R;
        }
    }

private:
    struct BiquadStage {
        double b0 = 1.0, b1 = 0.0, b2 = 0.0, a1 = 0.0, a2 = 0.0;
        double z1L = 0.0, z2L = 0.0, z1R = 0.0, z2R = 0.0;
    };

    int32_t sampleRate_ = 96000;
    int32_t activeBands_ = 0;
    std::array<BiquadStage, kMaxPeqBands> stages_{};
};

/**
 * Multi-Threaded Uniform Partitioned Overlap-Save (UPOLS) FP64 FFT Convolver.
 * Supports up to 131,072 taps (1.36s @ 96kHz) for AutoEQ / Phase-Linear FIR / HRIR.
 * Partition multiplications are parallelized across Snapdragon 8s Gen 4's Cortex-A720 cores.
 */
class PartitionedFftConvolver {
public:
    PartitionedFftConvolver() = default;

    void configure(const std::vector<double>& irL,
                   const std::vector<double>& irR,
                   size_t blockSize = 512,
                   size_t maxTaps = kMaxFirTaps) {
        if (irL.empty()) {
            loaded_ = false;
            irLength_ = 0;
            return;
        }

        size_t bs = 128;
        while (bs < blockSize) bs <<= 1;
        blockSize_ = bs;
        fftSize_ = bs * 2;
        fft_.init(fftSize_);

        const size_t clampedLen = std::min(irL.size(), maxTaps);
        irLength_ = clampedLen;
        numPartitions_ = (clampedLen + blockSize_ - 1) / blockSize_;

        // Precompute FFT of each IR partition
        irSpectraL_.assign(numPartitions_ * fftSize_, {0.0, 0.0});
        irSpectraR_.assign(numPartitions_ * fftSize_, {0.0, 0.0});

        std::vector<std::complex<double>> temp(fftSize_);
        for (size_t p = 0; p < numPartitions_; ++p) {
            std::fill(temp.begin(), temp.end(), std::complex<double>{0.0, 0.0});
            const size_t offset = p * blockSize_;
            const size_t len = std::min(blockSize_, clampedLen - offset);
            for (size_t i = 0; i < len; ++i) {
                temp[i] = {irL[offset + i], 0.0};
            }
            fft_.forward(temp.data());
            std::memcpy(&irSpectraL_[p * fftSize_], temp.data(), fftSize_ * sizeof(std::complex<double>));

            std::fill(temp.begin(), temp.end(), std::complex<double>{0.0, 0.0});
            const auto& srcR = (irR.size() >= clampedLen) ? irR : irL;
            for (size_t i = 0; i < len; ++i) {
                temp[i] = {srcR[offset + i], 0.0};
            }
            fft_.forward(temp.data());
            std::memcpy(&irSpectraR_[p * fftSize_], temp.data(), fftSize_ * sizeof(std::complex<double>));
        }

        // Preallocate all runtime buffers (zero allocations during process())
        fdlL_.assign(numPartitions_ * fftSize_, {0.0, 0.0});
        fdlR_.assign(numPartitions_ * fftSize_, {0.0, 0.0});
        overlapInL_.assign(fftSize_, 0.0);
        overlapInR_.assign(fftSize_, 0.0);
        fftBufL_.assign(fftSize_, {0.0, 0.0});
        fftBufR_.assign(fftSize_, {0.0, 0.0});
        accumL_.assign(fftSize_, {0.0, 0.0});
        accumR_.assign(fftSize_, {0.0, 0.0});
        inAccumL_.assign(blockSize_, 0.0);
        inAccumR_.assign(blockSize_, 0.0);
        outReadyL_.assign(blockSize_, 0.0);
        outReadyR_.assign(blockSize_, 0.0);

        // Per-thread partial accumulators for lock-free parallel partition accumulation (max 8 threads)
        threadAccumL_.assign(8 * fftSize_, {0.0, 0.0});
        threadAccumR_.assign(8 * fftSize_, {0.0, 0.0});

        loaded_ = true;
        reset();
    }

    void reset() noexcept {
        std::fill(fdlL_.begin(), fdlL_.end(), std::complex<double>{0.0, 0.0});
        std::fill(fdlR_.begin(), fdlR_.end(), std::complex<double>{0.0, 0.0});
        std::fill(overlapInL_.begin(), overlapInL_.end(), 0.0);
        std::fill(overlapInR_.begin(), overlapInR_.end(), 0.0);
        std::fill(inAccumL_.begin(), inAccumL_.end(), 0.0);
        std::fill(inAccumR_.begin(), inAccumR_.end(), 0.0);
        std::fill(outReadyL_.begin(), outReadyL_.end(), 0.0);
        std::fill(outReadyR_.begin(), outReadyR_.end(), 0.0);
        fdlHead_ = 0;
        blockFill_ = 0;
    }

    bool isLoaded() const noexcept { return loaded_; }
    size_t tapCount() const noexcept { return irLength_; }
    size_t blockSize() const noexcept { return blockSize_; }

    double latencyMs(int32_t sampleRate) const noexcept {
        if (!loaded_ || sampleRate <= 0) return 0.0;
        return (static_cast<double>(blockSize_) / static_cast<double>(sampleRate)) * 1000.0;
    }

    void processInPlace(double* l,
                        double* r,
                        size_t frames,
                        DspThreadPool* pool = nullptr,
                        int32_t activeWorkers = 0) noexcept {
        if (!loaded_ || frames == 0) return;

        size_t pos = 0;
        while (pos < frames) {
            const size_t space = blockSize_ - blockFill_;
            const size_t copy = std::min(space, frames - pos);

            for (size_t i = 0; i < copy; ++i) {
                inAccumL_[blockFill_ + i] = l[pos + i];
                inAccumR_[blockFill_ + i] = r[pos + i];
                // Emit previously computed block sample (constant blockSize_ latency)
                l[pos + i] = outReadyL_[blockFill_ + i];
                r[pos + i] = outReadyR_[blockFill_ + i];
            }

            blockFill_ += copy;
            pos += copy;

            if (blockFill_ == blockSize_) {
                processBlock(pool, activeWorkers);
                blockFill_ = 0;
            }
        }
    }

private:
    struct ParallelCtx {
        PartitionedFftConvolver* self;
        size_t fdlHead;
    };

    static void parallelPartitionTask(void* rawCtx, int32_t startP, int32_t endP) noexcept {
        auto* ctx = static_cast<ParallelCtx*>(rawCtx);
        auto* self = ctx->self;
        const size_t N = self->fftSize_;
        const size_t P = self->numPartitions_;

        // Pick a disjoint slot by partition slice index (at most 8 slices)
        // Compute direct frequency bin slices instead so zero reduction needed!
        // Note: here [startP, endP) represents frequency bin indices [0, fftSize_)!
        for (int32_t k = startP; k < endP; ++k) {
            std::complex<double> sumL{0.0, 0.0};
            std::complex<double> sumR{0.0, 0.0};
            const size_t ku = static_cast<size_t>(k);
            for (size_t p = 0; p < P; ++p) {
                const size_t fdlIdx = (ctx->fdlHead + P - p) % P;
                sumL += self->fdlL_[fdlIdx * N + ku] * self->irSpectraL_[p * N + ku];
                sumR += self->fdlR_[fdlIdx * N + ku] * self->irSpectraR_[p * N + ku];
            }
            self->accumL_[ku] = sumL;
            self->accumR_[ku] = sumR;
        }
    }

    void processBlock(DspThreadPool* pool, int32_t activeWorkers) noexcept {
        const size_t B = blockSize_;
        const size_t N = fftSize_;

        // Overlap-Save: shift previous block to first half, copy new block into second half
        std::memmove(overlapInL_.data(), overlapInL_.data() + B, B * sizeof(double));
        std::memcpy(overlapInL_.data() + B, inAccumL_.data(), B * sizeof(double));
        std::memmove(overlapInR_.data(), overlapInR_.data() + B, B * sizeof(double));
        std::memcpy(overlapInR_.data() + B, inAccumR_.data(), B * sizeof(double));

        for (size_t i = 0; i < N; ++i) {
            fftBufL_[i] = {overlapInL_[i], 0.0};
            fftBufR_[i] = {overlapInR_[i], 0.0};
        }

        fft_.forward(fftBufL_.data());
        fft_.forward(fftBufR_.data());

        // Advance FDL head and store latest input spectrum
        fdlHead_ = (fdlHead_ + 1) % numPartitions_;
        std::memcpy(&fdlL_[fdlHead_ * N], fftBufL_.data(), N * sizeof(std::complex<double>));
        std::memcpy(&fdlR_[fdlHead_ * N], fftBufR_.data(), N * sizeof(std::complex<double>));

        // Frequency-domain partition MAC (parallelized across bins with zero reduction overhead!)
        if (pool && activeWorkers > 0 && numPartitions_ >= 4) {
            ParallelCtx ctx{this, fdlHead_};
            pool->parallelFor(static_cast<int32_t>(N), activeWorkers, &parallelPartitionTask, &ctx);
        } else {
            std::fill(accumL_.begin(), accumL_.end(), std::complex<double>{0.0, 0.0});
            std::fill(accumR_.begin(), accumR_.end(), std::complex<double>{0.0, 0.0});
            for (size_t p = 0; p < numPartitions_; ++p) {
                const size_t fdlIdx = (fdlHead_ + numPartitions_ - p) % numPartitions_;
                const auto* xL = &fdlL_[fdlIdx * N];
                const auto* xR = &fdlR_[fdlIdx * N];
                const auto* hL = &irSpectraL_[p * N];
                const auto* hR = &irSpectraR_[p * N];
                for (size_t k = 0; k < N; ++k) {
                    accumL_[k] += xL[k] * hL[k];
                    accumR_[k] += xR[k] * hR[k];
                }
            }
        }

        fft_.inverse(accumL_.data());
        fft_.inverse(accumR_.data());

        // Valid linear convolution output is the second half [B .. 2B-1]
        for (size_t i = 0; i < B; ++i) {
            outReadyL_[i] = accumL_[B + i].real();
            outReadyR_[i] = accumR_[B + i].real();
        }
    }

    bool loaded_ = false;
    size_t irLength_ = 0;
    size_t blockSize_ = 512;
    size_t fftSize_ = 1024;
    size_t numPartitions_ = 0;
    size_t fdlHead_ = 0;
    size_t blockFill_ = 0;

    Radix2Fft fft_;
    std::vector<std::complex<double>> irSpectraL_;
    std::vector<std::complex<double>> irSpectraR_;
    std::vector<std::complex<double>> fdlL_;
    std::vector<std::complex<double>> fdlR_;
    std::vector<double> overlapInL_;
    std::vector<double> overlapInR_;
    std::vector<std::complex<double>> fftBufL_;
    std::vector<std::complex<double>> fftBufR_;
    std::vector<std::complex<double>> accumL_;
    std::vector<std::complex<double>> accumR_;
    std::vector<std::complex<double>> threadAccumL_;
    std::vector<std::complex<double>> threadAccumR_;
    std::vector<double> inAccumL_;
    std::vector<double> inAccumR_;
    std::vector<double> outReadyL_;
    std::vector<double> outReadyR_;
};

} // namespace ontu
