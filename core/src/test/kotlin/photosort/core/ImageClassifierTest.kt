package photosort.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageClassifierTest {
    private fun unit(vararg v: Float) = ClipEmbedder.normalize(floatArrayOf(*v))

    private val bank = PromptBank(
        mapOf(
            Category.PEOPLE to unit(1f, 0f, 0f),
            Category.FOOD to unit(0f, 1f, 0f),
            Category.PLACE to unit(0f, 0f, 1f),
        ),
    )

    @Test
    fun confidentPromptMatch() {
        val p = ImageClassifier(bank).classify(unit(0.3f, 0.05f, 0.05f))
        assertEquals(Category.PEOPLE, p.category)
        assertEquals(Prediction.Source.PROMPTS, p.source)
        assertNull(p.nearestExample)
    }

    @Test
    fun ambiguousStaysUnsorted() {
        val p = ImageClassifier(bank).classify(unit(1f, 1f, 0.99f))
        assertEquals(Category.UNSORTED, p.category)
        assertEquals(Category.PEOPLE, p.guess)
    }

    @Test
    fun closeExamplesWin() {
        val examples = listOf(
            LabeledExample(1, Category.FOOD, unit(1f, 0.05f, 0f)),
            LabeledExample(2, Category.FOOD, unit(1f, 0.08f, 0f)),
            LabeledExample(3, Category.PLACE, unit(0f, 0f, 1f)),
        )
        val p = ImageClassifier(bank, examples).classify(unit(1f, 0.06f, 0f))
        assertEquals(Category.FOOD, p.category)
        assertEquals(Prediction.Source.EXAMPLES, p.source)
        assertTrue(p.nearestExample!! > 0.99f)
    }

    @Test
    fun farExamplesFallBackToPrompts() {
        val examples = listOf(LabeledExample(1, Category.FOOD, unit(0f, 1f, 0f)))
        val p = ImageClassifier(bank, examples).classify(unit(1f, 0f, 0f))
        assertEquals(Prediction.Source.PROMPTS, p.source)
        assertEquals(Category.PEOPLE, p.category)
    }

    @Test
    fun evaluationLeavesEachExampleOut() {
        val examples = listOf(
            LabeledExample(1, Category.FOOD, unit(1f, 0.05f, 0f)),
            LabeledExample(2, Category.FOOD, unit(1f, 0.08f, 0f)),
            LabeledExample(3, Category.PLACE, unit(0f, 0f, 1f)),
        )
        val e = Evaluation.run(bank, examples)
        assertEquals(3, e.labeled)
        // Prompts alone call the two food photos PEOPLE; the place one is right.
        assertEquals(1, e.promptCorrect)
        // With examples, each food photo finds the other one.
        assertEquals(3, e.combinedCorrect)
    }

    @Test
    fun loadsBundledPrompts() {
        val bank = PromptBank.load()
        assertEquals(8, bank.embeddings.size)
        bank.embeddings.values.forEach { assertEquals(ClipEmbedder.DIM, it.size) }
    }
}
