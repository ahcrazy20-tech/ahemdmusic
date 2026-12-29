package com.ahmedsoliman.asmusic.core

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/** The surround sound of the player ([Surround]): the singer in front, the band around you. Works on any song, online ones too. */
@androidx.annotation.OptIn(UnstableApi::class)
object Stage {
    val processor = StageProcessor()
    /** The second player used while two songs blend needs its own. */
    val tailProcessor = StageProcessor()
    @Volatile var depth = 1f
    fun set(on: Boolean) { processor.enabled = on; tailProcessor.enabled = on }
}

@UnstableApi
class StageProcessor : BaseAudioProcessor() {
    @Volatile var enabled = false
    private var stage: Surround? = null
    private var wasOn = false
    private var rate = 44_100

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) return AudioProcessor.AudioFormat.NOT_SET
        stage = null
        rate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val depth = Stage.depth
        val on = enabled && depth > 0f
        if (!on) out.put(inputBuffer)
        else {
            val s = stage ?: Surround(rate).also { stage = it }
            if (!wasOn) s.reset()
            while (inputBuffer.remaining() >= 4) {
                val left = inputBuffer.short / 32768f
                val right = inputBuffer.short / 32768f
                s.push(left, right)
                out.putShort(((left + (VoiceMix.soft(s.left) - left) * depth) * 32767f).toInt().toShort())
                out.putShort(((right + (VoiceMix.soft(s.right) - right) * depth) * 32767f).toInt().toShort())
            }
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        }
        wasOn = on
        out.flip()
    }

    override fun onFlush() { stage?.reset() }
    override fun onReset() { stage?.reset() }
}
