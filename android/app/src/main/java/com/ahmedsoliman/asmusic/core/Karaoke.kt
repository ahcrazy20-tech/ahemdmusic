package com.ahmedsoliman.asmusic.core

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer

/**
 * Karaoke: removes the lead vocal while the song plays.
 *
 * Most studio mixes put the singer dead centre (same in both speakers). [CenterCut]
 * finds that shared part frequency by frequency and takes it out, leaving the bass and
 * the stereo instruments. Works on any stereo track, local or streamed, with nothing to
 * download; mono recordings and songs with wide reverb on the voice keep some vocal.
 */
object Karaoke {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on

    @androidx.annotation.OptIn(UnstableApi::class)
    val processor = VocalRemover()
    /** The second player used while two songs blend needs its own. */
    @androidx.annotation.OptIn(UnstableApi::class)
    val tailProcessor = VocalRemover()

    @androidx.annotation.OptIn(UnstableApi::class)
    fun set(enabled: Boolean) {
        _on.value = enabled
        processor.enabled = enabled
        tailProcessor.enabled = enabled
    }

    fun toggle() = set(!_on.value)
}

@UnstableApi
class VocalRemover : BaseAudioProcessor() {

    @Volatile var enabled = false

    private var cut: CenterCut? = null
    private var wasOn = false
    private var rate = 44_100

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Only plain 16-bit stereo is touched; everything else passes straight through.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        cut = null                     // built for the new sample rate when first needed
        rate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val on = enabled
        if (!on) {
            out.put(inputBuffer)
        } else {
            val c = cut ?: CenterCut(rate).also { cut = it }
            if (!wasOn) c.reset()
            while (inputBuffer.remaining() >= 4) {
                c.push(inputBuffer.short.toFloat(), inputBuffer.short.toFloat())
                // the voice was often the loudest part: a little make-up level
                out.putShort((c.left * 1.2f).coerceIn(-32768f, 32767f).toInt().toShort())
                out.putShort((c.right * 1.2f).coerceIn(-32768f, 32767f).toInt().toShort())
            }
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        }
        wasOn = on
        out.flip()
    }

    override fun onFlush() {
        cut?.reset()
    }

    override fun onReset() {
        cut?.reset()
    }
}
