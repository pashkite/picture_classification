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
    /** Probability of [guess] (zero-shot) or share of neighbor votes (examples). */
    val confidence: Float,
    val source: Source,
    /** Cosine similarity to the closest labeled example, or null without examples. */
    val nearestExample: Float?,
) {
    enum class Source { EXAMPLES, PROMPTS }
}

/**
 * Picks a category for an image embedding.
 *
 * 1. If labeled examples are close enough (cosine ≥ [exampleThreshold]),
 *    the [k] nearest of those vote.
 * 2. Otherwise compare with the prompt embeddings: softmax over
 *    100 × cosine. Below [promptThreshold] the photo stays unsorted.
 *
 * Thresholds are starting values; the scan log reports the distributions so
 * they can be tuned on real photos.
 */
class ImageClassifier(
    private val prompts: PromptBank,
    private val examples: List<LabeledExample> = emptyList(),
    private val k: Int = 5,
    private val exampleThreshold: Float = 0.80f,
    private val promptThreshold: Float = 0.60f,
) {
    fun classify(embedding: FloatArray, excludeId: Long? = null): Prediction {
        val neighbors = examples.asSequence()
            .filter { it.id != excludeId }
            .map { it to ClipEmbedder.dot(it.embedding, embedding) }
            .sortedByDescending { it.second }
            .take(k)
            .toList()
        val nearest = neighbors.firstOrNull()?.second
        val close = neighbors.filter { it.second >= exampleThreshold }
        if (close.isNotEmpty()) {
            val votes = close.groupBy { it.first.category }.mapValues { (_, v) -> v.sumOf { it.second.toDouble() } }
            val (best, weight) = votes.maxBy { it.value }
            val share = (weight / votes.values.sum()).toFloat()
            return Prediction(best, best, share, Prediction.Source.EXAMPLES, nearest)
        }
        val (guess, p) = zeroShot(embedding).maxBy { it.value }
        val category = if (p >= promptThreshold) guess else Category.UNSORTED
        return Prediction(category, guess, p, Prediction.Source.PROMPTS, nearest)
    }

    /** Softmax over the prompt categories, CLIP's usual logit scale of 100. */
    fun zeroShot(embedding: FloatArray): Map<Category, Float> {
        val logits = prompts.embeddings.mapValues { (_, t) -> 100f * ClipEmbedder.dot(t, embedding) }
        val max = logits.values.max()
        val exps = logits.mapValues { exp((it.value - max).toDouble()) }
        val total = exps.values.sum()
        return exps.mapValues { (it.value / total).toFloat() }
    }
}

/** Accuracy on the photos the user labeled, each judged without itself. */
data class Evaluation(
    val labeled: Int,
    /** Zero-shot (prompts only) guess matched the label. */
    val promptCorrect: Int,
    /** Full classifier (examples, then prompts) put it in the right category. */
    val combinedCorrect: Int,
    /** Full classifier left it unsorted. */
    val combinedUnsorted: Int,
    /** label -> guess -> count, for the full classifier. */
    val confusion: Map<Category, Map<Category, Int>>,
) {
    companion object {
        fun run(prompts: PromptBank, examples: List<LabeledExample>): Evaluation {
            val promptOnly = ImageClassifier(prompts)
            val full = ImageClassifier(prompts, examples)
            var promptCorrect = 0
            var combinedCorrect = 0
            var unsorted = 0
            val confusion = mutableMapOf<Category, MutableMap<Category, Int>>()
            for (e in examples) {
                if (promptOnly.classify(e.embedding).guess == e.category) promptCorrect++
                val p = full.classify(e.embedding, excludeId = e.id)
                when (p.category) {
                    e.category -> combinedCorrect++
                    Category.UNSORTED -> unsorted++
                    else -> {}
                }
                confusion.getOrPut(e.category) { mutableMapOf() }.merge(p.category, 1, Int::plus)
            }
            return Evaluation(examples.size, promptCorrect, combinedCorrect, unsorted, confusion)
        }
    }
}
