package com.ahmedsoliman.asmusic.core

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.exp

/**
 * Karaoke: removes the lead vocal while the song plays.
 *
 * Most studio mixes put the singer dead centre (same in both speakers), so
 * subtracting right from left cancels the voice. That also cancels the bass and
 * kick, which sit in the centre too, so the low end of the original is added back
 * through a low-pass filter. Works on any stereo track, local or streamed; mono
 * recordings and songs with wide reverb on the voice keep some vocal.
 */
object Karaoke {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on

    @androidx.annotation.OptIn(UnstableApi::class)
    val processor = VocalRemover()

    @androidx.annotation.OptIn(UnstableApi::class)
    fun set(enabled: Boolean) {
        _on.value = enabled
        processor.enabled = enabled
    }

    fun toggle() = set(!_on.value)
}

@UnstableApi
class VocalRemover : BaseAudioProcessor() {

    @Volatile var enabled = false

    private var alpha = 0.03f
    private var lowL = 0f
    private var lowR = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Only plain 16-bit stereo is touched; everything else passes straight through.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val rate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        alpha = (1.0 - exp(-2.0 * PI * 160.0 / rate)).toFloat()   // ~160 Hz low-pass
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        if (!enabled) {
            out.put(inputBuffer)
        } else {
            while (inputBuffer.remaining() >= 4) {
                val l = inputBuffer.short.toFloat()
                val r = inputBuffer.short.toFloat()
                lowL += alpha * (l - lowL)
                lowR += alpha * (r - lowR)
                val side = (l - r) * 0.5f
                // keep each channel's own bass so it isn't cancelled with the voice
                val outL = (side + lowL * 0.9f).coerceIn(-32768f, 32767f)
                val outR = (-side + lowR * 0.9f).coerceIn(-32768f, 32767f)
                out.putShort(outL.toInt().toShort())
                out.putShort(outR.toInt().toShort())
            }
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        }
        out.flip()
    }

    override fun onFlush() {
        lowL = 0f; lowR = 0f
    }

    override fun onReset() {
        lowL = 0f; lowR = 0f
    }
}
