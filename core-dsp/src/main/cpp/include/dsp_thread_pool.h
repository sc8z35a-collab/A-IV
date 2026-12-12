#pragma once

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <functional>
#include <mutex>
#include <thread>
#include <vector>

#if defined(__linux__) || defined(__ANDROID__)
#include <sys/syscall.h>
#include <unistd.h>
#endif

namespace ontu {

/**
 * Real-time persistent worker thread pool for parallel L/R and Partitioned FFT DSP.
 * Designed for Snapdragon 8s Gen 4 (1x Cortex-X4 + 7x Cortex-A720):
 * - Exposes Linux TIDs so all worker threads are bound to Android ADPF PerformanceHintSession.
 * - Zero dynamic allocations during parallelFor() dispatches.
 */
class DspThreadPool {
public:
    DspThreadPool() = default;
    ~DspThreadPool() { shutdown(); }

    DspThreadPool(const DspThreadPool&) = delete;
    DspThreadPool& operator=(const DspThreadPool&) = delete;

    void start(int32_t numWorkers) {
        shutdown();
        numWorkers = std::clamp(numWorkers, 1, 7); // Up to 7 Cortex-A720 cores alongside X4 main thread
        stop_.store(false, std::memory_order_release);
        workerTids_.assign(static_cast<size_t>(numWorkers), 0);
        readyCount_.store(0, std::memory_order_release);

        workers_.reserve(static_cast<size_t>(numWorkers));
        for (int32_t i = 0; i < numWorkers; ++i) {
            workers_.emplace_back([this, i]() { workerLoop(i); });
        }

        // Wait briefly for worker TIDs to register for ADPF binding
        while (readyCount_.load(std::memory_order_acquire) < numWorkers) {
            std::this_thread::yield();
        }
    }

    void shutdown() {
        if (workers_.empty()) return;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            stop_.store(true, std::memory_order_release);
            ++generation_;
        }
        cvStart_.notify_all();
        for (auto& t : workers_) {
            if (t.joinable()) t.join();
        }
        workers_.clear();
        workerTids_.clear();
    }

    int32_t workerCount() const noexcept { return static_cast<int32_t>(workers_.size()); }

    std::vector<int32_t> getWorkerTids() const {
        return workerTids_;
    }

    /**
     * Dispatches [0, taskCount) across workers + calling thread synchronously.
     * Avoids heap allocations by passing a function pointer + opaque context.
     */
    using TaskFn = void (*)(void* ctx, int32_t startIdx, int32_t endIdx);

    void parallelFor(int32_t taskCount, int32_t activeWorkers, TaskFn fn, void* ctx) noexcept {
        if (taskCount <= 0 || !fn) return;
        const int32_t maxWorkers = static_cast<int32_t>(workers_.size());
        const int32_t useWorkers = std::clamp(activeWorkers, 0, maxWorkers);

        if (useWorkers == 0 || taskCount == 1) {
            fn(ctx, 0, taskCount);
            return;
        }

        // Total participants = useWorkers + calling thread
        const int32_t totalThreads = std::min(taskCount, useWorkers + 1);
        const int32_t dispatchWorkers = totalThreads - 1;
        const int32_t chunk = (taskCount + totalThreads - 1) / totalThreads;

        {
            std::lock_guard<std::mutex> lock(mutex_);
            currentFn_ = fn;
            currentCtx_ = ctx;
            currentTotalTasks_ = taskCount;
            currentChunk_ = chunk;
            currentDispatchWorkers_ = dispatchWorkers;
            remainingWorkers_.store(dispatchWorkers, std::memory_order_release);
            ++generation_;
        }
        cvStart_.notify_all();

        // Calling thread executes the final slice immediately
        const int32_t mainStart = dispatchWorkers * chunk;
        const int32_t mainEnd = std::min(taskCount, mainStart + chunk);
        if (mainStart < mainEnd) {
            fn(ctx, mainStart, mainEnd);
        }

        // Spin briefly for ultra-low latency wakeups on big cores, then yield
        int spin = 0;
        while (remainingWorkers_.load(std::memory_order_acquire) > 0) {
            if (++spin > 200) {
                std::this_thread::yield();
            }
        }
    }

private:
    static int32_t currentTid() noexcept {
#if defined(__linux__) || defined(__ANDROID__)
        return static_cast<int32_t>(syscall(SYS_gettid));
#else
        return 0;
#endif
    }

    void workerLoop(int32_t workerId) {
        workerTids_[static_cast<size_t>(workerId)] = currentTid();
        readyCount_.fetch_add(1, std::memory_order_release);

        uint64_t localGen = 0;
        while (true) {
            TaskFn fn = nullptr;
            void* ctx = nullptr;
            int32_t startIdx = 0;
            int32_t endIdx = 0;
            bool active = false;

            {
                std::unique_lock<std::mutex> lock(mutex_);
                cvStart_.wait(lock, [this, localGen]() {
                    return generation_ != localGen || stop_.load(std::memory_order_acquire);
                });
                if (stop_.load(std::memory_order_acquire)) return;

                localGen = generation_;
                if (workerId < currentDispatchWorkers_) {
                    active = true;
                    fn = currentFn_;
                    ctx = currentCtx_;
                    startIdx = workerId * currentChunk_;
                    endIdx = std::min(currentTotalTasks_, startIdx + currentChunk_);
                }
            }

            if (active) {
                if (fn && startIdx < endIdx) {
                    fn(ctx, startIdx, endIdx);
                }
                remainingWorkers_.fetch_sub(1, std::memory_order_release);
            }
        }
    }

    std::vector<std::thread> workers_;
    std::vector<int32_t> workerTids_;
    std::atomic<int32_t> readyCount_{0};
    std::atomic<bool> stop_{false};

    std::mutex mutex_;
    std::condition_variable cvStart_;
    uint64_t generation_ = 0;

    TaskFn currentFn_ = nullptr;
    void* currentCtx_ = nullptr;
    int32_t currentTotalTasks_ = 0;
    int32_t currentChunk_ = 0;
    int32_t currentDispatchWorkers_ = 0;
    alignas(64) std::atomic<int32_t> remainingWorkers_{0};
};

} // namespace ontu
