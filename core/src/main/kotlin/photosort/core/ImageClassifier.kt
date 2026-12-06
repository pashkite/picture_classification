package photosort.core

import kotlin.math.exp

/** Text embeddings per category, built by scripts/build_prompt_embeddings.py. */
class PromptBank(val embeddings: Map<Category, FloatArray>) {
    companion object {
        fun parse(tsv: String): PromptBank = PromptBank(
            tsv.lineSequence()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .associate { line ->
                    val (name, values) = line.split('\t', limit = 2)
                    Category.valueOf(name) to values.split(',').map { it.toFloat() }.toFloatArray()
                },
        )

        fun load(): PromptBank = parse(
            PromptBank::class.java.getResourceAsStream("/photosort/prompt_embeddings.tsv")!!
                .bufferedReader().use { it.readText() },
        )
    }
}

/** A photo the user put in a category; its embedding becomes an example. */
data class LabeledExample(val id: Long, val category: Category, val embedding: FloatArray)

data class Prediction(
    /** [Category.UNSORTED] when not confident. */
    val category: Category,
    /** The best guess even when [category] is UNSORTED. */
    val guess: Category,
    /** Softmax probability of [guess]. */
    val confidence: Float,
    /** EXAMPLES when the examples changed the answer from the prompts' one. */
    val source: Source,
    /** Cosine similarity to the closest labeled example, or null without examples. */
    val nearestExample: Float?,
) {
    enum class Source { EXAMPLES, PROMPTS }
}

/** How much the labeled examples count; see [ImageClassifier]. */
data class ExampleWeights(val alpha: Float, val beta: Float) {
    companion object {
        val PROMPTS_ONLY = ExampleWeights(0f, 1f)
    }
}

/**
 * Picks a category for an image embedding, in the manner of Tip-Adapter
 * (Zhang et al., 2022):
 *
 *     logit[c] = 100 · cos(image, prompt[c])
 *              + alpha · Σ over examples e of c: exp(−beta · (1 − cos(image, e)))
 *
 * Categories without a prompt (see scripts/prompts.json) start from the
 * lowest prompt logit, so only examples can lift them. The softmax of the
 * logits gives the confidence; below [threshold] the photo stays unsorted.
 * [ExampleTuning] picks alpha and beta from the user's labels.
 */
class ImageClassifier(
    private val prompts: PromptBank,
    private val examples: List<LabeledExample> = emptyList(),
    private val weights: ExampleWeights = ExampleWeights.PROMPTS_ONLY,
    private val threshold: Float = DEFAULT_THRESHOLD,
) {
    private val categories: List<Category> =
        (prompts.embeddings.keys + examples.map { it.category }).distinct().sortedBy { it.ordinal }

    fun classify(embedding: FloatArray, excludeId: Long? = null): Prediction {
        val promptLogits = promptLogits(embedding)
        val logits = promptLogits.copyOf()
        var nearest: Float? = null
        for (e in examples) {
            if (e.id == excludeId) continue
            val cos = ClipEmbedder.dot(e.embedding, embedding)
            if (nearest == null || cos > nearest) nearest = cos
            if (weights.alpha > 0f) {
                logits[categories.indexOf(e.category)] += weights.alpha * exp(-weights.beta * (1f - cos))
            }
        }
        val probs = softmax(logits)
        val best = probs.indices.maxBy { probs[it] }
        val promptBest = promptLogits.indices.maxBy { promptLogits[it] }
        val guess = categories[best]
        return Prediction(
            category = if (probs[best] >= threshold) guess else Category.UNSORTED,
            guess = guess,
            confidence = probs[best],
            source = if (best != promptBest) Prediction.Source.EXAMPLES else Prediction.Source.PROMPTS,
            nearestExample = nearest,
        )
    }

    private fun promptLogits(embedding: FloatArray): FloatArray {
        val known = prompts.embeddings.mapValues { (_, t) -> 100f * ClipEmbedder.dot(t, embedding) }
        val floor = known.values.minOrNull() ?: 0f
        return FloatArray(categories.size) { known[categories[it]] ?: floor }
    }

    companion object {
        const val DEFAULT_THRESHOLD = 0.5f

        fun softmax(logits: FloatArray): FloatArray {
            val max = logits.max()
            val exps = DoubleArray(logits.size) { exp((logits[it] - max).toDouble()) }
            val total = exps.sum()
            return FloatArray(logits.size) { (exps[it] / total).toFloat() }
        }
    }
}

/**
 * Chooses alpha and beta by leave-one-out accuracy on the user's labels:
 * each labeled photo is classified with the other labels as examples.
 */
object ExampleTuning {
    private val alphas = floatArrayOf(0f, 1f, 2f, 5f, 10f, 20f, 40f)
    private val betas = floatArrayOf(2f, 5f, 8f, 12f)

    fun tune(prompts: PromptBank, examples: List<LabeledExample>): ExampleWeights {
        if (examples.size < 2) return ExampleWeights(10f, 5f)
        var best = ExampleWeights.PROMPTS_ONLY
        var bestCorrect = looCorrect(prompts, examples, best)
        for (a in alphas) for (b in betas) {
            if (a == 0f) continue
            val w = ExampleWeights(a, b)
            val correct = looCorrect(prompts, examples, w)
            // Strictly better only, so ties keep the smaller alpha.
            if (correct > bestCorrect) {
                best = w
                bestCorrect = correct
            }
        }
        return best
    }

    fun looCorrect(prompts: PromptBank, examples: List<LabeledExample>, weights: ExampleWeights): Int {
        val c = ImageClassifier(prompts, examples, weights)
        return examples.count { c.classify(it.embedding, excludeId = it.id).guess == it.category }
    }
}

/** Accuracy on the photos the user labeled, each judged without itself. */
data class Evaluation(
    val labeled: Int,
    val weights: ExampleWeights,
    /** Best guess from prompts alone matched the label. */
    val promptCorrect: Int,
    /** Best guess with examples matched the label. */
    val combinedCorrect: Int,
    /** With examples, confident enough to be sorted (right or wrong). */
    val combinedSorted: Int,
    /** label -> shown category -> count, with examples and the threshold. */
    val confusion: Map<Category, Map<Category, Int>>,
) {
    companion object {
        fun run(prompts: PromptBank, examples: List<LabeledExample>, weights: ExampleWeights): Evaluation {
            val full = ImageClassifier(prompts, examples, weights)
            var correct = 0
            var sorted = 0
            val confusion = mutableMapOf<Category, MutableMap<Category, Int>>()
            for (e in examples) {
                val p = full.classify(e.embedding, excludeId = e.id)
                if (p.guess == e.category) correct++
                if (p.category != Category.UNSORTED) sorted++
                confusion.getOrPut(e.category) { mutableMapOf() }.merge(p.category, 1, Int::plus)
            }
            return Evaluation(
                labeled = examples.size,
                weights = weights,
                promptCorrect = ExampleTuning.looCorrect(prompts, examples, ExampleWeights.PROMPTS_ONLY),
                combinedCorrect = correct,
                combinedSorted = sorted,
                confusion = confusion,
            )
        }
    }
}
