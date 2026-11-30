package com.examprep.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic cases modelled on what MedGemma produced in experiments E1/E2 (tools/medgemma_e1.py). */
class AiMcqTest {
    private val passage = "The axillary nerve supplies the deltoid and teres minor muscles. " +
        "It arises from the posterior cord of the brachial plexus and winds around the surgical neck of the humerus. " +
        "Fracture of the surgical neck can injure it, causing loss of shoulder abduction beyond 15 degrees."

    private fun gen(
        question: String = "A patient with a fracture of the surgical neck of the humerus cannot abduct the shoulder. Which nerve is injured?",
        correct: String = "Axillary nerve",
        wrong: List<String> = listOf("Radial nerve", "Musculocutaneous nerve", "Suprascapular nerve"),
        source: String = "Fracture of the surgical neck can injure it, causing loss of shoulder abduction beyond 15 degrees.",
    ) = AiMcq.Generated(source, question, correct, wrong, "The axillary nerve winds around the surgical neck.")

    private fun checks(g: AiMcq.Generated, selfAnswer: String? = null, existing: List<String> = emptyList()): AiMcq.Checks {
        val m = AiMcq.toMcq(g, seed = 7)
        val self = AiMcq.SelfCheck(selfAnswer ?: AiMcq.LETTERS[m.answerIndex].toString())
        return AiMcq.check(m, passage, existing, self)
    }

    @Test
    fun shuffleKeepsTheKeyOnTheCorrectAnswer() {
        val g = gen()
        repeat(20) { seed ->
            val m = AiMcq.toMcq(g, seed)
            assertEquals("Axillary nerve", m.options[m.answerIndex])
            assertEquals(4, m.options.toSet().size)
        }
    }

    @Test
    fun goodQuestionPasses() {
        assertTrue(checks(gen()).pass)
    }

    @Test
    fun parsesModelJson() {
        val g = AiMcq.parseGenerated(
            """{"source_sentence":"x","question":"q?","correct_answer":"a","wrong_options":["b","c","d"],"explanation":"e"}""",
        )
        assertNotNull(g)
        assertEquals(listOf("b", "c", "d"), g!!.wrongOptions)
    }

    @Test
    fun giveawaysFailStructure() {
        // The answer is already in the question ("…component of the diaphysis? → diaphysis").
        assertFalse(checks(gen(question = "Which nerve, the axillary nerve, supplies the deltoid?")).structure)
        // The proof sentence pasted in as the answer: far longer than the wrong options.
        assertFalse(checks(gen(correct = "It arises from the posterior cord of the brachial plexus and winds around the surgical neck of the humerus to reach the deltoid muscle")).structure)
        // Identical options.
        assertFalse(checks(gen(wrong = listOf("Radial nerve", "Radial nerve", "Ulnar nerve"))).structure)
        // Leaks the method.
        assertFalse(checks(gen(question = "According to the passage, which nerve is injured in a surgical neck fracture?")).structure)
    }

    @Test
    fun inventedNumbersFailButAgesOnlyWarn() {
        assertFalse(checks(gen(question = "After a surgical neck fracture, abduction is lost beyond 40 degrees. Which nerve is injured?")).supported)
        val withAge = gen(question = "A 70-year-old falls and fractures the surgical neck of the humerus. Which nerve is at risk?")
        assertTrue(checks(withAge).pass)
        assertEquals(listOf("Age 70 isn't in the source: check it fits"), AiMcq.ageWarnings(AiMcq.toMcq(withAge, 7), passage))
    }

    @Test
    fun ungroundedProofCopiesAndSelfCheckMismatchFail() {
        assertFalse(checks(gen(source = "The radial nerve supplies the triceps and wrist extensors.")).grounded)
        val stem = "A patient with a fracture of the surgical neck of the humerus cannot abduct the shoulder. Which nerve is injured?"
        assertFalse(checks(gen(), existing = listOf(stem)).novel)
        val m = AiMcq.toMcq(gen(), 7)
        val wrongLetter = AiMcq.LETTERS[(m.answerIndex + 1) % 4].toString()
        assertFalse(checks(gen(), selfAnswer = wrongLetter).selfCheck)
    }
}
