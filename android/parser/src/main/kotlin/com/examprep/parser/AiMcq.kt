package com.examprep.parser

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/**
 * Writing MCQs with an on-device (or laptop) model, and the checks every AI question must pass
 * before it even reaches the review queue. Kotlin port of tools/medgemma_e1.py; keep them in step.
 *
 * Generation is evidence-first: the model copies a proof sentence from the passage, writes the
 * question about it, then gives the correct answer as text and three wrong options. Code shuffles
 * the options and sets the key, so the answer letter can never be mislabelled. The prompt never
 * shows an existing question from the same material (small models copy what they see).
 *
 * Checks:
 *  1. structure   4 distinct, non-empty options; no "all/none of the above"; the correct option is
 *                 not a giveaway (≤ 20 words, ≤ 2.5× the longest wrong option, not already in the question)
 *  2. grounded    the quoted proof sentence really is in the passage
 *  3. supported   the correct option's key words and every number in the question are in the passage
 *  4. novel       not a near-copy of any existing question (including the style examples)
 *  5. selfCheck   asked blind (no key) for the single best answer from the passage, the model picks the key
 * Passing all five only gets a question into the review queue; the student accepts or rejects it.
 */
object AiMcq {
    @Serializable
    data class Generated(
        @SerialName("source_sentence") val sourceSentence: String = "",
        val question: String,
        @SerialName("correct_answer") val correctAnswer: String,
        @SerialName("wrong_options") val wrongOptions: List<String>,
        val explanation: String = "",
    )

    /** A generated question with shuffled options. */
    data class Mcq(val question: String, val options: List<String>, val answerIndex: Int, val explanation: String, val sourceSentence: String)

    @Serializable
    data class SelfCheck(val answer: String = "")

    data class Checks(
        val structure: Boolean,
        val grounded: Boolean,
        val supported: Boolean,
        val novel: Boolean,
        val selfCheck: Boolean,
    ) {
        val pass: Boolean get() = structure && grounded && supported && novel && selfCheck
        val failed: List<String>
            get() = listOfNotNull(
                "structure".takeUnless { structure }, "grounded".takeUnless { grounded },
                "supported".takeUnless { supported }, "novel".takeUnless { novel }, "self-check".takeUnless { selfCheck },
            )
    }

    const val LETTERS = "ABCD"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** JSON schemas for constrained decoding (llama.cpp keeps the property order). */
    const val GENERATE_SCHEMA = """{"type":"object","properties":{"source_sentence":{"type":"string"},"question":{"type":"string"},"correct_answer":{"type":"string"},"wrong_options":{"type":"array","items":{"type":"string"},"minItems":3,"maxItems":3},"explanation":{"type":"string"}},"required":["source_sentence","question","correct_answer","wrong_options","explanation"]}"""
    const val CHECK_SCHEMA = """{"type":"object","properties":{"answer":{"type":"string","enum":["A","B","C","D"]}},"required":["answer"]}"""

    fun parseGenerated(text: String): Generated? = runCatching { json.decodeFromString<Generated>(text) }.getOrNull()
    fun parseSelfCheck(text: String): SelfCheck? = runCatching { json.decodeFromString<SelfCheck>(text) }.getOrNull()

    /** Shuffles correct + wrong options deterministically ([seed]) and records the key. */
    fun toMcq(g: Generated, seed: Int): Mcq {
        val opts = listOf(g.correctAnswer) + g.wrongOptions.take(3)
        val order = opts.indices.shuffled(Random(seed))
        return Mcq(g.question.trim(), order.map { opts[it].trim() }, order.indexOf(0), g.explanation.trim(), g.sourceSentence.trim())
    }

    fun formatMcq(stem: String, options: List<String>, answer: Int? = null): String = buildString {
        append("Q: ").append(stem)
        options.forEachIndexed { i, o -> append('\n').append(LETTERS[i]).append(") ").append(o) }
        if (answer != null && answer in LETTERS.indices) append("\nAnswer: ").append(LETTERS[answer])
    }

    /** [examples]: a few PYQs from the same folder, as (stem, options, answerIndex). */
    fun generatePrompt(examples: List<Triple<String, List<String>, Int>>, passage: String): String {
        val ex = examples.mapIndexed { i, (s, o, a) -> "Example ${i + 1}:\n" + formatMcq(s, o, a) }.joinToString("\n\n")
        return """You write single-best-answer MCQs for the NEET-PG medical entrance exam.

STYLE EXAMPLES (previous-year questions on OTHER topics: copy their style only, never their content):

$ex

TASK: write ONE new MCQ that tests a fact from the PASSAGE below.
1. "source_sentence": copy, word for word, one sentence from the PASSAGE that states a testable fact.
2. "question": a short clinical vignette or a direct question whose answer is that fact.
3. "correct_answer": the answer, as stated in the source sentence.
4. "wrong_options": three plausible but wrong answers of the same kind (other drugs, other nerves, other tests...); each must be wrong according to the passage.
5. "explanation": one or two sentences on why the answer is right.
Never use "All of the above" or "None of the above".

PASSAGE:
$passage"""
    }

    fun checkPrompt(passage: String, stem: String, options: List<String>): String =
        """Read the PASSAGE and answer the single-best-answer QUESTION using ONLY the passage. Reply with the letter of the one best option.

PASSAGE:
$passage

QUESTION:
${formatMcq(stem, options)}"""

    // ---------------------------------------------------------------- checks

    private val STOP = """a an the of in on at to for from by with and or but not no is are was were be been being this that these
those it its as which what who whom whose when where why how than then there their they them he she his her you your
we our i me my most more less least very also into over under after before during while about between both each
other such only same so can could may might must should would will shall do does did done has have had having
following true false correct incorrect best likely""".split(Regex("\\s+")).toSet()

    private val wordRx = Regex("""[a-z0-9]+(?:[.\-][a-z0-9]+)*""")
    private val numberRx = Regex("""\d+(?:\.\d+)?""")
    private val banned = Regex("""\b(all|none) of the above\b""", RegexOption.IGNORE_CASE)
    private val passageRef = Regex("""\b(according to|in|from|per) the (passage|text|source)\b""", RegexOption.IGNORE_CASE)
    private val age = Regex("""\b(\d{1,3})[- ](?:year|yr|month|week|day)s?[- ]old\b""", RegexOption.IGNORE_CASE)

    /** Patient ages not found in the passage: shown to the reviewer as "check it fits". */
    fun ageWarnings(m: Mcq, passage: String): List<String> =
        age.findAll(m.question).map { it.groupValues[1] }.distinct()
            .filter { it !in numbers(passage) }.map { "Age $it isn't in the source: check it fits" }.toList()

    fun words(text: String): List<String> = wordRx.findAll(text.lowercase()).map { it.value }.toList()
    fun contentWords(text: String): Set<String> =
        words(text).filter { it.length >= 3 && it !in STOP && !it.all(Char::isDigit) }.toSet()
    fun numbers(text: String): Set<String> = numberRx.findAll(text).map { it.value }.toSet()
    private fun wordCount(s: String) = s.trim().split(Regex("\\s+")).count { it.isNotEmpty() }

    /**
     * Runs checks 1–4 on [m] against [passage]; [existingStems] are questions it must not copy;
     * [selfCheck] is the model's blind answer (check 5), or null if it couldn't be parsed.
     */
    fun check(m: Mcq, passage: String, existingStems: List<String>, selfCheck: SelfCheck?): Checks {
        val opts = m.options
        val key = m.answerIndex
        val pw = words(passage).toSet()

        val structure = opts.size == 4 && key in 0..3 && m.question.isNotBlank() &&
            opts.all { it.isNotEmpty() } && opts.map { it.lowercase() }.toSet().size == 4 &&
            opts.none { banned.containsMatchIn(it) } && run {
                val keyLen = wordCount(opts[key])
                val longestWrong = opts.filterIndexed { i, _ -> i != key }.maxOf(::wordCount)
                keyLen <= 20 && keyLen <= 2.5 * maxOf(longestWrong, 2)
            } && run {
                val keyWords = contentWords(opts[key])
                keyWords.isEmpty() || !contentWords(m.question).containsAll(keyWords)
            } && !passageRef.containsMatchIn(m.question)

        val src = contentWords(m.sourceSentence)
        val grounded = src.isNotEmpty() && src.count { it in pw }.toFloat() / src.size >= 0.9f

        val supported = key in opts.indices && run {
            val ans = contentWords(opts[key])
            val ansOk = ans.isEmpty() || ans.count { it in pw }.toFloat() / ans.size >= 0.6f
            ansOk && numbers(passage).containsAll(numbers(age.replace(m.question, " ")) + numbers(opts[key]))
        }

        val a = contentWords(m.question)
        val novel = a.isEmpty() || existingStems.none { stem ->
            val b = contentWords(stem)
            (a intersect b).size.toFloat() / (a union b).size >= 0.5f
        }

        val selfOk = key in 0..3 && selfCheck?.answer?.trim()?.uppercase() == LETTERS[key].toString()
        return Checks(structure, grounded, supported, novel, selfOk)
    }
}
