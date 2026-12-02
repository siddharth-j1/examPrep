package com.examprep.parser

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Layouts the structure-based parser must handle without format-specific code. */
class ParserRobustnessTest {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private fun lines(vararg text: String) = text.mapIndexed { i, t -> TextLine(page = 1, y = 0.1f + i * 0.02f, text = t) }
    private fun parse(vararg text: String) = McqParser.parse(lines(*text)).questions

    // ------------------------------------------------------------ real PDF (fixture not committed)

    /**
     * NEET PG 2024 recall PDF: "Q.1." numbering, options "1.​ text" (with zero-width spaces), answers
     * written as option text ("Correct Answer: posterior tibial artery"), "Topic:" lines and subject
     * headings. Fixture: `tools/parse_pyq.py NEETPG-2024.pdf --dump-lines …/neetpg2024.lines.json`.
     */
    @Test
    fun neetpg2024_numericOptionsAndTextAnswers() {
        val text = javaClass.classLoader.getResource("fixtures/neetpg2024.lines.json")?.readText()
        assumeTrue("fixture not present", text != null)
        val raw = json.decodeFromString<List<TextLine>>(text!!)
        val qs = McqParser.parse(LineCleaner.clean(raw, raw.maxOf { it.page })).questions
        File("build/parsed-neetpg2024.json").writeText(json.encodeToString(qs))

        assertEquals((1..40).toList(), qs.map { it.number })
        qs.forEach { q -> assertEquals("Q${q.number} options ${q.options}", 4, q.options.size) }
        // Q28 is wrong in the PDF itself: options 3 and 4 are identical and the stated answer
        // ("Exstrophy bladder") is not among them. It must be flagged, not guessed.
        val unresolved = qs.filter { it.answerIndex == null }.map { it.number }
        assertEquals("unresolved answers", listOf(28), unresolved)
        val badFlags = qs.associate { it.number to it.flags.filter { f -> f != "mentions_image" } }.filterValues { it.isNotEmpty() }
        assertEquals("flags other than mentions_image", mapOf(28 to listOf("answer_unmatched", "duplicate_options")), badFlags)
        assertEquals("Exstrophy bladder", qs.single { it.number == 28 }.answerText)

        val byNo = qs.associateBy { it.number }
        assertEquals("EMLA can lead to hemoglobinemia.", byNo.getValue(1).options[1])
        assertEquals("typo in the PDF's answer still matches", 1, byNo.getValue(1).answerIndex)
        assertEquals(2, byNo.getValue(2).answerIndex)
        assertEquals(0, byNo.getValue(3).answerIndex)
        assertEquals("case-insensitive", 0, byNo.getValue(4).answerIndex)
        assertEquals(1, byNo.getValue(6).answerIndex)
        assertEquals("Local Anaesthetics", byNo.getValue(1).meta["topic"])
        assertEquals("Anesthesia", byNo.getValue(1).meta["subject"])
        assertEquals("Neuro Anatomy", byNo.getValue(3).meta["topic"])
        assertEquals("Anatomy", byNo.getValue(3).meta["subject"])
        assertEquals("Biochemistry", byNo.getValue(6).meta["subject"])
        assertEquals("A patient presents with no pulse, and the ECG shows the following rhythm. What is the next appropriate step?", byNo.getValue(2).stem)
        assertTrue("the closing note after Q40 is not an explanation", qs.all { it.sections.isEmpty() })
    }

    // ------------------------------------------------------------ option styles

    @Test
    fun numericOptions_withQNumbering() {
        val q = parse("Q.1. Longest bone?", "1. Femur", "2. Tibia", "3. Fibula", "4. Ulna", "Correct Answer: Femur").single()
        assertEquals(listOf("Femur", "Tibia", "Fibula", "Ulna"), q.options)
        assertEquals(0, q.answerIndex)
        assertEquals(emptyList<String>(), q.flags)
    }

    @Test
    fun inlineOptions_afterTheStem() {
        val q = parse("1. Which bone is the longest? (a) Femur (b) Tibia (c) Ulna (d) Fibula", "Ans. (a)").single()
        assertEquals("Which bone is the longest?", q.stem)
        assertEquals(listOf("Femur", "Tibia", "Ulna", "Fibula"), q.options)
        assertEquals(0, q.answerIndex)
    }

    @Test
    fun statementsInStem_thenLetterOptions() {
        val qs = parse(
            "1. Which of the following are true?",
            "1. Femur is long", "2. Ulna is lateral", "3. Tibia is medial",
            "(a) 1 and 2", "(b) 1 and 3", "(c) 2 and 3", "(d) All",
            "Ans: b",
            "2. Next question?",
            "(a) w", "(b) x", "(c) y", "(d) z",
            "Ans: d",
        )
        assertEquals(2, qs.size)
        assertEquals("Which of the following are true? 1. Femur is long 2. Ulna is lateral 3. Tibia is medial", qs[0].stem)
        assertEquals(listOf("1 and 2", "1 and 3", "2 and 3", "All"), qs[0].options)
        assertEquals(1, qs[0].answerIndex)
        assertEquals(3, qs[1].answerIndex)
    }

    @Test
    fun letterListInExplanation_isNotTakenAsOptions() {
        val q = parse(
            "Q1. Nerve of the deltoid?",
            "A. Radial", "B. Axillary", "C. Ulnar", "D. Median",
            "Answer: B",
            "Explanation:",
            "A. Radial supplies the triceps.", "B. Axillary supplies the deltoid.",
        ).single()
        assertEquals(listOf("Radial", "Axillary", "Ulnar", "Median"), q.options)
        assertEquals(1, q.answerIndex)
        assertEquals("A. Radial supplies the triceps.\nB. Axillary supplies the deltoid.", q.sections["explanation"])
    }

    @Test
    fun questionHeaderStyle_andOptionPrefix() {
        val q = parse("QUESTION 01 / 35", "Most common site of ectopic pregnancy?", "Option A: Ampulla", "Option B: Isthmus", "Option C: Ovary", "Option D: Cervix", "Correct option is A").single()
        assertEquals(1, q.number)
        assertEquals("Most common site of ectopic pregnancy?", q.stem)
        assertEquals(listOf("Ampulla", "Isthmus", "Ovary", "Cervix"), q.options)
        assertEquals(0, q.answerIndex)
    }

    @Test
    fun unnumberedQuestions_areFoundByTheirOptions() {
        val qs = McqParser.parse(
            listOf(
                TextLine(1, 0.10f, "Which bone is the longest?"),
                TextLine(1, 0.12f, "a) Femur"), TextLine(1, 0.14f, "b) Tibia"), TextLine(1, 0.16f, "c) Ulna"),
                TextLine(1, 0.18f, "Ans: a"),
                TextLine(1, 0.24f, "Which nerve supplies the deltoid?"),
                TextLine(1, 0.26f, "a) Radial"), TextLine(1, 0.28f, "b) Axillary"), TextLine(1, 0.30f, "c) Ulnar"),
                TextLine(1, 0.32f, "Ans: b"),
            ),
        ).questions
        assertEquals(listOf("Which bone is the longest?", "Which nerve supplies the deltoid?"), qs.map { it.stem })
        assertEquals(listOf(0, 1), qs.map { it.answerIndex })
    }

    // ------------------------------------------------------------ answers

    @Test
    fun answerText_isNotReadAsALetter() {
        // "EMLA…" starts with E, "B12…" with B: neither is an option letter.
        val q = parse("Q.1. Which is true?", "1. EMLA contains ropivacaine", "2. EMLA can lead to methemoglobinemia", "3. EMLA acts in 5 min", "Correct Answer: EMLA can lead to methemoglobinemia").single()
        assertEquals(1, q.answerIndex)
        assertEquals(emptyList<String>(), q.flags)
        val q2 = parse("Q.1. Deficiency causing SCDC?", "A. Folate", "B. B12 deficiency", "C. Iron", "Ans: B12 deficiency").single()
        assertEquals(1, q2.answerIndex)
    }

    @Test
    fun answerLetterThatContradictsItsText_isFlagged() {
        val q = parse("Q.1. Longest bone?", "a) Femur", "b) Tibia", "c) Ulna", "Ans: (c) Femur").single()
        assertEquals(0, q.answerIndex)
        assertTrue(q.flags.contains("answer_conflict"))
    }

    @Test
    fun answerOnTheNextLine_andWrappedAnswerText() {
        val q = parse("Q.1. Treatment?", "1. Defibrillate, check pulse and then perform CPR", "2. Cardioversion", "3. Defibrillate, perform CPR, and then check", "the pulse", "Correct Answer: Defibrillate, perform CPR, and then", "check the pulse").single()
        assertEquals("Defibrillate, perform CPR, and then check the pulse", q.options[2])
        assertEquals(2, q.answerIndex)
        val q2 = parse("Q.1. Longest?", "A. Femur", "B. Tibia", "Answer:", "B").single()
        assertEquals(1, q2.answerIndex)
    }

    @Test
    fun answerKeyTable_atTheEndOfEachChapter() {
        val qs = parse(
            "1. One?", "(a) p", "(b) q", "(c) r", "(d) s",
            "2. Two?", "(a) p", "(b) q", "(c) r", "(d) s",
            "3. Three?", "(a) p", "(b) q", "(c) r", "(d) s",
            "ANSWER KEY",
            "1-b 2-d 3-a",
            "1. Again one?", "(a) p", "(b) q", "(c) r", "(d) s",
            "2. Again two?", "(a) p", "(b) q", "(c) r", "(d) s",
            "3. Again three?", "(a) p", "(b) q", "(c) r", "(d) s",
            "Answers",
            "1. (c)", "2. (a)", "3. (b)",
        )
        assertEquals(6, qs.size)
        assertEquals(listOf(1, 3, 0, 2, 0, 1), qs.map { it.answerIndex })
        assertTrue(qs.all { it.sections.isEmpty() })
    }

    @Test
    fun unlabelledText_isAnExplanationOnlyWhenTheDocumentDoesItRegularly() {
        val regular = parse(
            "Q1. One?", "A. p", "B. q", "Ans: A", "Because p.",
            "Q2. Two?", "A. p", "B. q", "Ans: B", "Because q.",
        )
        assertEquals(listOf("Because p.", "Because q."), regular.map { it.sections["explanation"] })
        val oneOff = parse(
            "Q1. One?", "A. p", "B. q", "Ans: A",
            "Q2. Two?", "A. p", "B. q", "Ans: B",
            "Q3. Three?", "A. p", "B. q", "Ans: A",
            "Q4. Four?", "A. p", "B. q", "Ans: B",
            "Q5. Five?", "A. p", "B. q", "Ans: A",
            "For detailed explanations buy our full course.",
        )
        assertTrue(oneOff.all { it.sections.isEmpty() })
    }

    @Test
    fun boldOption_isTheAnswerWhenNothingElseSays() {
        val r = McqParser.parse(
            listOf(
                TextLine(1, 0.1f, "Q1. Longest bone?"),
                TextLine(1, 0.12f, "A. Femur", bold = true), TextLine(1, 0.14f, "B. Tibia"), TextLine(1, 0.16f, "C. Ulna"),
            ),
        )
        assertEquals(0, r.questions.single().answerIndex)
    }

    // ------------------------------------------------------------ things that are not markers

    @Test
    fun abbreviationsAndDecimals_areNotOptions() {
        val q = parse(
            "Q.1. Dose of adrenaline?",
            "e.g. in anaphylaxis",
            "1.5 mg is too much",
            "A. 0.5 mg IM", "B. 1 mg IV", "C. 5 mg IM", "D. 10 mg IV",
            "Ans: A",
        ).single()
        assertEquals("Dose of adrenaline? e.g. in anaphylaxis 1.5 mg is too much", q.stem)
        assertEquals(4, q.options.size)
        assertEquals(0, q.answerIndex)
    }

    @Test
    fun strayNumberInExplanation_doesNotStartAQuestion() {
        val qs = parse(
            "1. One?", "(a) p", "(b) q", "(c) r", "Ans: a",
            "Explanation: there are three reasons.",
            "1. The first reason",
            "2. Two?", "(a) p", "(b) q", "(c) r", "Ans: b",
        )
        assertEquals(listOf(1, 2), qs.map { it.number })
        assertEquals(emptyList<String>(), qs[0].flags)
    }

    // ------------------------------------------------------------ metadata, headings, pictures

    @Test
    fun topicAndSubjectHeadings_belongToTheNextQuestion() {
        val qs = McqParser.parse(
            listOf(
                TextLine(1, 0.10f, "Anatomy"),
                TextLine(1, 0.15f, "Topic: Upper limb"),
                TextLine(1, 0.18f, "Q.1. Deltoid nerve?"),
                TextLine(1, 0.20f, "1. Axillary"), TextLine(1, 0.22f, "2. Radial"),
                TextLine(1, 0.25f, "Correct Answer: Axillary"),
                TextLine(1, 0.30f, "Physiology"),
                TextLine(1, 0.35f, "Topic: Renal"),
                TextLine(1, 0.38f, "Q.2. GFR marker?"),
                TextLine(1, 0.40f, "1. Inulin"), TextLine(1, 0.42f, "2. Urea"),
                TextLine(1, 0.45f, "Correct Answer: Inulin"),
                TextLine(1, 0.50f, "Topic: Acid base"),
                TextLine(1, 0.53f, "Q.3. Normal pH?"),
                TextLine(1, 0.55f, "1. 7.4"), TextLine(1, 0.57f, "2. 6.8"),
                TextLine(1, 0.60f, "Correct Answer: 7.4"),
            ),
        ).questions
        assertEquals(listOf("Anatomy", "Physiology", "Physiology"), qs.map { it.meta["subject"] })
        assertEquals(listOf("Upper limb", "Renal", "Acid base"), qs.map { it.meta["topic"] })
        assertTrue(qs.all { it.sections.isEmpty() })
        assertEquals(listOf(0, 0, 0), qs.map { it.answerIndex })
    }

    @Test
    fun pictures_attachToTheQuestionTheySitIn_evenOnTheNextPage() {
        val qs = McqParser.parse(
            listOf(
                TextLine(1, 0.10f, "Q.1. Identify the nerve in the image"),
                TextLine(1, 0.12f, "", image = 0),
                TextLine(1, 0.50f, "1. Radial"), TextLine(1, 0.52f, "2. Ulnar"),
                TextLine(1, 0.55f, "Correct Answer: Radial"),
                TextLine(1, 0.60f, "Q.2. The ECG shows which rhythm?"),
                TextLine(2, 0.10f, "", image = 1),
                TextLine(2, 0.40f, "1. VF"), TextLine(2, 0.42f, "2. VT"),
                TextLine(2, 0.45f, "Correct Answer: VF"),
                TextLine(2, 0.50f, "Explanation: VF is chaotic."),
                TextLine(2, 0.52f, "", image = 2),
            ),
        ).questions
        assertEquals(listOf(listOf(0), listOf(1)), qs.map { it.images })
        assertEquals(listOf(2), qs[1].explanationImages)
        assertTrue("image found, so not flagged", qs.none { "mentions_image" in it.flags })
    }

    @Test
    fun region_coversQuestionToAnswer_inItsColumn() {
        val qs = McqParser.parse(
            listOf(
                TextLine(1, 0.10f, "Q.1. Longest bone?", x0 = 0.55f, x1 = 0.9f),
                TextLine(1, 0.12f, "A. Femur", x0 = 0.55f, x1 = 0.7f), TextLine(1, 0.14f, "B. Tibia", x0 = 0.55f, x1 = 0.7f),
                TextLine(1, 0.16f, "Ans: A", x0 = 0.55f, x1 = 0.65f),
                TextLine(1, 0.18f, "Explanation: femur.", x0 = 0.55f, x1 = 0.9f),
                TextLine(1, 0.50f, "Q.2. Next?", x0 = 0.55f, x1 = 0.9f),
                TextLine(1, 0.52f, "A. x", x0 = 0.55f, x1 = 0.7f), TextLine(1, 0.54f, "B. y", x0 = 0.55f, x1 = 0.7f),
                TextLine(2, 0.10f, "Answer: B", x0 = 0.55f, x1 = 0.7f),
            ),
        ).questions
        val q1 = qs[0]
        assertEquals(1, q1.endPage)
        assertEquals("ends where the explanation starts", 0.18f, q1.endY, 0.0001f)
        assertEquals(0.55f, q1.x0, 0.0001f)
        assertEquals(0.9f, q1.x1, 0.0001f)
        assertEquals("answer on the next page", 2, qs[1].endPage)
    }

    /**
     * NEET PG 2025 recall style: "Q." without numbers, the answer only in bold, pictures under the
     * options (sometimes on the next page), and numbered "Q1." questions later in the same PDF.
     */
    @Test
    fun unnumberedQuestions_boldAnswers_picturesAfterOptions_mixedNumbering() {
        val qs = McqParser.parse(
            listOf(
                TextLine(2, 0.09f, "Anatomy", bold = true),
                TextLine(2, 0.14f, "Q. The image below highlights the jugular foramen. Which does NOT pass through it?"),
                TextLine(2, 0.17f, "A. Hypoglossal nerve", bold = true), TextLine(2, 0.19f, "B. Accessory nerve"),
                TextLine(2, 0.21f, "C. Glossopharyngeal nerve"), TextLine(2, 0.23f, "D. Vagus nerve"),
                TextLine(2, 0.26f, "", image = 0),
                TextLine(2, 0.73f, "Q. The image shows a congenital cardiac defect. Which arch?"),
                TextLine(2, 0.77f, "A. Right 4th"), TextLine(2, 0.79f, "B. Left 6th", bold = true),
                TextLine(2, 0.81f, "C. Right 6th"), TextLine(2, 0.83f, "D. Left 4th"),
                TextLine(3, 0.09f, "", image = 1),
                TextLine(3, 0.57f, "Q. Which is NOT a component of the vagus nerve?"),
                TextLine(3, 0.61f, "A. GVA"), TextLine(3, 0.63f, "B. GSE", bold = true), TextLine(3, 0.65f, "C. GVE"), TextLine(3, 0.67f, "D. GSA"),
                TextLine(3, 0.90f, "", image = 2), // lecture slide explaining the answer: not a question picture
                TextLine(4, 0.38f, "Medicine", bold = true),
                TextLine(4, 0.41f, "Q1. Sodium corrected too fast. Next investigation?"),
                TextLine(4, 0.47f, "A. MRI Head", bold = true), TextLine(4, 0.49f, "B. LP"), TextLine(4, 0.51f, "C. BAER"), TextLine(4, 0.53f, "D. EEG"),
                TextLine(4, 0.84f, "Q2. Which is not seen in this patient?"),
                TextLine(4, 0.88f, "A. Murmur"), TextLine(4, 0.90f, "B. Stroke risk"), TextLine(4, 0.92f, "C. Absent a wave", bold = true), TextLine(4, 0.94f, "D. RHF"),
            ),
        ).questions
        assertEquals(5, qs.size)
        assertEquals(listOf(0, 1, 1, 0, 2), qs.map { it.answerIndex })
        assertEquals(listOf(listOf(0), listOf(1), emptyList(), emptyList(), emptyList()), qs.map { it.images })
        assertEquals(listOf(2), qs[2].explanationImages)
        assertEquals(listOf("Anatomy", "Anatomy", "Anatomy", "Medicine", "Medicine"), qs.map { it.meta["subject"] })
        assertEquals(listOf(1, 2, 3, 1, 2), qs.map { it.number })
        assertTrue(qs.all { it.flags.isEmpty() })
    }

    @Test
    fun optionsThatArePictures_keepTheirPictures() {
        // Pictures are placed at their bottom edge, so each comes right after the letter beside it.
        val q = McqParser.parse(
            listOf(
                TextLine(1, 0.48f, "Q. At point c what is the length tension relationship of sarcomere?"),
                TextLine(1, 0.70f, "", image = 0), // the graph with point c
                TextLine(1, 0.76f, "A."), TextLine(1, 0.77f, "", image = 1),
                TextLine(1, 0.83f, "B."), TextLine(1, 0.84f, "", image = 2),
                TextLine(1, 0.88f, "C.", bold = true), TextLine(1, 0.89f, "", image = 3),
                TextLine(2, 0.10f, "D."), TextLine(2, 0.13f, "", image = 4),
                TextLine(2, 0.50f, "Q. Next question?"),
                TextLine(2, 0.52f, "A. x", bold = true), TextLine(2, 0.54f, "B. y"),
            ),
        ).questions.first()
        assertEquals(listOf(0), q.images)
        assertEquals(listOf(listOf(1), listOf(2), listOf(3), listOf(4)), q.optionImages)
        assertEquals(2, q.answerIndex)
        assertEquals(emptyList<String>(), q.flags)
    }

    @Test
    fun colouredOrTickedOption_isTheAnswer_butNotWhenEverythingIsStyled() {
        val green = 0x1B8F3A
        val coloured = parse2(
            TextLine(1, 0.10f, "Q.1. Longest bone?"),
            TextLine(1, 0.12f, "a) Femur", color = green), TextLine(1, 0.14f, "b) Tibia"), TextLine(1, 0.16f, "c) Ulna"),
        )
        assertEquals(0, coloured.answerIndex)
        val ticked = parse("Q.1. Longest bone?", "a) Tibia", "b) Femur ✓", "c) Ulna").single()
        assertEquals(1, ticked.answerIndex)
        assertEquals("Femur", ticked.options[1])
        val allBold = parse2(
            TextLine(1, 0.10f, "Q.1. Longest bone?"),
            TextLine(1, 0.12f, "a) Femur", bold = true), TextLine(1, 0.14f, "b) Tibia", bold = true), TextLine(1, 0.16f, "c) Ulna", bold = true),
        )
        assertNull(allBold.answerIndex)
        assertEquals(listOf("no_answer"), allBold.flags)
    }

    private fun parse2(vararg l: TextLine) = McqParser.parse(l.toList()).questions.single()

    // ------------------------------------------------------------ text normalisation & layout

    @Test
    fun normaliser_foldsLookAlikesButKeepsScientificNotation() {
        assertEquals("(1) Femur", TextNormalizer.clean("① Femur"))
        assertEquals("A. fi", TextNormalizer.clean("Ａ. ﬁ"))
        assertEquals("1. EMLA", TextNormalizer.clean("1.​ EMLA"))
        assertEquals("Platelets 150×10⁹/L, 20 µg, 5 m²", TextNormalizer.clean("Platelets 150×10⁹/L, 20 µg, 5 m²"))
    }

    @Test
    fun fuzzy_matchesTyposButNotCloseCousins() {
        val opts = listOf("EMLA contains ropivacaine", "EMLA can lead to hemoglobinemia.", "EMLA contains 5% lignocaine")
        assertEquals(1, Fuzzy.bestOption("EMLA can lead to methemoglobinemia", opts)?.first)
        assertNull(Fuzzy.bestOption("Hypercalcemia", listOf("Hypocalcemia", "Hypercalcemia of malignancy", "Hypercalciuria")))
    }

    @Test
    fun readingOrder_twoColumnsReadLeftThenRight() {
        val page = mutableListOf(TextLine(1, 0.05f, "CHAPTER TITLE ACROSS THE PAGE", x0 = 0.2f, x1 = 0.8f))
        for (i in 0 until 10) {
            page += TextLine(1, 0.1f + i * 0.06f, "left $i", x0 = 0.08f, x1 = if (i % 3 == 2) 0.3f else 0.47f)
            page += TextLine(1, 0.1f + i * 0.06f + 0.01f, "right $i", x0 = 0.53f, x1 = if (i % 3 == 2) 0.7f else 0.92f)
        }
        val ordered = ReadingOrder.order(page.shuffled(java.util.Random(1))).map { it.text }
        assertEquals(listOf("CHAPTER TITLE ACROSS THE PAGE") + (0 until 10).map { "left $it" } + (0 until 10).map { "right $it" }, ordered)
    }

    @Test
    fun readingOrder_optionGridStaysRowByRow() {
        val page = mutableListOf<TextLine>()
        var y = 0.1f
        repeat(4) { q ->
            page += TextLine(1, y, "Q.${q + 1}. A fairly long question stem that runs across the page width", x0 = 0.08f, x1 = 0.9f); y += 0.03f
            page += TextLine(1, y, "(a) Femur", x0 = 0.08f, x1 = 0.2f); page += TextLine(1, y, "(b) Tibia", x0 = 0.55f, x1 = 0.65f); y += 0.03f
            page += TextLine(1, y, "(c) Ulna", x0 = 0.08f, x1 = 0.18f); page += TextLine(1, y, "(d) Fibula", x0 = 0.55f, x1 = 0.66f); y += 0.05f
        }
        val ordered = ReadingOrder.order(page.shuffled(java.util.Random(2))).map { it.text }
        assertEquals(page.map { it.text }, ordered)
    }

    @Test
    fun readingOrder_rejoinsAWordGapSplitRow() {
        val page = listOf(
            TextLine(1, 0.1f, "A patient presents", x0 = 0.08f, x1 = 0.4f),
            TextLine(1, 0.1f, "with fever", x0 = 0.43f, x1 = 0.6f),
        )
        assertEquals(listOf("A patient presents with fever"), ReadingOrder.order(page).map { it.text })
    }
}
