package com.ontu.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.ontu.dsp.OntuNativeEngine
import java.nio.ByteBuffer
import kotlin.math.ceil

/**
 * Media3 AudioProcessor bridging ExoPlayer decoded PCM directly into ONTU's C++20 FP64 DSP engine.
 *
 * Bypasses Android's low-precision 48kHz mixer resampling by upsampling in FP64 directly to
 * the negotiated Bluetooth LDAC target rate (default 96,000 Hz for Sony WH-H800) and outputting
 * 32-bit float PCM directly to Media3's AudioTrack sink. Works identically for local Hi-Res music
 * (FLAC/WAV/ALAC) and local videos (MP4/MKV) while preserving Media3 A/V synchronization.
 */
@UnstableApi
class OntuDspAudioProcessor(
    private val targetOutputRateProvider: () -> Int = { 96000 },
    private val onInputFormatDetected: (sampleRate: Int, channelCount: Int, encoding: Int) -> Unit = { _, _, _ -> }
) : BaseAudioProcessor() {

    private var inSampleRate = 48000
    private var outSampleRate = 96000
    private var inChannels = 2
    private var inEncoding = C.ENCODING_PCM_16BIT

    private var inFloatScratch = FloatArray(8192 * 2)
    private var outFloatScratch = FloatArray(32768 * 2)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.channelCount !in 1..2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val supportedEncoding = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_32BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (!supportedEncoding) {
            return AudioProcessor.AudioFormat.NOT_SET
        }

        inSampleRate = inputAudioFormat.sampleRate
        inChannels = inputAudioFormat.channelCount
        inEncoding = inputAudioFormat.encoding
        outSampleRate = targetOutputRateProvider().coerceIn(44100, 192000)

        OntuNativeEngine.initialize(inSampleRate, outSampleRate)
        onInputFormatDetected(inSampleRate, inChannels, inEncoding)

        return AudioProcessor.AudioFormat(outSampleRate, 2, C.ENCODING_PCM_FLOAT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val bytesPerSample = when (inEncoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> return
        }
        val frameSize = bytesPerSample * inChannels
        val inFrames = remaining / frameSize
        if (inFrames <= 0) return

        if (inFloatScratch.size < inFrames * 2) {
            inFloatScratch = FloatArray(inFrames * 2)
        }

        for (i in 0 until inFrames) {
            val l = readSampleNormalized(inputBuffer, inEncoding)
            val r = if (inChannels == 2) readSampleNormalized(inputBuffer, inEncoding) else l
            inFloatScratch[i * 2] = l
            inFloatScratch[i * 2 + 1] = r
        }

        val maxOutFrames = ceil(inFrames.toDouble() * outSampleRate / inSampleRate).toInt() + 256
        if (outFloatScratch.size < maxOutFrames * 2) {
            outFloatScratch = FloatArray(maxOutFrames * 2)
        }

        val writtenFrames = OntuNativeEngine.processDirectFloat(
            inInterleaved = inFloatScratch,
            inFrames = inFrames,
            outInterleaved = outFloatScratch,
            maxOutFrames = maxOutFrames
        )

        if (writtenFrames > 0) {
            val outBytes = writtenFrames * 2 * 4
            val outBuf = replaceOutputBuffer(outBytes)
            for (i in 0 until writtenFrames * 2) {
                outBuf.putFloat(outFloatScratch[i])
            }
            outBuf.flip()
        }
    }

    private fun readSampleNormalized(buf: ByteBuffer, encoding: Int): Float {
        return when (encoding) {
            C.ENCODING_PCM_16BIT -> buf.short.toFloat() / 32768.0f
            C.ENCODING_PCM_24BIT -> {
                val b0 = buf.get().toInt() and 0xFF
                val b1 = buf.get().toInt() and 0xFF
                val b2 = buf.get().toInt() // sign-extended
                ((b2 shl 16) or (b1 shl 8) or b0).toFloat() / 8388608.0f
            }
            C.ENCODING_PCM_32BIT -> buf.int.toFloat() / 2147483648.0f
            C.ENCODING_PCM_FLOAT -> buf.float
            else -> 0.0f
        }
    }
}
