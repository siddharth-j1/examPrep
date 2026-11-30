package com.examprep.parser

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class McqParserTest {
    private val json = Json { ignoreUnknownKeys = true }

    /** Output format of tools/parse_pyq.py (-o). */
    @Serializable
    private data class Expected(
        val number: Int,
        val page: Int,
        val stem: String,
        val options: List<String>,
        @SerialName("answer_idx") val answerIdx: Int?,
        val sections: Map<String, String>,
        val flags: List<String>,
    )

    private fun resource(name: String): String? =
        javaClass.classLoader.getResource("fixtures/$name")?.readText()

    /**
     * Parity with the Python prototype on a real PDF. Fixtures are generated locally by
     * `tools/parse_pyq.py NEETPG-2026.pdf -o …expected.json --dump-lines …lines.json` and are not
     * committed (copyrighted content), so the test is skipped when they're absent.
     */
    @Test
    fun neetpg2026_matchesPythonPrototype() {
        val linesJson = resource("neetpg2026.lines.json")
        val expectedJson = resource("neetpg2026.expected.json")
        assumeTrue("fixtures not present", linesJson != null && expectedJson != null)

        val lines = json.decodeFromString<List<TextLine>>(linesJson!!)
        val expected = json.decodeFromString<List<Expected>>(expectedJson!!)
        val result = McqParser.parse(LineCleaner.clean(lines, pageCount = 68))

        assertEquals(QuestionStyle.HEADER, result.style)
        assertEquals(expected.size, result.questions.size)
        expected.zip(result.questions).forEach { (e, q) ->
            val tag = "Q${e.number}"
            assertEquals(tag, e.number, q.number)
            assertEquals(tag, e.page, q.page)
            assertEquals(tag, e.stem, q.stem)
            assertEquals(tag, e.options, q.options)
            assertEquals(tag, e.answerIdx, q.answerIndex)
            assertEquals(tag, e.sections, q.sections)
            assertEquals(tag, e.flags, q.flags)
        }
    }

    private fun lines(vararg text: String) = text.mapIndexed { i, t -> TextLine(page = 1, y = 0.2f + i * 0.01f, text = t) }

    @Test
    fun bareNumbering_ignoresNumberedListsInsideExplanations() {
        val r = McqParser.parse(
            lines(
                "1. Which bone is the longest?",
                "(a) Femur", "(b) Tibia", "(c) Humerus", "(d) Fibula",
                "Ans: a",
                "Explanation:",
                "1. The femur is the longest bone.",
                "2. Tibia is second.",
                "2. Which nerve supplies the deltoid?",
                "a) Radial", "b) Axillary", "c) Ulnar", "d) Median",
                "Answer - (b)",
            ),
        )
        assertEquals(QuestionStyle.BARE, r.style)
        assertEquals(2, r.questions.size)
        val (q1, q2) = r.questions
        assertEquals(0, q1.answerIndex)
        assertEquals("1. The femur is the longest bone.\n2. Tibia is second.", q1.sections["explanation"])
        assertEquals(listOf("Radial", "Axillary", "Ulnar", "Median"), q2.options)
        assertEquals(1, q2.answerIndex)
        assertEquals(emptyList<String>(), q2.flags)
    }

    @Test
    fun multiLineStemAndOption_areJoined() {
        val r = McqParser.parse(
            lines(
                "Q1. A 30-year-old presents with", "polyuria and polydipsia.",
                "A. Diabetes", "insipidus", "B. SIADH", "C. Cushing", "D. Addison",
                "Correct option: A",
                "Q2. x", "A. a", "B. b", "Q3. y", "A. a", "B. b",
            ),
        )
        assertEquals(QuestionStyle.QDOT, r.style)
        val q = r.questions.first()
        assertEquals("A 30-year-old presents with polyuria and polydipsia.", q.stem)
        assertEquals("Diabetes insipidus", q.options[0])
        assertEquals(0, q.answerIndex)
        assertEquals(listOf("no_answer"), r.questions[1].flags)
    }

    @Test
    fun flags_imageQuestionsAndBadAnswers() {
        val r = McqParser.parse(lines("1. Identify the structure in the image shown", "(a) x", "(b) y", "Ans: d"))
        assertEquals(listOf("answer_out_of_range", "mentions_image"), r.questions.single().flags)
    }

    @Test
    fun cleaner_dropsRunningHeadersButKeepsRepeatedHeadings() {
        val pages = 10
        val raw = (1..pages).flatMap { p ->
            listOf(
                TextLine(p, 0.07f, "NEET PG 2026 / MEMORY-BASED REVISION"),
                TextLine(p, 0.2f + p * 0.05f, "Concept:"),
                TextLine(p, 0.5f, "body $p"),
            )
        }
        val cleaned = LineCleaner.clean(raw, pages)
        assertEquals(0, cleaned.count { it.text.startsWith("NEET PG") })
        assertEquals(pages, cleaned.count { it.text == "Concept:" })
    }
}
