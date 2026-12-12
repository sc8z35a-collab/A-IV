#include "oboe_audio_engine.h"

#include <android/log.h>
#include <sys/syscall.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cstring>

#define ONTU_LOG_TAG "ONTU_DSP"
#define ONTU_LOGI(...) __android_log_print(ANDROID_LOG_INFO, ONTU_LOG_TAG, __VA_ARGS__)
#define ONTU_LOGW(...) __android_log_print(ANDROID_LOG_WARN, ONTU_LOG_TAG, __VA_ARGS__)
#define ONTU_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, ONTU_LOG_TAG, __VA_ARGS__)

namespace ontu {

OboeAudioEngine::OboeAudioEngine(OntuDspPipeline& pipeline)
    : pipeline_(pipeline) {
    // 65,536 frames (~1.3s max safety capacity, typical fill kept tight for low latency)
    inputRing_.init(65536);
    outputRing_.init(65536);
    pullBuf_.assign(4096 * 2, 0.0f);
    procOutBuf_.assign(16384 * 2, 0.0f);
    pcm16ConvertBuf_.assign(8192 * 2, 0.0f);
}

OboeAudioEngine::~OboeAudioEngine() {
    stop();
}

bool OboeAudioEngine::start(int32_t captureSampleRate, int32_t targetOutputSampleRate, bool lowLatencyMode) {
    stop();

    captureSampleRate_.store(captureSampleRate, std::memory_order_release);
    lowLatencyMode_.store(lowLatencyMode, std::memory_order_release);
    inputRing_.reset();
    outputRing_.reset();
    adpfInitialized_.store(false, std::memory_order_release);
    outputGateGain_ = outputMuted_.load(std::memory_order_acquire) ? 0.0f : 1.0f;

    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
           ->setSharingMode(oboe::SharingMode::Shared)
           ->setPerformanceMode(lowLatencyMode ? oboe::PerformanceMode::LowLatency : oboe::PerformanceMode::None)
           ->setFormat(oboe::AudioFormat::Float)
           ->setChannelCount(oboe::ChannelCount::Stereo)
           ->setSampleRate(targetOutputSampleRate)
           ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Best)
           ->setUsage(oboe::Usage::Media)
           ->setContentType(oboe::ContentType::Music)
           ->setDataCallback(this)
           ->setErrorCallback(this);

    oboe::Result result = builder.openStream(stream_);
    if (result != oboe::Result::OK || !stream_) {
        ONTU_LOGE("Failed to open Oboe stream at %d Hz: %s", targetOutputSampleRate, oboe::convertToText(result));
        return false;
    }

    const int32_t negotiatedRate = stream_->getSampleRate();
    actualOutSampleRate_.store(negotiatedRate, std::memory_order_release);

    // Tune burst buffer size: tight for Video Sync, generous 2-3 bursts for UNLEASHED 100% XRun immunity
    const int32_t framesPerBurst = stream_->getFramesPerBurst();
    if (framesPerBurst > 0) {
        const int32_t targetBursts = lowLatencyMode ? 2 : 3;
        stream_->setBufferSizeInFrames(framesPerBurst * targetBursts);
    }

    pipeline_.initialize(captureSampleRate, negotiatedRate);

    result = stream_->requestStart();
    if (result != oboe::Result::OK) {
        ONTU_LOGE("Failed to start Oboe stream: %s", oboe::convertToText(result));
        stream_->close();
        stream_.reset();
        return false;
    }

    running_.store(true, std::memory_order_release);
    ONTU_LOGI("ONTU Oboe output started: in=%d Hz -> out=%d Hz (burst=%d, lowLatency=%d)",
              captureSampleRate, negotiatedRate, framesPerBurst, lowLatencyMode ? 1 : 0);
    return true;
}

void OboeAudioEngine::stop() {
    running_.store(false, std::memory_order_release);
    if (stream_) {
        stream_->requestStop();
        stream_->close();
        stream_.reset();
    }
    adpf_.close();
    adpfInitialized_.store(false, std::memory_order_release);
}

size_t OboeAudioEngine::pushCapturedStereoFloat(const float* interleavedStereo, size_t numFrames) noexcept {
    if (!running_.load(std::memory_order_acquire) || !interleavedStereo || numFrames == 0) return 0;
    return inputRing_.write(interleavedStereo, numFrames);
}

size_t OboeAudioEngine::pushCapturedStereoPcm16(const int16_t* interleavedStereo, size_t numFrames) noexcept {
    if (!running_.load(std::memory_order_acquire) || !interleavedStereo || numFrames == 0) return 0;
    size_t offset = 0;
    size_t writtenTotal = 0;
    constexpr float kInv32768 = 1.0f / 32768.0f;
    while (offset < numFrames) {
        const size_t chunk = std::min<size_t>(numFrames - offset, pcm16ConvertBuf_.size() / 2);
        for (size_t i = 0; i < chunk * 2; ++i) {
            pcm16ConvertBuf_[i] = static_cast<float>(interleavedStereo[offset * 2 + i]) * kInv32768;
        }
        writtenTotal += inputRing_.write(pcm16ConvertBuf_.data(), chunk);
        offset += chunk;
    }
    return writtenTotal;
}

void OboeAudioEngine::ensureAdpfRegisteredOnAudioThread() {
    if (adpfInitialized_.load(std::memory_order_acquire)) return;
    if (!stream_) return;

    const int32_t audioTid = static_cast<int32_t>(syscall(SYS_gettid));
    std::vector<int32_t> tids = pipeline_.getWorkerThreadIds();
    tids.push_back(audioTid);

    const int32_t burst = std::max(128, stream_->getFramesPerBurst());
    const int32_t rate = std::max(44100, stream_->getSampleRate());
    const int64_t targetNs = static_cast<int64_t>((static_cast<double>(burst) / static_cast<double>(rate)) * 1e9 * 0.85);

    const bool ok = adpf_.init(tids, targetNs);
    adpfInitialized_.store(true, std::memory_order_release);
    ONTU_LOGI("ADPF PerformanceHintSession initialized=%d (threads=%zu, target=%.2f ms)",
              ok ? 1 : 0, tids.size(), targetNs / 1e6);
}

oboe::DataCallbackResult OboeAudioEngine::onAudioReady(oboe::AudioStream* audioStream,
                                                       void* audioData,
                                                       int32_t numFrames) {
    ensureAdpfRegisteredOnAudioThread();

    const auto startTime = std::chrono::steady_clock::now();
    auto* out = static_cast<float*>(audioData);
    const size_t neededOut = static_cast<size_t>(std::max(0, numFrames));

    // Process input ring buffer chunks into output ring buffer until we satisfy neededOut
    const int32_t inRate = captureSampleRate_.load(std::memory_order_relaxed);
    const int32_t outRate = actualOutSampleRate_.load(std::memory_order_relaxed);
    const double ratio = static_cast<double>(inRate) / static_cast<double>(std::max(1, outRate));

    int iterations = 0;
    while (outputRing_.availableToRead() < neededOut && iterations < 4) {
        ++iterations;
        const size_t availIn = inputRing_.availableToRead();
        if (availIn == 0) {
            // Check if test tone generator is active; if so synthesize frames even with no external app playing
            const size_t syntheticIn = std::clamp<size_t>(
                static_cast<size_t>(std::ceil(neededOut * ratio)) + 16, 64, 2048);
            std::memset(pullBuf_.data(), 0, syntheticIn * 2 * sizeof(float));
            const size_t produced = pipeline_.processInterleaved(
                pullBuf_.data(), syntheticIn,
                procOutBuf_.data(), procOutBuf_.size() / 2);
            if (produced > 0) {
                outputRing_.write(procOutBuf_.data(), produced);
            }
            break;
        }

        const size_t desiredIn = std::clamp<size_t>(
            static_cast<size_t>(std::ceil((neededOut - outputRing_.availableToRead()) * ratio)) + 32,
            64,
            std::min<size_t>(availIn, pullBuf_.size() / 2));

        const size_t readIn = inputRing_.read(pullBuf_.data(), desiredIn);
        if (readIn == 0) break;

        const size_t produced = pipeline_.processInterleaved(
            pullBuf_.data(), readIn,
            procOutBuf_.data(), procOutBuf_.size() / 2);
        if (produced > 0) {
            outputRing_.write(procOutBuf_.data(), produced);
        }
    }

    outputRing_.read(out, neededOut);

    // Click-free 5ms anti-double-audio safety gate (bypassed when test tone is explicitly active)
    const bool shouldMute = outputMuted_.load(std::memory_order_acquire) && !pipeline_.isTestToneActive();
    const float targetGate = shouldMute ? 0.0f : 1.0f;
    if (outputGateGain_ != targetGate || targetGate == 0.0f) {
        const float step = 1.0f / std::max<float>(1.0f, static_cast<float>(outRate) * 0.005f);
        for (size_t i = 0; i < neededOut; ++i) {
            if (outputGateGain_ < targetGate) {
                outputGateGain_ = std::min(targetGate, outputGateGain_ + step);
            } else if (outputGateGain_ > targetGate) {
                outputGateGain_ = std::max(targetGate, outputGateGain_ - step);
            }
            out[i * 2] *= outputGateGain_;
            out[i * 2 + 1] *= outputGateGain_;
        }
    }

    const auto endTime = std::chrono::steady_clock::now();
    const int64_t elapsedNs = std::chrono::duration_cast<std::chrono::nanoseconds>(endTime - startTime).count();
    const double budgetUs = (static_cast<double>(neededOut) / static_cast<double>(std::max(1, outRate))) * 1e6;

    // Report actual DSP work duration to ADPF so Snapdragon 8s Gen 4 keeps big cores boosted!
    adpf_.reportActualWorkDuration(elapsedNs);

    // Periodically sample POCO F7 AThermal headroom (~once per 2 seconds)
    float headroom = 0.0f;
    if ((thermalCheckCounter_.fetch_add(1, std::memory_order_relaxed) & 0xFFu) == 0u) {
        headroom = adpf_.getThermalHeadroom(10);
        const int32_t thermalStatus = adpf_.getThermalStatus();
        if (thermalStatus >= 3 || headroom >= 0.95f) {
            pipeline_.setThermalGuard(ThermalGuardLevel::SevereScaling);
        } else if (thermalStatus >= 2 || headroom >= 0.82f) {
            pipeline_.setThermalGuard(ThermalGuardLevel::ModerateScaling);
        } else {
            pipeline_.setThermalGuard(ThermalGuardLevel::Normal);
        }
    }

    const auto xrunRes = audioStream->getXRunCount();
    const uint32_t xruns = (xrunRes ? static_cast<uint32_t>(xrunRes.value()) : 0u);
    pipeline_.setExternalMetrics(
        static_cast<float>(elapsedNs) / 1000.0f,
        static_cast<float>(budgetUs),
        xruns,
        adpf_.isActive(),
        headroom);

    return oboe::DataCallbackResult::Continue;
}

void OboeAudioEngine::onErrorAfterClose(oboe::AudioStream* audioStream, oboe::Result error) {
    ONTU_LOGW("Oboe stream disconnected (%s) — attempting automatic restart for Bluetooth route switch",
              oboe::convertToText(error));
    if (running_.load(std::memory_order_acquire)) {
        const int32_t inRate = captureSampleRate_.load(std::memory_order_relaxed);
        const int32_t outRate = actualOutSampleRate_.load(std::memory_order_relaxed);
        const bool lowLat = lowLatencyMode_.load(std::memory_order_relaxed);
        start(inRate, outRate, lowLat);
    }
}

} // namespace ontu
