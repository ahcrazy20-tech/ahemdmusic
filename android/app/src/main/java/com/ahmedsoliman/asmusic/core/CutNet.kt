package com.ahmedsoliman.asmusic.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Runs one of the networks that take something out of a song, for [StemCutter]. */
class CutNet(ctx: Context, file: File, private val cut: StemCutter.Cut) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val input: FloatBuffer = ByteBuffer.allocateDirect(4 * StemCutter.BINS * cut.frames * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val output = FloatArray(4 * StemCutter.BINS * cut.frames)

    init {
        val mem = ActivityManager.MemoryInfo().also { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        if (mem.availMem < 700L * 1024 * 1024) throw OutOfMemoryError("only ${mem.availMem shr 20} MB free")
        val o = OrtSession.SessionOptions()
        // the fast cores only; the slow ones would hold the others up
        o.setIntraOpNumThreads(NetFile.threads())
        // half the memory for a few percent of the speed
        o.setCPUArenaAllocator(false); o.setMemoryPatternOptimization(false)
        session = env.createSession(file.path, o)
    }

    fun run(spec: FloatArray): FloatArray {
        input.clear(); input.put(spec); input.flip()
        OnnxTensor.createTensor(env, input, longArrayOf(1, 4, StemCutter.BINS.toLong(), cut.frames.toLong())).use { t ->
            session.run(mapOf("input" to t)).use { r -> (r[0] as OnnxTensor).floatBuffer.get(output) }
        }
        return output
    }

    override fun close() { runCatching { session.close() } }
}
