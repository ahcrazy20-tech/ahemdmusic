package com.ahmedsoliman.asmusic.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Runs the Arabic speech network for [WordEar] ("Nawah-ASR-60M-Max-Arabic" by oddadmix, fetched
 * from its author's page by [WordSync]). [dir] holds its files. Not for two threads at once.
 */
class WordNet(dir: File, threads: Int) : WordEar.Net, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val opened = ArrayList<OrtSession>()
    private fun open(f: File, n: Int): OrtSession {
        val o = OrtSession.SessionOptions()
        o.setIntraOpNumThreads(n)
        o.setCPUArenaAllocator(false); o.setMemoryPatternOptimization(false)
        return env.createSession(f.path, o).also { opened += it }
    }
    private val encoder: OrtSession; private val decoder: OrtSession; private val joiner: OrtSession

    init {
        try {
            encoder = open(File(dir, ENCODER), threads); decoder = open(File(dir, DECODER), 1); joiner = open(File(dir, JOINER), 1)
        } catch (t: Throwable) { close(); throw t }
    }

    private fun floats(v: FloatArray, vararg shape: Long) = OnnxTensor.createTensor(env, FloatBuffer.wrap(v), shape)
    private fun read(t: Any?): FloatArray = (t as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } }

    override fun hear(mel: FloatArray, frames: Int): Array<FloatArray> =
        floats(mel, 1, WordEar.MEL.toLong(), frames.toLong()).use { x ->
            encoder.run(mapOf("features" to x)).use { r ->
                val all = read(r[0]); val n = all.size / WIDTH
                Array(n) { all.copyOfRange(it * WIDTH, (it + 1) * WIDTH) }
            }
        }

    override fun after(token: Int, before: WordEar.Net.After?): WordEar.Net.After =
        OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(token.toLong())), longArrayOf(1, 1)).use { k ->
            floats(before?.h ?: FloatArray(640), 2, 1, 320).use { h ->
                floats(before?.c ?: FloatArray(640), 2, 1, 320).use { c ->
                    decoder.run(mapOf("token" to k, "h" to h, "c" to c)).use { r -> WordEar.Net.After(read(r[0]), read(r[1]), read(r[2])) }
                }
            }
        }

    override fun score(heard: FloatArray, pred: FloatArray): FloatArray =
        floats(heard, 1, WIDTH.toLong()).use { e -> floats(pred, 1, WIDTH.toLong()).use { p -> joiner.run(mapOf("enc" to e, "pred" to p)).use { r -> read(r[0]) } } }

    override fun close() { opened.forEach { runCatching { it.close() } }; opened.clear() }

    companion object {
        const val ENCODER = "encoder.int8.onnx"; const val DECODER = "decoder.onnx"; const val JOINER = "joiner.onnx"; const val PIECES = "tokenizer_bpe1024.json"
        private const val WIDTH = 384

        /** The network's own list of word pieces. */
        fun pieces(json: String): Bpe {
            val m = org.json.JSONObject(json).getJSONObject("model")
            val v = m.getJSONObject("vocab"); val names = arrayOfNulls<String>(v.length())
            v.keys().forEach { names[v.getInt(it)] = it }
            val g = m.getJSONArray("merges")
            return Bpe(names.map { it ?: "<unk>" }, (0 until g.length()).map { i ->
                g.optJSONArray(i)?.let { it.getString(0) to it.getString(1) } ?: g.getString(i).split(' ', limit = 2).let { it[0] to it[1] }
            })
        }
    }
}
