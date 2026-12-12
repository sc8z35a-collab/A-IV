package com.ontu.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PureDirectPlaybackState(
    val isPlaying: Boolean = false,
    val title: String = "未選択 (ファイルを開くかライブラリから選択)",
    val subtitle: String = "FLAC / WAV / Hi-Res / MP4 / MKV 直結対応",
    val isVideo: Boolean = false,
    val sourceSampleRate: Int = 0,
    val sourceBitDepthLabel: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

/**
 * ONTU Pure Direct Engine built on Jetpack Media3 ExoPlayer.
 * Injects OntuDspAudioProcessor directly into ExoPlayer's AudioSink so local Hi-Res music
 * and local videos stream directly through ONTU's FP64 C++20 engine at 96kHz Float.
 */
@OptIn(UnstableApi::class)
class OntuPureDirectPlayer(
    context: Context,
    private val targetOutputRateProvider: () -> Int = { 96000 },
    private val onVideoModeChanged: (isVideoPlaying: Boolean) -> Unit = {}
) {
    private val _state = MutableStateFlow(PureDirectPlaybackState())
    val state: StateFlow<PureDirectPlaybackState> = _state.asStateFlow()

    val dspAudioProcessor = OntuDspAudioProcessor(
        targetOutputRateProvider = targetOutputRateProvider,
        onInputFormatDetected = { sr, _, enc ->
            val bitLabel = when (enc) {
                C.ENCODING_PCM_16BIT -> "16-bit PCM"
                C.ENCODING_PCM_24BIT -> "24-bit Hi-Res"
                C.ENCODING_PCM_32BIT -> "32-bit Int"
                C.ENCODING_PCM_FLOAT -> "32-bit Float"
                else -> "PCM"
            }
            _state.value = _state.value.copy(sourceSampleRate = sr, sourceBitDepthLabel = bitLabel)
        }
    )

    val exoPlayer: ExoPlayer

    init {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(true) // Direct 32-bit Float output into Android -> LDAC 24-bit
                    .setAudioProcessors(arrayOf(dspAudioProcessor))
                    .build()
            }
        }

        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        exoPlayer = ExoPlayer.Builder(context, renderersFactory)
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.value = _state.value.copy(
                    isPlaying = isPlaying,
                    durationMs = exoPlayer.duration.coerceAtLeast(0L)
                )
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.value = _state.value.copy(
                    durationMs = exoPlayer.duration.coerceAtLeast(0L),
                    positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                )
            }
        })
    }

    fun playUri(uri: Uri, title: String, subtitle: String, isVideo: Boolean) {
        _state.value = _state.value.copy(
            title = title,
            subtitle = subtitle,
            isVideo = isVideo
        )
        onVideoModeChanged(isVideo)
        exoPlayer.setMediaItem(MediaItem.fromUri(uri))
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        } else {
            exoPlayer.play()
        }
    }

    fun seekTo(positionMs: Long) {
        exoPlayer.seekTo(positionMs.coerceAtLeast(0L))
        refreshPosition()
    }

    fun refreshPosition() {
        _state.value = _state.value.copy(
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
            durationMs = exoPlayer.duration.coerceAtLeast(0L),
            isPlaying = exoPlayer.isPlaying
        )
    }

    fun release() {
        exoPlayer.release()
    }
}
