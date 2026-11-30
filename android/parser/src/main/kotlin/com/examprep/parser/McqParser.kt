package com.examprep.parser

/**
 * Rule-based MCQ extractor. Kotlin port of tools/parse_pyq.py: keep the two in step, and
 * regenerate the test fixtures with the Python tool when the rules change.
 *
 * Reads cleaned lines (see [LineCleaner]) in order:
 * question start → stem → options (A–E, in sequence) → answer → named sections.
 */
object McqParser {
    // Question-start styles, most explicit first. The dominant style in a document wins.
    private val styles = linkedMapOf(
        QuestionStyle.HEADER to Regex("""^QUESTION\s+(\d+)(?:\s*/\s*\d+)?\b""", RegexOption.IGNORE_CASE), // "QUESTION 01 / 35"
        QuestionStyle.QDOT to Regex("""^Q\.?\s*(\d+)\s*[.):]""", RegexOption.IGNORE_CASE),                // "Q1." "Q.1)" "Q 1:"
        QuestionStyle.BARE to Regex("""^(\d{1,3})\s*[.)]\s+(?=\S)"""),                                      // "1. " "1) "
    )
    private val option = Regex("""^\(?([A-Ea-e])[).]\s*(.*)$""")
    private val answer = Regex(
        """^(?:Correct\s+answer|Answer|Ans|Correct\s+option|Key)\s*[:\-–]\s*\(?([A-Ea-e])\)?\s*(.*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val section = Regex(
        """^(Concept|Explanation|Final Answer|Quick recall|Ref(?:erence)?|Exp)\s*:?\s*$""",
        RegexOption.IGNORE_CASE,
    )
    // No (?U) flag: Android's ICU regex engine rejects it. Explicit Unicode classes work on both.
    private val softHyphen = Regex("""([\p{L}\p{N}])- ([\p{L}\p{N}])""") // "hypothala- mic" → "hypothalamic"
    private val imageHint = Regex("""\b(image|figure|shown below|picture|x-ray shown)\b""", RegexOption.IGNORE_CASE)

    fun detectStyle(lines: List<TextLine>): QuestionStyle {
        for (style in listOf(QuestionStyle.HEADER, QuestionStyle.QDOT)) {
            val rx = styles.getValue(style)
            if (lines.count { rx.containsMatchIn(it.text) } >= 3) return style
        }
        return QuestionStyle.BARE
    }

    fun parse(lines: List<TextLine>): ParseResult {
        val style = detectStyle(lines)
        val qRx = styles.getValue(style)
        val out = mutableListOf<Builder>()
        var cur: Builder? = null
        var mode = Mode.STEM
        var sectionKey = ""

        for ((i, ln) in lines.withIndex()) {
            val t = ln.text
            val m = qRx.find(t)
            if (m != null) {
                val num = m.groupValues[1].toInt()
                // Bare "12." also starts numbered lists inside explanations: accept it as a new
                // question only when it's the next number, the current question has options, and
                // an "(a)" option follows before the next numbered line.
                val ok = style != QuestionStyle.BARE || cur == null ||
                    (num == cur.number + 1 && cur.options.size >= 2 && optionsFollow(lines, i, qRx))
                if (ok) {
                    cur = Builder(num, ln.page, t.substring(m.range.last + 1).trim())
                    out += cur
                    mode = Mode.STEM
                    continue
                }
            }
            val q = cur ?: continue

            if (mode == Mode.STEM || mode == Mode.OPTION) {
                val om = option.find(t)
                if (om != null && om.groupValues[1].uppercase()[0] - 'A' == q.options.size) {
                    q.options += om.groupValues[2].trim()
                    mode = Mode.OPTION
                    continue
                }
            }
            val am = answer.find(t)
            if (am != null) {
                q.answerIndex = am.groupValues[1].uppercase()[0] - 'A'
                mode = Mode.ANSWER
                continue
            }
            val sm = section.find(t)
            if (sm != null) {
                sectionKey = sm.groupValues[1].trim().lowercase()
                q.sections.putIfAbsent(sectionKey, "")
                mode = Mode.SECTION
                continue
            }
            when (mode) {
                Mode.STEM -> q.stem = (q.stem + " " + t).trim()
                Mode.OPTION -> q.options[q.options.lastIndex] = (q.options.last() + " " + t).trim()
                Mode.SECTION -> q.sections[sectionKey] = (q.sections.getValue(sectionKey) + "\n" + t).trim()
                Mode.ANSWER -> Unit // answer text repeats the option; ignore
            }
        }
        return ParseResult(style, out.map { it.build() })
    }

    /** True if a first option ("(a)", "A.") appears after line [start] before the next numbered line. */
    private fun optionsFollow(lines: List<TextLine>, start: Int, qRx: Regex, window: Int = 15): Boolean {
        for (j in start + 1 until minOf(lines.size, start + 1 + window)) {
            val t = lines[j].text
            option.find(t)?.let { if (it.groupValues[1].uppercase() == "A") return true }
            if (qRx.containsMatchIn(t)) return false
        }
        return false
    }

    private enum class Mode { STEM, OPTION, ANSWER, SECTION }

    private class Builder(val number: Int, val page: Int, var stem: String) {
        val options = mutableListOf<String>()
        var answerIndex: Int? = null
        val sections = linkedMapOf<String, String>()

        fun build(): ParsedQuestion {
            val cleanStem = softHyphen.replace(stem, "$1$2")
            val cleanOptions = options.map { softHyphen.replace(it, "$1$2") }
            return ParsedQuestion(
                number = number,
                page = page,
                stem = cleanStem,
                options = cleanOptions,
                answerIndex = answerIndex,
                sections = sections.toMap(),
                flags = validate(cleanStem, cleanOptions, answerIndex),
            )
        }
    }

    private fun validate(stem: String, options: List<String>, answerIndex: Int?): List<String> {
        val flags = mutableListOf<String>()
        if (stem.isEmpty()) flags += "empty_stem"
        if (options.size !in 2..5) flags += "option_count_${options.size}"
        if (answerIndex == null) flags += "no_answer"
        else if (answerIndex >= options.size) flags += "answer_out_of_range"
        if (options.map { it.lowercase() }.toSet().size != options.size) flags += "duplicate_options"
        if (imageHint.containsMatchIn(stem)) flags += "mentions_image"
        return flags
    }
}
