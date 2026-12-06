package photosort.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageClassifierTest {
    private fun unit(vararg v: Float) = ClipEmbedder.normalize(floatArrayOf(*v))

    private val bank = PromptBank(
        mapOf(
            Category.PEOPLE to unit(1f, 0f, 0f, 0f),
            Category.FOOD to unit(0f, 1f, 0f, 0f),
            Category.PLACE to unit(0f, 0f, 1f, 0f),
        ),
    )

    @Test
    fun confidentPromptMatch() {
        val p = ImageClassifier(bank).classify(unit(0.3f, 0.05f, 0.05f, 0f))
        assertEquals(Category.PEOPLE, p.category)
        assertEquals(Prediction.Source.PROMPTS, p.source)
        assertNull(p.nearestExample)
    }

    @Test
    fun ambiguousStaysUnsorted() {
        val p = ImageClassifier(bank).classify(unit(1f, 1f, 0.99f, 0f))
        assertEquals(Category.UNSORTED, p.category)
        assertEquals(Category.PEOPLE, p.guess)
    }

    @Test
    fun examplesOutweighPromptsWhenWeighted() {
        // Looks a bit like PEOPLE by prompt, but sits right next to two FOOD examples.
        val examples = listOf(
            LabeledExample(1, Category.FOOD, unit(1f, 0.02f, 0f, 1f)),
            LabeledExample(2, Category.FOOD, unit(1f, 0.03f, 0f, 1f)),
        )
        val x = unit(1f, 0.025f, 0f, 1f)
        assertEquals(Category.PEOPLE, ImageClassifier(bank, examples).classify(x).guess)
        val p = ImageClassifier(bank, examples, ExampleWeights(40f, 5f)).classify(x)
        assertEquals(Category.FOOD, p.category)
        assertEquals(Prediction.Source.EXAMPLES, p.source)
        assertTrue(p.nearestExample!! > 0.99f)
    }

    @Test
    fun categoryWithoutPromptOnlyThroughExamples() {
        val x = unit(0f, 0f, 0.2f, 1f)
        assertEquals(Category.PLACE, ImageClassifier(bank).classify(x).guess)
        val examples = listOf(
            LabeledExample(1, Category.AI_GENERATED, unit(0f, 0f, 0.2f, 1f)),
            LabeledExample(2, Category.AI_GENERATED, unit(0f, 0f, 0.21f, 1f)),
        )
        assertEquals(Category.AI_GENERATED, ImageClassifier(bank, examples, ExampleWeights(40f, 5f)).classify(x).guess)
    }

    @Test
    fun tuningPicksWeightsThatFitTheLabels() {
        // Two clusters whose labels disagree with the prompts.
        val examples = (0 until 4).map { LabeledExample(it.toLong(), Category.FOOD, unit(1f, 0.01f * it, 0f, 1f)) } +
            (4 until 8).map { LabeledExample(it.toLong(), Category.PLACE, unit(0.01f * it, 1f, 0f, -1f)) }
        assertEquals(0, ExampleTuning.looCorrect(bank, examples, ExampleWeights.PROMPTS_ONLY))
        val w = ExampleTuning.tune(bank, examples)
        assertTrue(w.alpha > 0f)
        val e = Evaluation.run(bank, examples, w)
        assertEquals(8, e.labeled)
        assertEquals(0, e.promptCorrect)
        assertEquals(8, e.combinedCorrect)
    }

    @Test
    fun loadsBundledPrompts() {
        val bank = PromptBank.load()
        assertTrue(Category.AI_GENERATED !in bank.embeddings, "AI_GENERATED is examples-only")
        assertEquals(7, bank.embeddings.size)
        bank.embeddings.values.forEach { assertEquals(ClipEmbedder.DIM, it.size) }
    }
}
