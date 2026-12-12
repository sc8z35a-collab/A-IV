package com.ontu.dsp

enum class PerformanceProfile(val id: Int, val label: String, val subtitle: String) {
    ECO_HIFI(0, "Eco Hi-Fi", "2x OS · 512-tap MinPhase · 省電力"),
    STUDIO_REFERENCE(1, "Studio Reference", "4x OS · 2048-tap FP64 · 常用標準"),
    UNLEASHED_100(2, "UNLEASHED 100%", "8x OS · 4096-tap · 131K FIR · 全コア解放"),
    VIDEO_SYNC(3, "Video Sync", "4x OS · <10ms 低遅延リファレンス");

    companion object {
        fun fromId(id: Int): PerformanceProfile = entries.firstOrNull { it.id == id } ?: STUDIO_REFERENCE
    }
}

enum class FilterPhaseMode(val id: Int, val label: String) {
    LINEAR_PHASE(0, "Linear Phase (位相歪みゼロ)"),
    MINIMUM_PHASE(1, "Minimum Phase (プリリンギングゼロ)"),
    APODIZING(2, "Apodizing (マスター歪み緩和)");

    companion object {
        fun fromId(id: Int): FilterPhaseMode = entries.firstOrNull { it.id == id } ?: LINEAR_PHASE
    }
}

enum class ThermalGuardLevel(val id: Int, val label: String) {
    NORMAL(0, "正常 (フル稼働)"),
    MODERATE_SCALING(1, "温度保護 (中負荷調整)"),
    SEVERE_SCALING(2, "温度保護 (安全省電力)");

    companion object {
        fun fromId(id: Int): ThermalGuardLevel = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class PeqFilterType(val id: Int, val label: String) {
    PEAKING(0, "Peak"),
    LOW_SHELF(1, "Low Shelf"),
    HIGH_SHELF(2, "High Shelf")
}

enum class TestToneMode(val id: Int, val label: String) {
    OFF(0, "OFF"),
    SINE_1KHZ(1, "1kHz 基準 (-18dBFS)"),
    PINK_NOISE(2, "ピンクノイズ (帯域確認)"),
    LOG_SWEEP(3, "20Hz-20kHz スイープ")
}

data class PeqBandConfig(
    val enabled: Boolean = false,
    val type: PeqFilterType = PeqFilterType.PEAKING,
    val freqHz: Double = 1000.0,
    val gainDb: Double = 0.0,
    val q: Double = 1.0
)

/**
 * True Reference default configuration tailored for Sony WH-H800 (LDAC 96kHz/24-bit/990kbps):
 * Zero artificial EQ coloration, 8x True-Peak ISP protection at -1.0 dBTP, 24-bit noise-shaped TPDF dither.
 */
data class DspConfigState(
    val profile: PerformanceProfile = PerformanceProfile.STUDIO_REFERENCE,
    val phaseMode: FilterPhaseMode = FilterPhaseMode.LINEAR_PHASE,
    val bypass: Boolean = false,
    val preampGainDb: Double = 0.0,
    val truePeakCeilingDb: Double = -1.0,
    val truePeakLimiterEnabled: Boolean = true,
    val ditherEnabled: Boolean = true,
    val noiseShapingOrder: Int = 5,
    val referenceBweEnabled: Boolean = false,
    val referenceBweMix: Double = 0.18,
    val crossfeedEnabled: Boolean = false,
    val crossfeedAmount: Double = 0.25,
    val firEnabled: Boolean = false,
    val eqEnabled: Boolean = false,
    val inputSampleRate: Int = 48000,
    val outputSampleRate: Int = 96000,
    val autoVideoSyncEnabled: Boolean = true,
    val loadedFirName: String? = null
)

data class DspTelemetryState(
    val inputSampleRate: Int = 48000,
    val internalSampleRate: Int = 384000,
    val outputSampleRate: Int = 96000,
    val activeSincTaps: Int = 2048,
    val activeFirTaps: Int = 0,
    val oversamplingFactor: Int = 4,
    val activeWorkerThreads: Int = 4,
    val activeProfile: PerformanceProfile = PerformanceProfile.STUDIO_REFERENCE,
    val thermalGuard: ThermalGuardLevel = ThermalGuardLevel.NORMAL,
    val truePeakDbL: Float = -120f,
    val truePeakDbR: Float = -120f,
    val rmsDbL: Float = -120f,
    val rmsDbR: Float = -120f,
    val gainReductionDb: Float = 0f,
    val cpuLoadPercent: Float = 0f,
    val callbackTimeUs: Float = 0f,
    val targetBudgetUs: Float = 0f,
    val latencyMs: Float = 0f,
    val thermalHeadroom: Float = 0f,
    val xrunCount: Int = 0,
    val adpfActive: Boolean = false,
    val spectrumDb: FloatArray = FloatArray(64) { -120f }
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DspTelemetryState) return false
        return inputSampleRate == other.inputSampleRate &&
            outputSampleRate == other.outputSampleRate &&
            activeSincTaps == other.activeSincTaps &&
            activeFirTaps == other.activeFirTaps &&
            truePeakDbL == other.truePeakDbL &&
            truePeakDbR == other.truePeakDbR &&
            cpuLoadPercent == other.cpuLoadPercent &&
            xrunCount == other.xrunCount &&
            spectrumDb.contentEquals(other.spectrumDb)
    }

    override fun hashCode(): Int {
        var result = inputSampleRate
        result = 31 * result + outputSampleRate
        result = 31 * result + activeSincTaps
        result = 31 * result + spectrumDb.contentHashCode()
        return result
    }
}
