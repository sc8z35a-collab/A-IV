package com.ontu.app.capture

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.audiofx.DynamicsProcessing
import android.media.projection.MediaProjection
import android.os.Process
import com.ontu.dsp.OntuNativeEngine
import com.ontu.shizuku.ShizukuBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class SystemCaptureState(
    val active: Boolean = false,
    val captureSampleRate: Int = 48000,
    val mutedSessionCount: Int = 0,
    val foregroundApp: String = "",
    val autoVideoSyncActive: Boolean = false,
    val statusMessage: String = "待機中"
)

/**
 * Rootless System-Wide Audio Capture & Zero-Echo Muter.
 *
 * Captures playback PCM from all other apps (Spotify, YouTube Music, Apple Music, YouTube,
 * Netflix, browsers, etc.) via AudioPlaybackCapture while strictly excluding ONTU's own UID,
 * silences external active playback sessions via DynamicsProcessing (-100 dB) discovered
 * through Shizuku UID 2000 so zero double-echo occurs, and feeds raw float PCM into ONTU's
 * wait-free C++20 FP64 -> Oboe 96kHz LDAC output pipeline.
 */
class SystemAudioCaptureEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onVideoForegroundDetected: (isVideo: Boolean, pkgName: String) -> Unit
) {
    private val _state = MutableStateFlow(SystemCaptureState())
    val state: StateFlow<SystemCaptureState> = _state.asStateFlow()

    private var mediaProjection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private var sessionWatcherJob: Job? = null

    private val mutedEffects = mutableMapOf<Int, DynamicsProcessing>()

    @SuppressLint("MissingPermission")
    fun start(
        projection: MediaProjection,
        targetOutputRate: Int = 96000,
        lowLatencyMode: Boolean = false
    ): Boolean {
        stop()

        val captureRate = 48000
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            // Critically exclude ONTU's own UID so we NEVER create a feedback loop!
            .excludeUid(Process.myUid())
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(captureRate)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()

        val minBuf = AudioRecord.getMinBufferSize(
            captureRate,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(4096)

        val record = try {
            AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
        } catch (t: Throwable) {
            _state.value = _state.value.copy(active = false, statusMessage = "AudioRecord初期化失敗: ${t.message}")
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            _state.value = _state.value.copy(active = false, statusMessage = "AudioRecord未初期化")
            return false
        }

        // Start native C++20 Oboe/AAudio output stream at 96kHz (WH-H800 LDAC native rate)
        val oboeOk = OntuNativeEngine.startOboeOutput(
            captureRate = captureRate,
            targetOutputRate = targetOutputRate,
            lowLatencyMode = lowLatencyMode
        )
        if (!oboeOk) {
            record.release()
            _state.value = _state.value.copy(active = false, statusMessage = "Oboe 96kHz 出力開始失敗")
            return false
        }

        mediaProjection = projection
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stop()
            }
        }, null)

        audioRecord = record
        record.startRecording()

        _state.value = SystemCaptureState(
            active = true,
            captureSampleRate = captureRate,
            statusMessage = "システム全アプリ高音質化 稼働中"
        )

        // High-priority real-time capture reader loop
        captureJob = scope.launch(Dispatchers.IO) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val chunkFrames = 512
            val buf = FloatArray(chunkFrames * 2)
            while (isActive && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val samplesRead = record.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                if (samplesRead > 0) {
                    OntuNativeEngine.pushCapturedFloat(buf, samplesRead / 2)
                } else if (samplesRead < 0) {
                    delay(10)
                }
            }
        }

        // Shizuku external-session mute sync & foreground video app auto-detector
        sessionWatcherJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                if (ShizukuBridge.isConnected()) {
                    val activeSessions = ShizukuBridge.getActiveExternalAudioSessions(context.packageName)
                    syncMutedSessions(activeSessions)

                    val fgPkg = ShizukuBridge.getForegroundPackageName()
                    val isVideo = ShizukuBridge.isVideoPackage(fgPkg)
                    onVideoForegroundDetected(isVideo, fgPkg)
                    _state.value = _state.value.copy(
                        mutedSessionCount = mutedEffects.size,
                        foregroundApp = fgPkg,
                        autoVideoSyncActive = isVideo
                    )
                }
                delay(700)
            }
        }

        return true
    }

    private fun syncMutedSessions(activeSessionIds: IntArray) {
        val activeSet = activeSessionIds.toSet()

        // Release mutes for sessions that stopped playing
        val staleIds = mutedEffects.keys.filter { it !in activeSet }
        for (sid in staleIds) {
            runCatching {
                mutedEffects.remove(sid)?.apply {
                    enabled = false
                    release()
                }
            }
        }

        // Attach -100 dB DynamicsProcessing mute to newly active external sessions so only ONTU's output is heard
        for (sid in activeSet) {
            if (sid <= 0 || mutedEffects.containsKey(sid)) continue
            runCatching {
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    false, 0,
                    false, 0,
                    false, 0,
                    false
                ).build()
                val dp = DynamicsProcessing(Int.MAX_VALUE, sid, cfg)
                dp.setInputGainAllChannelsTo(-100.0f)
                dp.enabled = true
                mutedEffects[sid] = dp
            }
        }
    }

    private fun releaseAllMutes() {
        for ((_, dp) in mutedEffects) {
            runCatching {
                dp.enabled = false
                dp.release()
            }
        }
        mutedEffects.clear()
    }

    fun stop() {
        sessionWatcherJob?.cancel()
        sessionWatcherJob = null
        captureJob?.cancel()
        captureJob = null

        releaseAllMutes()

        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null

        OntuNativeEngine.stopOboeOutput()

        runCatching { mediaProjection?.stop() }
        mediaProjection = null

        _state.value = SystemCaptureState(active = false, statusMessage = "停止中")
    }
}
