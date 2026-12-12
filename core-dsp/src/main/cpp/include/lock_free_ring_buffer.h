#pragma once

#include <algorithm>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

namespace ontu {

/**
 * Wait-free single-producer / single-consumer interleaved stereo float ring buffer.
 * Zero heap allocations after init(). Cache-line aligned to prevent false sharing
 * across Cortex-X4 and Cortex-A720 cores on Snapdragon 8s Gen 4.
 */
class LockFreeStereoRingBuffer {
public:
    LockFreeStereoRingBuffer() = default;

    void init(size_t requestedCapacityFrames) {
        size_t pow2 = 1024;
        while (pow2 < requestedCapacityFrames) {
            pow2 <<= 1;
        }
        capacityFrames_ = pow2;
        mask_ = pow2 - 1;
        buffer_.assign(pow2 * 2, 0.0f);
        reset();
    }

    void reset() noexcept {
        writeIndex_.store(0, std::memory_order_relaxed);
        readIndex_.store(0, std::memory_order_relaxed);
        underrunCount_.store(0, std::memory_order_relaxed);
        overrunCount_.store(0, std::memory_order_relaxed);
    }

    size_t capacityFrames() const noexcept { return capacityFrames_; }

    size_t availableToRead() const noexcept {
        const uint64_t w = writeIndex_.load(std::memory_order_acquire);
        const uint64_t r = readIndex_.load(std::memory_order_relaxed);
        return static_cast<size_t>(w - r);
    }

    size_t availableToWrite() const noexcept {
        const uint64_t w = writeIndex_.load(std::memory_order_relaxed);
        const uint64_t r = readIndex_.load(std::memory_order_acquire);
        return capacityFrames_ - static_cast<size_t>(w - r);
    }

    size_t write(const float* interleavedStereo, size_t numFrames) noexcept {
        if (capacityFrames_ == 0 || numFrames == 0) return 0;
        const uint64_t w = writeIndex_.load(std::memory_order_relaxed);
        const uint64_t r = readIndex_.load(std::memory_order_acquire);
        const size_t freeFrames = capacityFrames_ - static_cast<size_t>(w - r);
        const size_t toWrite = std::min(numFrames, freeFrames);
        if (toWrite < numFrames) {
            overrunCount_.fetch_add(1, std::memory_order_relaxed);
        }
        if (toWrite == 0) return 0;

        const size_t start = static_cast<size_t>(w & mask_);
        const size_t firstPart = std::min(toWrite, capacityFrames_ - start);
        const size_t secondPart = toWrite - firstPart;

        std::memcpy(&buffer_[start * 2], interleavedStereo, firstPart * 2 * sizeof(float));
        if (secondPart > 0) {
            std::memcpy(&buffer_[0], interleavedStereo + firstPart * 2, secondPart * 2 * sizeof(float));
        }

        writeIndex_.store(w + toWrite, std::memory_order_release);
        return toWrite;
    }

    size_t read(float* outInterleavedStereo, size_t numFrames) noexcept {
        if (capacityFrames_ == 0 || numFrames == 0) return 0;
        const uint64_t r = readIndex_.load(std::memory_order_relaxed);
        const uint64_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t availFrames = static_cast<size_t>(w - r);
        const size_t toRead = std::min(numFrames, availFrames);

        if (toRead > 0) {
            const size_t start = static_cast<size_t>(r & mask_);
            const size_t firstPart = std::min(toRead, capacityFrames_ - start);
            const size_t secondPart = toRead - firstPart;

            std::memcpy(outInterleavedStereo, &buffer_[start * 2], firstPart * 2 * sizeof(float));
            if (secondPart > 0) {
                std::memcpy(outInterleavedStereo + firstPart * 2, &buffer_[0], secondPart * 2 * sizeof(float));
            }
            readIndex_.store(r + toRead, std::memory_order_release);
        }

        if (toRead < numFrames) {
            std::memset(outInterleavedStereo + toRead * 2, 0, (numFrames - toRead) * 2 * sizeof(float));
            underrunCount_.fetch_add(1, std::memory_order_relaxed);
        }
        return toRead;
    }

    uint32_t underrunCount() const noexcept { return underrunCount_.load(std::memory_order_relaxed); }
    uint32_t overrunCount() const noexcept { return overrunCount_.load(std::memory_order_relaxed); }

private:
    size_t capacityFrames_ = 0;
    size_t mask_ = 0;
    std::vector<float> buffer_;

    alignas(64) std::atomic<uint64_t> writeIndex_{0};
    alignas(64) std::atomic<uint64_t> readIndex_{0};
    alignas(64) std::atomic<uint32_t> underrunCount_{0};
    alignas(64) std::atomic<uint32_t> overrunCount_{0};
};

} // namespace ontu
