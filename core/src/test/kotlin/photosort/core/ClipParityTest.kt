package photosort.core

import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** Checks the Kotlin pipeline against scripts/clip_ref.py (see make_parity_fixture.py). */
class ClipParityTest {
    private val expected = javaClass.getResource("/parity/expected.json")!!.readText()

    private fun numbers(key: String): List<Double> =
        Regex(""""$key": \[([^\]]*)]""").find(expected)!!.groupValues[1].split(',').map { it.trim().toDouble() }

    private fun pixels(): Triple<IntArray, Int, Int> {
        val img = ImageIO.read(javaClass.getResource("/parity/synthetic.png"))
        return Triple(img.getRGB(0, 0, img.width, img.height, null, 0, img.width), img.width, img.height)
    }

    @Test
    fun preprocessingMatchesPython() {
        val (argb, w, h) = pixels()
        val t = ImagePreprocessor.toTensor(argb, w, h)
        val n = ImagePreprocessor.SIZE * ImagePreprocessor.SIZE
        numbers("pixel_checksums").forEachIndexed { c, sum ->
            val mine = (0 until n).sumOf { t[c * n + it].toDouble() }
            // Within 0.5/255 per pixel on average.
            assertTrue(abs(mine - sum) / n < 0.5 / 255, "channel $c sum $mine vs $sum")
        }
        Regex(""""(\d),(\d+),(\d+)": ([0-9.eE-]+)""").findAll(expected).forEach { m ->
            val (c, y, x, v) = m.destructured
            val mine = t[c.toInt() * n + y.toInt() * ImagePreprocessor.SIZE + x.toInt()]
            assertTrue(abs(mine - v.toDouble()) <= 1.5 / 255, "pixel $c,$y,$x: $mine vs $v")
        }
    }

    @Test
    fun embeddingMatchesPython() {
        val model = File(System.getProperty("photosort.model") ?: "")
        if (!model.isFile) {
            println("SKIP embeddingMatchesPython: no model at $model (run scripts/fetch_models.sh)")
            return
        }
        val (argb, w, h) = pixels()
        val mine = ClipEmbedder(model.readBytes()).use { it.embed(argb, w, h) }
        val ref = numbers("embedding").map { it.toFloat() }.toFloatArray()
        val cos = ClipEmbedder.dot(mine, ref)
        println("parity cosine: $cos")
        assertTrue(cos > 0.995f, "cosine $cos")
    }
}
