package photosort.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Turns ARGB pixels into the MobileCLIP-S0 input: shortest edge resized to
 * 256 (bilinear, antialiased like Pillow), center crop 256x256, RGB scaled to
 * 0..1, no mean/std normalization, laid out as CHW.
 *
 * Matches scripts/clip_ref.py, which follows the model's
 * preprocessor_config.json.
 */
object ImagePreprocessor {
    const val SIZE = 256

    fun toTensor(argb: IntArray, width: Int, height: Int): FloatArray {
        require(argb.size == width * height) { "pixel count ${argb.size} != $width x $height" }
        val (nw, nh) = if (width <= height) {
            SIZE to (SIZE.toLong() * height / width).toInt()
        } else {
            (SIZE.toLong() * width / height).toInt() to SIZE
        }
        val channels = Array(3) { c ->
            FloatArray(width * height) { i -> ((argb[i] shr (16 - 8 * c)) and 0xFF).toFloat() }
        }
        val left = (nw - SIZE) / 2
        val top = (nh - SIZE) / 2
        val out = FloatArray(3 * SIZE * SIZE)
        for (c in 0 until 3) {
            val horizontal = resampleRows(channels[c], width, height, nw)
            val resized = resampleColumns(horizontal, nw, height, nh)
            val base = c * SIZE * SIZE
            for (y in 0 until SIZE) {
                val row = (y + top) * nw + left
                for (x in 0 until SIZE) {
                    out[base + y * SIZE + x] = resized[row + x] / 255f
                }
            }
        }
        return out
    }

    private class Coeffs(val start: IntArray, val count: IntArray, val weights: Array<FloatArray>)

    /** Pillow's precompute_coeffs with the bilinear (triangle) filter. */
    private fun coeffs(inSize: Int, outSize: Int): Coeffs {
        val scale = inSize.toDouble() / outSize
        val filterScale = max(scale, 1.0)
        val support = 1.0 * filterScale
        val start = IntArray(outSize)
        val count = IntArray(outSize)
        val weights = Array(outSize) { FloatArray(0) }
        for (xx in 0 until outSize) {
            val center = (xx + 0.5) * scale
            val xmin = max((center - support + 0.5).toInt(), 0)
            val xmax = min((center + support + 0.5).toInt(), inSize) - xmin
            val w = DoubleArray(xmax) { x ->
                val t = abs((x + xmin - center + 0.5) / filterScale)
                if (t < 1.0) 1.0 - t else 0.0
            }
            val total = w.sum()
            start[xx] = xmin
            count[xx] = xmax
            weights[xx] = FloatArray(xmax) { (if (total != 0.0) w[it] / total else 0.0).toFloat() }
        }
        return Coeffs(start, count, weights)
    }

    /** Pillow keeps 8-bit values between passes. */
    private fun clip8(v: Float): Float = floor(v + 0.5f).coerceIn(0f, 255f)

    private fun resampleRows(src: FloatArray, w: Int, h: Int, outW: Int): FloatArray {
        if (outW == w) return src
        val k = coeffs(w, outW)
        val out = FloatArray(outW * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until outW) {
                var sum = 0f
                val s = k.start[x]
                val ws = k.weights[x]
                for (i in 0 until k.count[x]) sum += src[row + s + i] * ws[i]
                out[y * outW + x] = clip8(sum)
            }
        }
        return out
    }

    private fun resampleColumns(src: FloatArray, w: Int, h: Int, outH: Int): FloatArray {
        if (outH == h) return src
        val k = coeffs(h, outH)
        val out = FloatArray(w * outH)
        for (y in 0 until outH) {
            val s = k.start[y]
            val ws = k.weights[y]
            for (x in 0 until w) {
                var sum = 0f
                for (i in 0 until k.count[y]) sum += src[(s + i) * w + x] * ws[i]
                out[y * w + x] = clip8(sum)
            }
        }
        return out
    }
}
