package com.ontu.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.ontu.app.bluetooth.BluetoothAudioStatus
import com.ontu.app.bluetooth.BluetoothCodecMonitor
import com.ontu.app.capture.SystemCaptureState
import com.ontu.app.thermal.SocThermalTelemetry
import com.ontu.app.thermal.ThermalAndProfilingMonitor
import com.ontu.dsp.DspConfigState
import com.ontu.dsp.DspTelemetryState
import com.ontu.dsp.FilterPhaseMode
import com.ontu.dsp.OntuNativeEngine
import com.ontu.dsp.PeqBandConfig
import com.ontu.dsp.PeqFilterType
import com.ontu.dsp.PerformanceProfile
import com.ontu.dsp.TestToneMode
import com.ontu.player.LocalLibraryScanner
import com.ontu.player.LocalMediaItem
import com.ontu.player.OntuPureDirectPlayer
import com.ontu.player.PureDirectPlaybackState
import com.ontu.shizuku.ShizukuBridge
import com.ontu.shizuku.ShizukuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Central state hub connecting ONTU's C++20 DSP engine, Android 17 WIU Foreground Service,
 * Sony WH-H800 Bluetooth Monitor, Shizuku UID 2000 bridge, Pure Direct Player, and Compose UI.
 */
object OntuController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _dspConfig = MutableStateFlow(DspConfigState())
    val dspConfig: StateFlow<DspConfigState> = _dspConfig.asStateFlow()

    private val _telemetry = MutableStateFlow(DspTelemetryState())
    val telemetry: StateFlow<DspTelemetryState> = _telemetry.asStateFlow()

    private val _bluetoothStatus = MutableStateFlow(BluetoothAudioStatus())
    val bluetoothStatus: StateFlow<BluetoothAudioStatus> = _bluetoothStatus.asStateFlow()

    private val _thermalTelemetry = MutableStateFlow(SocThermalTelemetry())
    val thermalTelemetry: StateFlow<SocThermalTelemetry> = _thermalTelemetry.asStateFlow()

    private val _captureState = MutableStateFlow(SystemCaptureState())
    val captureState: StateFlow<SystemCaptureState> = _captureState.asStateFlow()

    private val _testTone = MutableStateFlow(TestToneMode.OFF)
    val testTone: StateFlow<TestToneMode> = _testTone.asStateFlow()

    private val _peqBands = MutableStateFlow(defaultFlatReferencePeq())
    val peqBands: StateFlow<List<PeqBandConfig>> = _peqBands.asStateFlow()

    private val _localAudioItems = MutableStateFlow<List<LocalMediaItem>>(emptyList())
    val localAudioItems: StateFlow<List<LocalMediaItem>> = _localAudioItems.asStateFlow()

    private val _localVideoItems = MutableStateFlow<List<LocalMediaItem>>(emptyList())
    val localVideoItems: StateFlow<List<LocalMediaItem>> = _localVideoItems.asStateFlow()

    private val _pureDirectState = MutableStateFlow(PureDirectPlaybackState())
    val pureDirectState: StateFlow<PureDirectPlaybackState> = _pureDirectState.asStateFlow()

    private val _whH800DspOffConfirmed = MutableStateFlow(false)
    val whH800DspOffConfirmed: StateFlow<Boolean> = _whH800DspOffConfirmed.asStateFlow()

    val shizukuState: StateFlow<ShizukuState> = ShizukuBridge.state

    private var preferredMusicProfile: PerformanceProfile = PerformanceProfile.STUDIO_REFERENCE
    private var autoVideoOverridden: Boolean = false

    @Volatile
    private var btMonitor: BluetoothCodecMonitor? = null

    @Volatile
    private var thermalMonitor: ThermalAndProfilingMonitor? = null

    @Volatile
    var pureDirectPlayer: OntuPureDirectPlayer? = null
        private set

    fun ensureInitialized(context: Context) {
        val appCtx = context.applicationContext
        if (btMonitor == null) {
            btMonitor = BluetoothCodecMonitor(appCtx)
        }
        if (thermalMonitor == null) {
            thermalMonitor = ThermalAndProfilingMonitor(appCtx).also {
                it.registerAndroid17ProfilingTriggers()
            }
        }
        if (pureDirectPlayer == null) {
            pureDirectPlayer = OntuPureDirectPlayer(
                context = appCtx,
                targetOutputRateProvider = { _dspConfig.value.outputSampleRate },
                onVideoModeChanged = { isVideo ->
                    handleVideoContextChanged(isVideo)
                }
            ).also { player ->
                scope.launch {
                    player.state.collect { _pureDirectState.value = it }
                }
            }
        }
        OntuNativeEngine.updateConfig(_dspConfig.value)
        OntuNativeEngine.updatePeqBands(_peqBands.value)
    }

    fun updateCaptureState(state: SystemCaptureState) {
        _captureState.value = state
    }

    fun setProfile(profile: PerformanceProfile, userExplicit: Boolean = true) {
        if (userExplicit && profile != PerformanceProfile.VIDEO_SYNC) {
            preferredMusicProfile = profile
            autoVideoOverridden = false
        }
        val nextPhase = when (profile) {
            PerformanceProfile.VIDEO_SYNC, PerformanceProfile.ECO_HIFI -> FilterPhaseMode.MINIMUM_PHASE
            else -> _dspConfig.value.phaseMode
        }
        updateDspConfig { it.copy(profile = profile, phaseMode = nextPhase) }
    }

    fun cycleProfile() {
        val next = when (_dspConfig.value.profile) {
            PerformanceProfile.STUDIO_REFERENCE -> PerformanceProfile.UNLEASHED_100
            PerformanceProfile.UNLEASHED_100 -> PerformanceProfile.VIDEO_SYNC
            PerformanceProfile.VIDEO_SYNC -> PerformanceProfile.ECO_HIFI
            PerformanceProfile.ECO_HIFI -> PerformanceProfile.STUDIO_REFERENCE
        }
        setProfile(next, userExplicit = true)
    }

    fun handleVideoContextChanged(isVideo: Boolean) {
        if (!_dspConfig.value.autoVideoSyncEnabled) return
        if (isVideo) {
            if (_dspConfig.value.profile != PerformanceProfile.VIDEO_SYNC) {
                preferredMusicProfile = _dspConfig.value.profile
                autoVideoOverridden = true
                setProfile(PerformanceProfile.VIDEO_SYNC, userExplicit = false)
            }
        } else if (autoVideoOverridden) {
            autoVideoOverridden = false
            setProfile(preferredMusicProfile, userExplicit = false)
        }
    }

    fun updateDspConfig(transform: (DspConfigState) -> DspConfigState) {
        val updated = transform(_dspConfig.value)
        _dspConfig.value = updated
        OntuNativeEngine.updateConfig(updated)
    }

    fun toggleBypass() {
        updateDspConfig { it.copy(bypass = !it.bypass) }
    }

    fun setTestTone(mode: TestToneMode) {
        _testTone.value = mode
        OntuNativeEngine.setTestToneMode(mode)
    }

    fun setWhH800DspOffConfirmed(confirmed: Boolean) {
        _whH800DspOffConfirmed.value = confirmed
    }

    fun updatePeqBand(index: Int, gainDb: Double) {
        val list = _peqBands.value.toMutableList()
        if (index !in list.indices) return
        list[index] = list[index].copy(
            gainDb = gainDb.coerceIn(-12.0, 12.0),
            enabled = kotlin.math.abs(gainDb) >= 0.05
        )
        _peqBands.value = list
        OntuNativeEngine.updatePeqBands(list)
    }

    fun resetPeqFlat() {
        val flat = defaultFlatReferencePeq()
        _peqBands.value = flat
        OntuNativeEngine.updatePeqBands(flat)
        updateDspConfig { it.copy(eqEnabled = false) }
    }

    fun loadFirWavFromUri(context: Context, uri: Uri): Pair<Boolean, Int> {
        val name = queryDisplayName(context, uri) ?: "Custom FIR.wav"
        val res = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                OntuNativeEngine.loadFirWav(stream)
            } ?: (false to 0)
        }.getOrDefault(false to 0)

        if (res.first) {
            updateDspConfig { it.copy(firEnabled = true, loadedFirName = "$name (${res.second} taps)") }
        }
        return res
    }

    fun clearFir() {
        OntuNativeEngine.clearFirIr()
        updateDspConfig { it.copy(firEnabled = false, loadedFirName = null) }
    }

    fun pollTelemetry() {
        _telemetry.value = OntuNativeEngine.readTelemetry()
        pureDirectPlayer?.refreshPosition()
    }

    suspend fun refreshSystemStatus(autoLockWhH800: Boolean = false) {
        val bt = btMonitor?.refresh()
        if (bt != null) {
            _bluetoothStatus.value = bt
            // Match C++ output sample rate directly to active Bluetooth codec native rate (eliminates Android SRC!)
            if (bt.connected && bt.sampleRateHz in 44100..192000 &&
                bt.sampleRateHz != _dspConfig.value.outputSampleRate
            ) {
                updateDspConfig { it.copy(outputSampleRate = bt.sampleRateHz) }
            }
            if (autoLockWhH800 && bt.isWhH800 && !bt.ldac990Active && ShizukuBridge.isConnected()) {
                btMonitor?.lockWhH800Ldac990()
            }
        }
        thermalMonitor?.sample()?.let { _thermalTelemetry.value = it }
    }

    suspend fun lockWhH800Ldac990(): String {
        val msg = btMonitor?.lockWhH800Ldac990() ?: "未初期化"
        refreshSystemStatus()
        return msg
    }

    suspend fun lockLdac660(): String {
        val msg = btMonitor?.lockLdac660() ?: "未初期化"
        refreshSystemStatus()
        return msg
    }

    suspend fun lockAptxHd(): String {
        val msg = btMonitor?.lockAptxHd() ?: "未初期化"
        refreshSystemStatus()
        return msg
    }

    suspend fun scanLocalLibraries(context: Context) {
        _localAudioItems.value = LocalLibraryScanner.scanAudio(context)
        _localVideoItems.value = LocalLibraryScanner.scanVideo(context)
    }

    fun playLocalUri(context: Context, uri: Uri, forceVideo: Boolean? = null) {
        ensureInitialized(context)
        val mime = context.contentResolver.getType(uri) ?: ""
        val isVideo = forceVideo ?: mime.startsWith("video/")
        val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "Local Media"
        pureDirectPlayer?.playUri(
            uri = uri,
            title = name,
            subtitle = if (isVideo) "Pure Direct ローカル動画 (A/V同期)" else "Pure Direct ローカル音源",
            isVideo = isVideo
        )
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }

    private fun defaultFlatReferencePeq(): List<PeqBandConfig> {
        val freqs = listOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
        return freqs.mapIndexed { idx, hz ->
            val type = when (idx) {
                0 -> PeqFilterType.LOW_SHELF
                freqs.lastIndex -> PeqFilterType.HIGH_SHELF
                else -> PeqFilterType.PEAKING
            }
            PeqBandConfig(enabled = false, type = type, freqHz = hz, gainDb = 0.0, q = 1.41)
        }
    }
}
