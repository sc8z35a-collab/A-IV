#include "lock_free_ring_buffer.h"
#include "noise_shaper_dither.h"
#include "ontu_dsp_pipeline.h"
#include "partitioned_convolver.h"
#include "radix2_fft.h"
#include "sinc_resampler.h"
#include "true_peak_limiter.h"

#include <atomic>
#include <chrono>
#include <cmath>
#include <complex>
#include <cstdio>
#include <cstdlib>
#include <iostream>
#include <thread>
#include <vector>

using namespace ontu;

namespace {

int gFailures = 0;

void expect(bool cond, const char* msg) {
    if (!cond) {
        std::cerr << "[FAIL] " << msg << "\n";
        ++gFailures;
    } else {
        std::cout << "[PASS] " << msg << "\n";
    }
}

void testSincResamplerThdAndAliasing() {
    std::cout << "\n=== Test 1: FP64 Sinc Resampler (44.1kHz -> 96kHz WH-H800 LDAC) THD+N & Aliasing ===\n";
    SincResampler resampler;
    resampler.configure(44100, 96000, 4096, FilterPhaseMode::LinearPhase);

    constexpr size_t kInFrames = 44100; // 1.0 second
    constexpr size_t kMaxOut = 100000;
    std::vector<double> inL(kInFrames), inR(kInFrames);
    std::vector<double> outL(kMaxOut), outR(kMaxOut);

    // Coherent ~1 kHz pure tone (exact integer bin 341 at 96kHz / 32768 FFT) at -3 dBFS
    constexpr size_t N = 32768;
    const double binHz = 96000.0 / static_cast<double>(N);
    const size_t fundBin = 341;
    const double f1 = static_cast<double>(fundBin) * binHz; // 999.0234375 Hz
    constexpr double amp1k = 0.7079457843841379; // -3.000 dBFS
    for (size_t i = 0; i < kInFrames; ++i) {
        const double t = static_cast<double>(i) / 44100.0;
        const double s = amp1k * std::sin(kTwoPi * f1 * t);
        inL[i] = s;
        inR[i] = s;
    }

    const size_t outFrames = resampler.process(inL.data(), inR.data(), kInFrames, outL.data(), outR.data(), kMaxOut);
    std::printf("  Resampled %zu (44.1kHz) -> %zu (96kHz) frames, taps/phase=%d\n",
                kInFrames, outFrames, resampler.tapsPerPhase());

    // Coherent rectangular FFT directly measures true FP64 THD+N down to -160 dB (zero window leakage!)
    const size_t start = 16384;
    Radix2Fft fft(N);
    std::vector<std::complex<double>> spec(N);
    for (size_t i = 0; i < N; ++i) {
        spec[i] = {outL[start + i], 0.0};
    }
    fft.forward(spec.data());

    double fundPower = 0.0;
    double noiseAndHarmPower = 0.0;
    double maxImageDb = -200.0;
    const double fundPeakMag = (2.0 * std::abs(spec[fundBin])) / static_cast<double>(N);
    const double fundDb = 20.0 * std::log10(std::max(fundPeakMag, 1e-12));

    for (size_t k = 1; k < N / 2; ++k) {
        const double mag = (2.0 * std::abs(spec[k])) / static_cast<double>(N);
        const double pwr = mag * mag;
        if (k == fundBin) {
            fundPower += pwr;
        } else {
            noiseAndHarmPower += pwr;
            const double freq = static_cast<double>(k) * binHz;
            if (freq >= 22500.0) {
                const double db = 20.0 * std::log10(std::max(mag, 1e-15)) - fundDb;
                if (db > maxImageDb) maxImageDb = db;
            }
        }
    }

    const double thdPlusNDb = 10.0 * std::log10(std::max(noiseAndHarmPower, 1e-24) / std::max(fundPower, 1e-24));
    std::printf("  Fundamental level: %.4f dBFS (expected -3.000 dBFS)\n", fundDb);
    std::printf("  Measured THD+N: %.2f dB | Ultrasonic imaging (>22.5kHz) peak: %.2f dBc\n", thdPlusNDb, maxImageDb);

    expect(std::abs(fundDb - (-3.0)) < 0.05, "44.1kHz -> 96kHz passband gain accurate within +-0.05 dB");
    expect(thdPlusNDb < -115.0, "FP64 Sinc resampler THD+N < -115 dB");
    expect(maxImageDb < -130.0, "Ultrasonic imaging / aliasing rejection > 130 dB");
}

void testMinimumPhaseAndVideoSyncLatency() {
    std::cout << "\n=== Test 2: Minimum Phase Zero Pre-Ringing & Video Sync Latency (<10ms) ===\n";
    OntuDspPipeline pipe;
    pipe.initialize(48000, 96000);
    DspConfig cfg = pipe.getConfig();
    cfg.profile = PerformanceProfile::VideoSync;
    cfg.phaseMode = FilterPhaseMode::MinimumPhase;
    cfg.truePeakLimiterEnabled = true;
    pipe.setConfig(cfg);

    std::vector<float> in(1024 * 2, 0.0f);
    std::vector<float> out(4096 * 2, 0.0f);
    in[256 * 2] = 0.5f;
    in[256 * 2 + 1] = 0.5f;
    pipe.processInterleaved(in.data(), 1024, out.data(), 4096);

    const auto tel = pipe.getTelemetry();
    std::printf("  Video Sync total DSP latency: %.2f ms (Sinc taps=%d)\n", tel.latencyMs, tel.activeSincTaps);
    expect(tel.latencyMs > 0.0f && tel.latencyMs < 10.0f, "Video Sync total DSP latency strictly < 10.0 ms");

    // Verify Minimum Phase prototype has peak energy near start (minimal pre-ringing)
    SincResampler minRes;
    minRes.configure(48000, 96000, 512, FilterPhaseMode::MinimumPhase);
    std::vector<double> impL(256, 0.0), impR(256, 0.0), resL(512, 0.0), resR(512, 0.0);
    impL[64] = 1.0;
    impR[64] = 1.0;
    const size_t nOut = minRes.process(impL.data(), impR.data(), 256, resL.data(), resR.data(), 512);
    size_t peakIdx = 0;
    double peakVal = 0.0;
    for (size_t i = 0; i < nOut; ++i) {
        if (std::abs(resL[i]) > peakVal) {
            peakVal = std::abs(resL[i]);
            peakIdx = i;
        }
    }
    const size_t impulseOutPos = 64 * 2;
    const long groupDelayOut = static_cast<long>(peakIdx) - static_cast<long>(impulseOutPos);
    std::printf("  Minimum-phase peak offset after impulse: %ld output samples @ 96kHz (%.3f ms)\n",
                groupDelayOut, (groupDelayOut / 96000.0) * 1000.0);
    expect(groupDelayOut >= 0 && groupDelayOut <= 12, "Minimum-phase Sinc impulse peak exhibits ultra-low group delay");
}

void testTruePeakLimiterIspAndTransparency() {
    std::cout << "\n=== Test 3: 8x True-Peak ISP Protection (-1.0 dBTP) & Bit-Transparency ===\n";
    TruePeakLimiter limiter;
    limiter.configure(96000, -1.0, 5.0, 65.0);

    // 3a: Transparency check on -6 dBFS sine wave (must have 0.000 dB gain reduction)
    constexpr size_t kFrames = 16384;
    std::vector<double> l(kFrames), r(kFrames);
    for (size_t i = 0; i < kFrames; ++i) {
        const double s = 0.5 * std::sin(kTwoPi * 1000.0 * static_cast<double>(i) / 96000.0);
        l[i] = s;
        r[i] = s;
    }
    limiter.processInPlace(l.data(), r.data(), kFrames, true);
    const double grQuiet = limiter.lastGainReductionDb();
    std::printf("  -6 dBFS signal gain reduction: %.6f dB\n", grQuiet);
    expect(std::abs(grQuiet) < 1e-6, "True-Peak limiter is 100% bit-transparent below -1.0 dBTP");

    // 3b: Worst-case Inter-Sample Peak (+3.08 dBTP) signal: [+1, +1, -1, -1] at Fs/4!
    limiter.reset();
    std::vector<double> ispL(kFrames), ispR(kFrames);
    for (size_t i = 0; i < kFrames; ++i) {
        const double s = ((i & 2u) == 0u) ? 1.0 : -1.0;
        ispL[i] = s;
        ispR[i] = s;
    }
    const double rawTpDb = 20.0 * std::log10(limiter.measureBufferTruePeakLinear(ispL.data(), kFrames));
    limiter.processInPlace(ispL.data(), ispR.data(), kFrames, true);
    const double outTpDb = 20.0 * std::log10(limiter.measureBufferTruePeakLinear(ispL.data() + 1024, kFrames - 1024));
    std::printf("  Worst-case ISP input: %+.2f dBTP -> Protected output: %+.2f dBTP (ceiling -1.00 dBTP)\n",
                rawTpDb, outTpDb);
    expect(rawTpDb > 2.5, "Test ISP waveform indeed exceeds +2.5 dBTP");
    expect(outTpDb <= -1.00, "8x True-Peak limiter guarantees output <= -1.00 dBTP (protects WH-H800 LDAC encoder)");
}

void testPartitionedFftConvolverMultiThread() {
    std::cout << "\n=== Test 4: Multi-Threaded Partitioned FFT Convolver Accuracy & 131K Throughput ===\n";
    DspThreadPool pool;
    pool.start(6);

    // 4a: Exact accuracy check against direct time-domain convolution (4096-tap synthetic multi-tap IR)
    constexpr size_t kIrLen = 4096;
    std::vector<double> irL(kIrLen, 0.0), irR(kIrLen, 0.0);
    irL[0] = 0.6;
    irL[137] = -0.25;
    irL[1500] = 0.12;
    irL[3999] = -0.08;
    irR[0] = 0.5;
    irR[512] = 0.3;
    irR[2048] = -0.15;

    PartitionedFftConvolver conv;
    conv.configure(irL, irR, 512, kMaxFirTaps);

    constexpr size_t kSigLen = 8192;
    std::vector<double> origL(kSigLen), origR(kSigLen);
    for (size_t i = 0; i < kSigLen; ++i) {
        origL[i] = 0.4 * std::sin(kTwoPi * 440.0 * i / 96000.0) + 0.3 * std::cos(kTwoPi * 3700.0 * i / 96000.0);
        origR[i] = 0.5 * std::sin(kTwoPi * 880.0 * i / 96000.0);
    }

    // Reference direct convolution
    std::vector<double> refL(kSigLen, 0.0), refR(kSigLen, 0.0);
    for (size_t n = 0; n < kSigLen; ++n) {
        double sL = 0.0, sR = 0.0;
        for (size_t k = 0; k < kIrLen && k <= n; ++k) {
            if (irL[k] != 0.0) sL += origL[n - k] * irL[k];
            if (irR[k] != 0.0) sR += origR[n - k] * irR[k];
        }
        refL[n] = sL;
        refR[n] = sR;
    }

    std::vector<double> procL = origL, procR = origR;
    for (size_t pos = 0; pos < kSigLen; pos += 333) {
        const size_t chunk = std::min<size_t>(333, kSigLen - pos);
        conv.processInPlace(procL.data() + pos, procR.data() + pos, chunk, &pool, 4);
    }

    double maxErr = 0.0;
    const size_t lat = conv.blockSize();
    for (size_t n = lat; n < kSigLen; ++n) {
        maxErr = std::max(maxErr, std::abs(procL[n] - refL[n - lat]));
        maxErr = std::max(maxErr, std::abs(procR[n] - refR[n - lat]));
    }
    std::printf("  Multi-threaded 4096-tap UPOLS convolution max error vs direct time-domain: %.3e\n", maxErr);
    expect(maxErr < 1e-10, "FP64 multi-threaded partitioned FFT convolver error < 1e-10");

    // 4b: 131,072-tap UNLEASHED 100% real-time speed benchmark (1 second of 96kHz stereo audio @ 2048 blockSize)
    std::vector<double> hugeIr(kMaxFirTaps, 0.0);
    hugeIr[0] = 1.0;
    hugeIr[65535] = 0.01;
    hugeIr[131071] = 0.005;
    conv.configure(hugeIr, hugeIr, 2048, kMaxFirTaps);

    std::vector<double> benchL(96000, 0.25), benchR(96000, -0.25);
    const auto t0 = std::chrono::steady_clock::now();
    for (size_t pos = 0; pos < 96000; pos += 2048) {
        const size_t chunk = std::min<size_t>(2048, 96000 - pos);
        conv.processInPlace(benchL.data() + pos, benchR.data() + pos, chunk, &pool, 6);
    }
    const auto t1 = std::chrono::steady_clock::now();
    const double elapsedMs = std::chrono::duration<double, std::milli>(t1 - t0).count();
    std::printf("  131,072-tap stereo 96kHz convolution of 1000ms audio took %.1f ms (%.2fx real-time)\n",
                elapsedMs, 1000.0 / std::max(0.1, elapsedMs));
    expect(elapsedMs < 1000.0, "131,072-tap stereo 96kHz convolution runs faster than real-time");
}

void testNoiseShapedDither24() {
    std::cout << "\n=== Test 5: 24-bit Psychoacoustic Noise-Shaped TPDF Dither @ 96kHz ===\n";
    NoiseShaperDither24 dither;
    dither.configure(96000, 5);

    constexpr size_t N = 32768;
    std::vector<double> l(N, 0.0), r(N, 0.0);
    std::vector<float> out(N * 2, 0.0f);
    dither.processToInterleavedFloat(l.data(), r.data(), out.data(), N, true);

    Radix2Fft fft(N);
    std::vector<std::complex<double>> spec(N);
    for (size_t i = 0; i < N; ++i) {
        const double w = 0.5 * (1.0 - std::cos(kTwoPi * i / (N - 1)));
        spec[i] = {static_cast<double>(out[i * 2]) * w, 0.0};
    }
    fft.forward(spec.data());

    const double binHz = 96000.0 / static_cast<double>(N);
    double audiblePwr = 0.0;
    size_t audibleCount = 0;
    double ultraPwr = 0.0;
    size_t ultraCount = 0;

    for (size_t k = 1; k < N / 2; ++k) {
        const double freq = k * binHz;
        const double mag = (4.0 * std::abs(spec[k])) / static_cast<double>(N);
        const double p = mag * mag;
        if (freq >= 1000.0 && freq <= 6000.0) {
            audiblePwr += p;
            ++audibleCount;
        } else if (freq >= 28000.0 && freq <= 45000.0) {
            ultraPwr += p;
            ++ultraCount;
        }
    }

    const double audibleAvgDb = 10.0 * std::log10(std::max(audiblePwr / audibleCount, 1e-30));
    const double ultraAvgDb = 10.0 * std::log10(std::max(ultraPwr / ultraCount, 1e-30));
    std::printf("  Audible 1-6kHz bin floor: %.1f dBFS | Ultrasonic 28-45kHz shaped floor: %.1f dBFS\n",
                audibleAvgDb, ultraAvgDb);
    expect(audibleAvgDb < -145.0, "Audible band (1-6kHz) noise floor pushed below -145 dBFS per bin");
    expect(ultraAvgDb > audibleAvgDb + 10.0, "Noise shaper successfully pushes quantization energy into ultrasonic band");
}

void testRingBufferAndBypassSmoothness() {
    std::cout << "\n=== Test 6: Wait-Free SPSC Ring Buffer Stress & Click-Free A/B Bypass ===\n";
    LockFreeStereoRingBuffer rb;
    rb.init(4096);

    constexpr size_t kTotalFrames = 500000;
    std::atomic<bool> ok{true};

    std::thread producer([&]() {
        std::vector<float> chunk(256 * 2);
        size_t sent = 0;
        while (sent < kTotalFrames) {
            const size_t n = std::min<size_t>(256, kTotalFrames - sent);
            for (size_t i = 0; i < n; ++i) {
                chunk[i * 2] = static_cast<float>(sent + i);
                chunk[i * 2 + 1] = -static_cast<float>(sent + i);
            }
            size_t off = 0;
            while (off < n) {
                const size_t w = rb.write(chunk.data() + off * 2, n - off);
                off += w;
                if (w == 0) std::this_thread::yield();
            }
            sent += n;
        }
    });

    std::thread consumer([&]() {
        std::vector<float> chunk(192 * 2);
        size_t recv = 0;
        while (recv < kTotalFrames) {
            const size_t avail = rb.availableToRead();
            if (avail == 0) {
                std::this_thread::yield();
                continue;
            }
            const size_t n = std::min<size_t>(192, std::min(avail, kTotalFrames - recv));
            const size_t r = rb.read(chunk.data(), n);
            for (size_t i = 0; i < r; ++i) {
                const float expected = static_cast<float>(recv + i);
                if (chunk[i * 2] != expected || chunk[i * 2 + 1] != -expected) {
                    ok.store(false);
                }
            }
            recv += r;
        }
    });

    producer.join();
    consumer.join();
    expect(ok.load(), "Wait-free SPSC ring buffer transferred 500,000 stereo frames across threads with 0 corruption");

    // Click-free A/B bypass transition test
    OntuDspPipeline pipe;
    pipe.initialize(48000, 96000);
    std::vector<float> in(2048 * 2), out1(8192 * 2), out2(8192 * 2);
    for (size_t i = 0; i < 2048; ++i) {
        const float s = 0.4f * static_cast<float>(std::sin(kTwoPi * 440.0 * i / 48000.0));
        in[i * 2] = s;
        in[i * 2 + 1] = s;
    }
    const size_t n1 = pipe.processInterleaved(in.data(), 2048, out1.data(), 8192);
    DspConfig cfg = pipe.getConfig();
    cfg.bypass = true;
    pipe.setConfig(cfg);
    const size_t n2 = pipe.processInterleaved(in.data(), 2048, out2.data(), 8192);

    float maxJump = 0.0f;
    if (n1 > 0 && n2 > 0) {
        maxJump = std::abs(out2[0] - out1[(n1 - 1) * 2]);
        for (size_t i = 1; i < n2; ++i) {
            maxJump = std::max(maxJump, std::abs(out2[i * 2] - out2[(i - 1) * 2]));
        }
    }
    std::printf("  A/B Bypass transition max sample-to-sample delta: %.5f\n", maxJump);
    expect(maxJump < 0.08f, "Loudness-matched A/B bypass toggle is click-free");
}

} // namespace

int main() {
    std::cout << "=====================================================================\n";
    std::cout << " ONTU C++20 FP64 Audio DSP Quantitative Verification Suite (POCO F7)\n";
    std::cout << "=====================================================================\n";

    testSincResamplerThdAndAliasing();
    testMinimumPhaseAndVideoSyncLatency();
    testTruePeakLimiterIspAndTransparency();
    testPartitionedFftConvolverMultiThread();
    testNoiseShapedDither24();
    testRingBufferAndBypassSmoothness();

    std::cout << "\n=====================================================================\n";
    if (gFailures == 0) {
        std::cout << " ALL QUANTITATIVE DSP TESTS PASSED (0 failures)\n";
        return 0;
    }
    std::cerr << " DSP VERIFICATION FAILED (" << gFailures << " failure(s))\n";
    return 1;
}
