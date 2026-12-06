package photosort.app

import android.content.Context
import android.os.Process
import android.os.SystemClock
import photosort.core.ClipEmbedder
import photosort.core.ImagePreprocessor
import kotlin.random.Random

/**
 * Times the model with several thread / backend settings on a fixed input,
 * so the log shows which setting is fastest on this phone. Takes a few seconds.
 */
object SpeedTest {
    private const val RUNS = 4

    fun run(context: Context): String {
        val bytes = context.assets.open(EmbeddingWorker.MODEL_ASSET).use { it.readBytes() }
        val rnd = Random(1)
        val tensor = FloatArray(3 * ImagePreprocessor.SIZE * ImagePreprocessor.SIZE) { rnd.nextFloat() }
        val cores = Runtime.getRuntime().availableProcessors()
        val configs = buildList {
            add(false to 1); add(false to 4); add(false to cores)
            add(true to 1); add(true to 4); add(true to cores)
        }.distinct()
        val lines = mutableListOf("cores: $cores, thread priority: ${Process.getThreadPriority(Process.myTid())}")
        for ((xnnpack, threads) in configs) {
            lines += runCatching {
                val t0 = SystemClock.elapsedRealtime()
                ClipEmbedder(bytes, threads, xnnpack).use { e ->
                    val t1 = SystemClock.elapsedRealtime()
                    e.embedTensor(tensor) // warm-up
                    val t2 = SystemClock.elapsedRealtime()
                    repeat(RUNS) { e.embedTensor(tensor) }
                    val t3 = SystemClock.elapsedRealtime()
                    "${e.backend} threads=$threads: ${(t3 - t2) / RUNS} ms/run (first ${t2 - t1} ms, load ${t1 - t0} ms)"
                }
            }.getOrElse { "xnnpack=$xnnpack threads=$threads: failed ${it.message}" }
        }
        val prep = run {
            val argb = IntArray(512 * 384) { rnd.nextInt() }
            val t0 = SystemClock.elapsedRealtime()
            repeat(RUNS) { ImagePreprocessor.toTensor(argb, 512, 384) }
            (SystemClock.elapsedRealtime() - t0) / RUNS
        }
        lines += "preprocess 512x384: $prep ms"
        return lines.joinToString("\n")
    }
}
