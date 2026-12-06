package photosort.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import kotlin.math.sqrt

/**
 * Runs the MobileCLIP-S0 vision model. Works with both the desktop
 * `onnxruntime` and `onnxruntime-android` packages, which share this API.
 */
class ClipEmbedder(modelBytes: ByteArray, threads: Int = 4) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        modelBytes,
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        },
    )

    /** Returns the L2-normalized 512-dim embedding of ARGB pixels. */
    fun embed(argb: IntArray, width: Int, height: Int): FloatArray =
        embedTensor(ImagePreprocessor.toTensor(argb, width, height))

    fun embedTensor(chw: FloatArray): FloatArray {
        val size = ImagePreprocessor.SIZE.toLong()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(chw), longArrayOf(1, 3, size, size)).use { input ->
            session.run(mapOf("pixel_values" to input)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val out = (result.get(0).value as Array<FloatArray>)[0]
                return normalize(out)
            }
        }
    }

    override fun close() = session.close()

    companion object {
        const val DIM = 512

        fun normalize(v: FloatArray): FloatArray {
            var s = 0.0
            for (x in v) s += x * x
            val n = sqrt(s).toFloat().takeIf { it > 0f } ?: 1f
            return FloatArray(v.size) { v[it] / n }
        }

        fun dot(a: FloatArray, b: FloatArray): Float {
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return s
        }
    }
}
