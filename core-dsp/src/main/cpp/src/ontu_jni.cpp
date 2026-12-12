#include "oboe_audio_engine.h"
#include "ontu_dsp_pipeline.h"

#include <jni.h>
#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <memory>
#include <mutex>
#include <vector>

namespace {

std::mutex gEngineMutex;
std::unique_ptr<ontu::OntuDspPipeline> gPipeline;
std::unique_ptr<ontu::OntuDspPipeline> gDirectPipeline;
std::unique_ptr<ontu::OboeAudioEngine> gOboeEngine;
std::atomic<bool> gPreferDirectTelemetry{false};

ontu::OntuDspPipeline& ensurePipeline() {
    if (!gPipeline) {
        gPipeline = std::make_unique<ontu::OntuDspPipeline>();
        gPipeline->initialize(48000, ontu::kDefaultLdacSampleRate);
    }
    return *gPipeline;
}

ontu::OntuDspPipeline& ensureDirectPipeline() {
    auto& mainPipe = ensurePipeline();
    if (!gDirectPipeline) {
        gDirectPipeline = std::make_unique<ontu::OntuDspPipeline>();
        const auto cfg = mainPipe.getConfig();
        gDirectPipeline->initialize(cfg.inputSampleRate, cfg.outputSampleRate);
        gDirectPipeline->setConfig(cfg);
    }
    return *gDirectPipeline;
}

ontu::OboeAudioEngine& ensureOboeEngine() {
    auto& pipe = ensurePipeline();
    if (!gOboeEngine) {
        gOboeEngine = std::make_unique<ontu::OboeAudioEngine>(pipe);
    }
    return *gOboeEngine;
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeInit(JNIEnv*, jobject, jint inputRate, jint outputRate) {
    std::lock_guard<std::mutex> lock(gEngineMutex);
    auto& direct = ensureDirectPipeline();
    direct.initialize(inputRate, outputRate);
    gPreferDirectTelemetry.store(true, std::memory_order_release);
}

JNIEXPORT jboolean JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeStartOboeOutput(
    JNIEnv*, jobject, jint captureRate, jint targetOutputRate, jboolean lowLatencyMode) {
    std::lock_guard<std::mutex> lock(gEngineMutex);
    auto& oboe = ensureOboeEngine();
    const bool ok = oboe.start(captureRate, targetOutputRate, lowLatencyMode == JNI_TRUE);
    if (ok) {
        gPreferDirectTelemetry.store(false, std::memory_order_release);
    }
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeStopOboeOutput(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(gEngineMutex);
    if (gOboeEngine) {
        gOboeEngine->stop();
    }
}

JNIEXPORT void JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeSetOboeOutputMuted(JNIEnv*, jobject, jboolean muted) {
    if (gOboeEngine) {
        gOboeEngine->setOutputMuted(muted == JNI_TRUE);
    }
}

JNIEXPORT jint JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativePushCapturedFloat(
    JNIEnv* env, jobject, jfloatArray stereoInterleaved, jint numFrames) {
    if (!gOboeEngine || !stereoInterleaved || numFrames <= 0) return 0;
    jfloat* ptr = env->GetFloatArrayElements(stereoInterleaved, nullptr);
    if (!ptr) return 0;
    const size_t written = gOboeEngine->pushCapturedStereoFloat(ptr, static_cast<size_t>(numFrames));
    env->ReleaseFloatArrayElements(stereoInterleaved, ptr, JNI_ABORT);
    return static_cast<jint>(written);
}

JNIEXPORT jint JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativePushCapturedPcm16(
    JNIEnv* env, jobject, jshortArray stereoInterleaved, jint numFrames) {
    if (!gOboeEngine || !stereoInterleaved || numFrames <= 0) return 0;
    jshort* ptr = env->GetShortArrayElements(stereoInterleaved, nullptr);
    if (!ptr) return 0;
    const size_t written = gOboeEngine->pushCapturedStereoPcm16(ptr, static_cast<size_t>(numFrames));
    env->ReleaseShortArrayElements(stereoInterleaved, ptr, JNI_ABORT);
    return static_cast<jint>(written);
}

JNIEXPORT jint JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeProcessDirectFloat(
    JNIEnv* env,
    jobject,
    jfloatArray inInterleaved,
    jint inFrames,
    jfloatArray outInterleaved,
    jint maxOutFrames) {
    if (!inInterleaved || !outInterleaved || inFrames <= 0 || maxOutFrames <= 0) return 0;
    auto& pipe = ensureDirectPipeline();
    gPreferDirectTelemetry.store(true, std::memory_order_release);

    jfloat* inPtr = env->GetFloatArrayElements(inInterleaved, nullptr);
    jfloat* outPtr = env->GetFloatArrayElements(outInterleaved, nullptr);
    if (!inPtr || !outPtr) {
        if (inPtr) env->ReleaseFloatArrayElements(inInterleaved, inPtr, JNI_ABORT);
        if (outPtr) env->ReleaseFloatArrayElements(outInterleaved, outPtr, JNI_ABORT);
        return 0;
    }

    const auto t0 = std::chrono::steady_clock::now();
    const size_t outFrames = pipe.processInterleaved(
        inPtr, static_cast<size_t>(inFrames),
        outPtr, static_cast<size_t>(maxOutFrames));
    const auto t1 = std::chrono::steady_clock::now();

    const float elapsedUs = static_cast<float>(
        std::chrono::duration_cast<std::chrono::nanoseconds>(t1 - t0).count()) / 1000.0f;
    const auto cfg = pipe.getConfig();
    const float budgetUs = (static_cast<float>(outFrames) / static_cast<float>(std::max(1, cfg.outputSampleRate))) * 1e6f;
    pipe.setExternalMetrics(elapsedUs, budgetUs, 0u, false, 0.0f);

    env->ReleaseFloatArrayElements(inInterleaved, inPtr, JNI_ABORT);
    env->ReleaseFloatArrayElements(outInterleaved, outPtr, 0);
    return static_cast<jint>(outFrames);
}

JNIEXPORT void JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeUpdateConfig(
    JNIEnv*,
    jobject,
    jint profile,
    jint phaseMode,
    jboolean bypass,
    jdouble preampGainDb,
    jdouble truePeakCeilingDb,
    jboolean truePeakLimiterEnabled,
    jboolean ditherEnabled,
    jint noiseShapingOrder,
    jboolean referenceBweEnabled,
    jdouble referenceBweMix,
    jboolean crossfeedEnabled,
    jdouble crossfeedAmount,
    jboolean firEnabled,
    jboolean eqEnabled,
    jint inputSampleRate,
    jint outputSampleRate) {
    std::lock_guard<std::mutex> lock(gEngineMutex);
    auto applyTo = [&](ontu::OntuDspPipeline& target, bool preserveRates) {
        ontu::DspConfig cfg = target.getConfig();
        cfg.profile = static_cast<ontu::PerformanceProfile>(std::clamp<int>(profile, 0, 3));
        cfg.phaseMode = static_cast<ontu::FilterPhaseMode>(std::clamp<int>(phaseMode, 0, 2));
        cfg.bypass = (bypass == JNI_TRUE);
        cfg.preampGainDb = preampGainDb;
        cfg.truePeakCeilingDb = truePeakCeilingDb;
        cfg.truePeakLimiterEnabled = (truePeakLimiterEnabled == JNI_TRUE);
        cfg.ditherEnabled = (ditherEnabled == JNI_TRUE);
        cfg.noiseShapingOrder = noiseShapingOrder;
        cfg.referenceBweEnabled = (referenceBweEnabled == JNI_TRUE);
        cfg.referenceBweMix = referenceBweMix;
        cfg.crossfeedEnabled = (crossfeedEnabled == JNI_TRUE);
        cfg.crossfeedAmount = crossfeedAmount;
        cfg.firEnabled = (firEnabled == JNI_TRUE);
        cfg.eqEnabled = (eqEnabled == JNI_TRUE);
        if (!preserveRates) {
            if (inputSampleRate > 0) cfg.inputSampleRate = inputSampleRate;
            if (outputSampleRate > 0) cfg.outputSampleRate = outputSampleRate;
        }
        target.setConfig(cfg);
    };
    applyTo(ensurePipeline(), false);
    if (gDirectPipeline) {
        applyTo(*gDirectPipeline, true);
    }
}

JNIEXPORT void JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeSetPeqBands(
    JNIEnv* env,
    jobject,
    jintArray enabledArr,
    jintArray typeArr,
    jdoubleArray freqArr,
    jdoubleArray gainArr,
    jdoubleArray qArr) {
    if (!enabledArr || !typeArr || !freqArr || !gainArr || !qArr) return;
    std::lock_guard<std::mutex> lock(gEngineMutex);
    auto& pipe = ensurePipeline();

    const jsize n = std::min<jsize>(ontu::kMaxPeqBands, env->GetArrayLength(enabledArr));
    std::array<ontu::PeqBand, ontu::kMaxPeqBands> bands{};

    jint* en = env->GetIntArrayElements(enabledArr, nullptr);
    jint* ty = env->GetIntArrayElements(typeArr, nullptr);
    jdouble* fr = env->GetDoubleArrayElements(freqArr, nullptr);
    jdouble* ga = env->GetDoubleArrayElements(gainArr, nullptr);
    jdouble* qa = env->GetDoubleArrayElements(qArr, nullptr);

    for (jsize i = 0; i < n; ++i) {
        bands[static_cast<size_t>(i)].enabled = (en[i] != 0);
        bands[static_cast<size_t>(i)].type = static_cast<ontu::PeqFilterType>(std::clamp<int>(ty[i], 0, 2));
        bands[static_cast<size_t>(i)].freqHz = fr[i];
        bands[static_cast<size_t>(i)].gainDb = ga[i];
        bands[static_cast<size_t>(i)].q = qa[i];
    }

    env->ReleaseIntArrayElements(enabledArr, en, JNI_ABORT);
    env->ReleaseIntArrayElements(typeArr, ty, JNI_ABORT);
    env->ReleaseDoubleArrayElements(freqArr, fr, JNI_ABORT);
    env->ReleaseDoubleArrayElements(gainArr, ga, JNI_ABORT);
    env->ReleaseDoubleArrayElements(qArr, qa, JNI_ABORT);

    pipe.setPeqBands(bands);
    if (gDirectPipeline) {
        gDirectPipeline->setPeqBands(bands);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeLoadFirIr(
    JNIEnv* env, jobject, jdoubleArray irLeft, jdoubleArray irRight) {
    if (!irLeft) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(gEngineMutex);
    auto& pipe = ensurePipeline();

    const jsize lenL = env->GetArrayLength(irLeft);
    if (lenL <= 0) {
        pipe.clearFirImpulseResponse();
        if (gDirectPipeline) gDirectPipeline->clearFirImpulseResponse();
        return JNI_FALSE;
    }
    std::vector<double> vecL(static_cast<size_t>(lenL));
    env->GetDoubleArrayRegion(irLeft, 0, lenL, vecL.data());

    std::vector<double> vecR;
    if (irRight && env->GetArrayLength(irRight) > 0) {
        const jsize lenR = env->GetArrayLength(irRight);
        vecR.resize(static_cast<size_t>(lenR));
        env->GetDoubleArrayRegion(irRight, 0, lenR, vecR.data());
    } else {
        vecR = vecL;
    }

    const bool ok = pipe.loadFirImpulseResponse(vecL, vecR);
    if (gDirectPipeline) {
        gDirectPipeline->loadFirImpulseResponse(vecL, vecR);
    }
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeClearFirIr(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(gEngineMutex);
    auto& pipe = ensurePipeline();
    pipe.clearFirImpulseResponse();
    if (gDirectPipeline) {
        gDirectPipeline->clearFirImpulseResponse();
    }
}

JNIEXPORT void JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeSetTestTone(JNIEnv*, jobject, jint toneMode) {
    const auto mode = static_cast<ontu::TestToneMode>(std::clamp<int>(toneMode, 0, 3));
    ensurePipeline().setTestToneMode(mode);
    if (gDirectPipeline) {
        gDirectPipeline->setTestToneMode(mode);
    }
}

JNIEXPORT void JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeSetThermalGuard(JNIEnv*, jobject, jint level) {
    const auto lvl = static_cast<ontu::ThermalGuardLevel>(std::clamp<int>(level, 0, 2));
    ensurePipeline().setThermalGuard(lvl);
    if (gDirectPipeline) {
        gDirectPipeline->setThermalGuard(lvl);
    }
}

JNIEXPORT void JNICALL
Java_com_ontu_dsp_OntuNativeEngine_nativeGetTelemetry(
    JNIEnv* env, jobject, jfloatArray outMetrics, jfloatArray outSpectrum) {
    const bool useDirect = gDirectPipeline && gPreferDirectTelemetry.load(std::memory_order_acquire) &&
        !(gOboeEngine && gOboeEngine->isRunning());
    auto& pipe = useDirect ? *gDirectPipeline : ensurePipeline();
    const auto t = pipe.getTelemetry();

    if (outMetrics && env->GetArrayLength(outMetrics) >= 21) {
        float m[21] = {
            static_cast<float>(t.inputSampleRate),
            static_cast<float>(t.internalSampleRate),
            static_cast<float>(t.outputSampleRate),
            static_cast<float>(t.activeSincTaps),
            static_cast<float>(t.activeFirTaps),
            static_cast<float>(t.oversamplingFactor),
            static_cast<float>(t.activeWorkerThreads),
            static_cast<float>(t.activeProfile),
            static_cast<float>(t.thermalGuardLevel),
            t.truePeakDbL,
            t.truePeakDbR,
            t.rmsDbL,
            t.rmsDbR,
            t.gainReductionDb,
            t.cpuLoadPercent,
            t.callbackTimeUs,
            t.targetBudgetUs,
            t.latencyMs,
            t.thermalHeadroom,
            static_cast<float>(t.xrunCount),
            (t.adpfActive ? 1.0f : 0.0f)
        };
        env->SetFloatArrayRegion(outMetrics, 0, 21, m);
    }

    if (outSpectrum && env->GetArrayLength(outSpectrum) >= ontu::kSpectrumBands) {
        env->SetFloatArrayRegion(outSpectrum, 0, ontu::kSpectrumBands, t.spectrumDb.data());
    }
}

} // extern "C"
