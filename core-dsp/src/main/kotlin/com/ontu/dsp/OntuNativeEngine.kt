package com.ontu.dsp

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * JNI bridge to libontu_dsp.so (C++20 FP64 real-time DSP engine + Oboe/AAudio 96kHz output + ADPF).
 */
object OntuNativeEngine {
    init {
        System.loadLibrary("ontu_dsp")
    }

    private external fun nativeInit(inputRate: Int, outputRate: Int)
    private external fun nativeStartOboeOutput(captureRate: Int, targetOutputRate: Int, lowLatencyMode: Boolean): Boolean
    private external fun nativeStopOboeOutput()
    private external fun nativeSetOboeOutputMuted(muted: Boolean)
    private external fun nativePushCapturedFloat(stereoInterleaved: FloatArray, numFrames: Int): Int
    private external fun nativePushCapturedPcm16(stereoInterleaved: ShortArray, numFrames: Int): Int
    private external fun nativeProcessDirectFloat(
        inInterleaved: FloatArray,
        inFrames: Int,
        outInterleaved: FloatArray,
        maxOutFrames: Int
    ): Int

    private external fun nativeUpdateConfig(
        profile: Int,
        phaseMode: Int,
        bypass: Boolean,
        preampGainDb: Double,
        truePeakCeilingDb: Double,
        truePeakLimiterEnabled: Boolean,
        ditherEnabled: Boolean,
        noiseShapingOrder: Int,
        referenceBweEnabled: Boolean,
        referenceBweMix: Double,
        crossfeedEnabled: Boolean,
        crossfeedAmount: Double,
        firEnabled: Boolean,
        eqEnabled: Boolean,
        inputSampleRate: Int,
        outputSampleRate: Int
    )

    private external fun nativeSetPeqBands(
        enabledArr: IntArray,
        typeArr: IntArray,
        freqArr: DoubleArray,
        gainArr: DoubleArray,
        qArr: DoubleArray
    )

    private external fun nativeLoadFirIr(irLeft: DoubleArray, irRight: DoubleArray?): Boolean
    private external fun nativeClearFirIr()
    private external fun nativeSetTestTone(toneMode: Int)
    private external fun nativeSetThermalGuard(level: Int)
    private external fun nativeGetTelemetry(outMetrics: FloatArray, outSpectrum: FloatArray)

    fun initialize(inputRate: Int = 48000, outputRate: Int = 96000) {
        nativeInit(inputRate, outputRate)
    }

    fun startOboeOutput(captureRate: Int, targetOutputRate: Int = 96000, lowLatencyMode: Boolean = false): Boolean {
        return nativeStartOboeOutput(captureRate, targetOutputRate, lowLatencyMode)
    }

    fun stopOboeOutput() {
        nativeStopOboeOutput()
    }

    fun setOboeOutputMuted(muted: Boolean) {
        nativeSetOboeOutputMuted(muted)
    }

    fun pushCapturedFloat(stereoInterleaved: FloatArray, numFrames: Int): Int {
        return nativePushCapturedFloat(stereoInterleaved, numFrames)
    }

    fun pushCapturedPcm16(stereoInterleaved: ShortArray, numFrames: Int): Int {
        return nativePushCapturedPcm16(stereoInterleaved, numFrames)
    }

    fun processDirectFloat(
        inInterleaved: FloatArray,
        inFrames: Int,
        outInterleaved: FloatArray,
        maxOutFrames: Int
    ): Int {
        return nativeProcessDirectFloat(inInterleaved, inFrames, outInterleaved, maxOutFrames)
    }

    fun updateConfig(state: DspConfigState) {
        nativeUpdateConfig(
            profile = state.profile.id,
            phaseMode = state.phaseMode.id,
            bypass = state.bypass,
            preampGainDb = state.preampGainDb,
            truePeakCeilingDb = state.truePeakCeilingDb,
            truePeakLimiterEnabled = state.truePeakLimiterEnabled,
            ditherEnabled = state.ditherEnabled,
            noiseShapingOrder = state.noiseShapingOrder,
            referenceBweEnabled = state.referenceBweEnabled,
            referenceBweMix = state.referenceBweMix,
            crossfeedEnabled = state.crossfeedEnabled,
            crossfeedAmount = state.crossfeedAmount,
            firEnabled = state.firEnabled,
            eqEnabled = state.eqEnabled,
            inputSampleRate = state.inputSampleRate,
            outputSampleRate = state.outputSampleRate
        )
    }

    fun updatePeqBands(bands: List<PeqBandConfig>) {
        val count = bands.size.coerceAtMost(16)
        val en = IntArray(16)
        val ty = IntArray(16)
        val fr = DoubleArray(16) { 1000.0 }
        val ga = DoubleArray(16)
        val qa = DoubleArray(16) { 1.0 }
        for (i in 0 until count) {
            en[i] = if (bands[i].enabled) 1 else 0
            ty[i] = bands[i].type.id
            fr[i] = bands[i].freqHz
            ga[i] = bands[i].gainDb
            qa[i] = bands[i].q
        }
        nativeSetPeqBands(en, ty, fr, ga, qa)
    }

    fun loadFirIr(irLeft: DoubleArray, irRight: DoubleArray? = null): Boolean {
        return nativeLoadFirIr(irLeft, irRight)
    }

    /**
     * Parses a standard PCM WAV (16-bit, 24-bit, or 32-bit float; mono or stereo) impulse response
     * such as AutoEQ / REW exported FIR files and loads it into the FP64 Partitioned FFT Convolver.
     */
    fun loadFirWav(inputStream: InputStream): Pair<Boolean, Int> {
        val bytes = inputStream.readBytes()
        if (bytes.size < 44) return false to 0
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return false to 0

        var audioFormat = 1
        var channels = 1
        var bitsPerSample = 16
        var dataOffset = -1
        var dataSize = 0

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4)
            val chunkSize = bb.getInt(pos + 4)
            if (chunkId == "fmt " && pos + 8 + 16 <= bytes.size) {
                audioFormat = bb.getShort(pos + 8).toInt() and 0xFFFF
                channels = bb.getShort(pos + 10).toInt() and 0xFFFF
                bitsPerSample = bb.getShort(pos + 22).toInt() and 0xFFFF
            } else if (chunkId == "data") {
                dataOffset = pos + 8
                dataSize = chunkSize.coerceAtMost(bytes.size - dataOffset)
                break
            }
            pos += 8 + chunkSize + (chunkSize and 1)
        }

        if (dataOffset < 0 || dataSize <= 0 || channels !in 1..2) return false to 0
        val bytesPerSample = bitsPerSample / 8
        if (bytesPerSample <= 0) return false to 0
        val frameSize = bytesPerSample * channels
        val totalFrames = (dataSize / frameSize).coerceAtMost(131072)
        if (totalFrames <= 0) return false to 0

        val left = DoubleArray(totalFrames)
        val right = DoubleArray(totalFrames)
        var cursor = dataOffset

        fun readSample(): Double {
            val value = when {
                audioFormat == 3 && bitsPerSample == 32 -> bb.getFloat(cursor).toDouble()
                audioFormat == 1 && bitsPerSample == 16 -> bb.getShort(cursor).toDouble() / 32768.0
                audioFormat == 1 && bitsPerSample == 24 -> {
                    val b0 = bytes[cursor].toInt() and 0xFF
                    val b1 = bytes[cursor + 1].toInt() and 0xFF
                    val b2 = bytes[cursor + 2].toInt() // sign-extended
                    ((b2 shl 16) or (b1 shl 8) or b0).toDouble() / 8388608.0
                }
                audioFormat == 1 && bitsPerSample == 32 -> bb.getInt(cursor).toDouble() / 2147483648.0
                else -> 0.0
            }
            cursor += bytesPerSample
            return value
        }

        for (i in 0 until totalFrames) {
            val l = readSample()
            val r = if (channels == 2) readSample() else l
            left[i] = l
            right[i] = r
        }

        val ok = loadFirIr(left, right)
        return ok to totalFrames
    }

    fun clearFirIr() = nativeClearFirIr()

    fun setTestToneMode(mode: TestToneMode) = nativeSetTestTone(mode.id)

    fun setThermalGuard(level: ThermalGuardLevel) = nativeSetThermalGuard(level.id)

    fun readTelemetry(): DspTelemetryState {
        val m = FloatArray(21)
        val spec = FloatArray(64) { -120f }
        nativeGetTelemetry(m, spec)
        return DspTelemetryState(
            inputSampleRate = m[0].toInt(),
            internalSampleRate = m[1].toInt(),
            outputSampleRate = m[2].toInt(),
            activeSincTaps = m[3].toInt(),
            activeFirTaps = m[4].toInt(),
            oversamplingFactor = m[5].toInt(),
            activeWorkerThreads = m[6].toInt(),
            activeProfile = PerformanceProfile.fromId(m[7].toInt()),
            thermalGuard = ThermalGuardLevel.fromId(m[8].toInt()),
            truePeakDbL = m[9],
            truePeakDbR = m[10],
            rmsDbL = m[11],
            rmsDbR = m[12],
            gainReductionDb = m[13],
            cpuLoadPercent = m[14],
            callbackTimeUs = m[15],
            targetBudgetUs = m[16],
            latencyMs = m[17],
            thermalHeadroom = m[18],
            xrunCount = m[19].toInt(),
            adpfActive = m[20] > 0.5f,
            spectrumDb = spec
        )
    }
}
