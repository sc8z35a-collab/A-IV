#pragma once

#include <atomic>
#include <cstdint>
#include <vector>

#if defined(__ANDROID__)
#include <android/performance_hint.h>
#include <android/thermal.h>
#endif

namespace ontu {

/**
 * Android Dynamic Performance Framework (ADPF) + AThermal native manager.
 *
 * Unlocks Snapdragon 8s Gen 4's All-Big-Core CPU (Cortex-X4 @ 3.21GHz + 7x Cortex-A720)
 * for real-time audio deadlines on HyperOS 4 / Android 17 while safely tracking IceLoop
 * thermal headroom so the audio engine never triggers thermal dropouts or OS kills.
 */
class AdpfManager {
public:
    AdpfManager() = default;
    ~AdpfManager() { close(); }

    AdpfManager(const AdpfManager&) = delete;
    AdpfManager& operator=(const AdpfManager&) = delete;

    bool init(const std::vector<int32_t>& threadIds, int64_t targetDurationNs) {
        close();
        targetDurationNs_ = targetDurationNs;
#if defined(__ANDROID__)
        thermalManager_ = AThermal_acquireManager();
        hintManager_ = APerformanceHint_getManager();
        if (hintManager_ && !threadIds.empty()) {
            hintSession_ = APerformanceHint_createSession(
                hintManager_,
                threadIds.data(),
                threadIds.size(),
                targetDurationNs_);
            active_.store(hintSession_ != nullptr, std::memory_order_release);
        }
#else
        (void)threadIds;
        active_.store(false, std::memory_order_release);
#endif
        return active_.load(std::memory_order_acquire);
    }

    void updateTargetDuration(int64_t targetDurationNs) noexcept {
        if (targetDurationNs <= 0 || targetDurationNs == targetDurationNs_) return;
        targetDurationNs_ = targetDurationNs;
#if defined(__ANDROID__)
        if (hintSession_) {
            APerformanceHint_updateTargetWorkDuration(hintSession_, targetDurationNs_);
        }
#endif
    }

    void reportActualWorkDuration(int64_t actualDurationNs) noexcept {
#if defined(__ANDROID__)
        if (hintSession_ && actualDurationNs > 0) {
            APerformanceHint_reportActualWorkDuration(hintSession_, actualDurationNs);
        }
#else
        (void)actualDurationNs;
#endif
    }

    /**
     * Returns thermal headroom forecast in [0.0, 1.0+] where >= 1.0 means approaching thermal limit.
     * On host Linux builds returns 0.0 (cool).
     */
    float getThermalHeadroom(int32_t forecastSeconds = 10) noexcept {
#if defined(__ANDROID__)
        if (thermalManager_) {
            const float hr = AThermal_getThermalHeadroom(thermalManager_, forecastSeconds);
            if (hr >= 0.0f) return hr;
        }
#else
        (void)forecastSeconds;
#endif
        return 0.0f;
    }

    int32_t getThermalStatus() noexcept {
#if defined(__ANDROID__)
        if (thermalManager_) {
            return static_cast<int32_t>(AThermal_getCurrentThermalStatus(thermalManager_));
        }
#endif
        return 0;
    }

    bool isActive() const noexcept { return active_.load(std::memory_order_acquire); }

    void close() noexcept {
#if defined(__ANDROID__)
        if (hintSession_) {
            APerformanceHint_closeSession(hintSession_);
            hintSession_ = nullptr;
        }
        if (thermalManager_) {
            AThermal_releaseManager(thermalManager_);
            thermalManager_ = nullptr;
        }
        hintManager_ = nullptr;
#endif
        active_.store(false, std::memory_order_release);
    }

private:
#if defined(__ANDROID__)
    APerformanceHintManager* hintManager_ = nullptr;
    APerformanceHintSession* hintSession_ = nullptr;
    AThermalManager* thermalManager_ = nullptr;
#endif
    int64_t targetDurationNs_ = 5'000'000;
    std::atomic<bool> active_{false};
};

} // namespace ontu
