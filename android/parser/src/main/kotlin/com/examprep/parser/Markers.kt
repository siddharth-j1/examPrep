package com.examprep.parser

/** What kind of counter starts a line. */
enum class MarkerKind { QNUM, NUM, UPPER, LOWER, ROMAN }

/**
 * A line-start counter: "Q.12." (QNUM 12), "QUESTION 03 / 40" (QNUM 3), "Q." (QNUM 0: unnumbered), "12." (NUM 12), "(b)" (LOWER 2),
 * "C." (UPPER 3), "3)" (NUM 3), "(iv)" (ROMAN 4). [shape] is the punctuation around it; the same
 * counter written the same way is one [family] ("LOWER()" for "(a) (b) (c)").
 */
data class Marker(val kind: MarkerKind, val shape: String, val value: Int, val rest: String) {
    val family: String get() = if (kind == MarkerKind.QNUM) "QNUM" else kind.name + shape
    val isNumeric: Boolean get() = kind == MarkerKind.QNUM || kind == MarkerKind.NUM
}

object Markers {
    private val ic = setOf(RegexOption.IGNORE_CASE)

    /** "Q.1." "Q1)" "Q 1:" "Que 1" "Question 1 -" "Q.No.1" "QUESTION 01 / 35" */
    private val qMarker = Regex(
        """^(?:Q(?:uestion|ues|ue|n)?|Que)\.?\s*(?:No\.?\s*)?[(\[]?(\d{1,4})[)\]]?(?:\s*/\s*\d+)?(?:\s*[.:)\-–]+|(?=\s)|$)\s*(.*)$""",
        ic,
    )

    /** "Q." "Q:" "Que." "Question:" with no number: an explicit question start, numbered by position. */
    private val qStart = Regex("""^(?:Q|Que|Ques|Question)\s*[.:)\-–]\s*(?=\S)(.*)$""", ic)

    /** "(a)" "a)" "a." "A:" "[1]" "1." "1)" "(iv)" "iv." "Option B:" followed by the text. Not "1.5 mg", not "e.g.". */
    private val idMarker = Regex("""^(?:(?i:option|opt|choice)\.?\s*)?([(\[]?)(\d{1,3}|[A-Ha-h]|[ivx]{1,4}|[IVX]{1,4})([)\].:])(?!\d)\s*(.*)$""")
    private val notMarker = Regex("""^(?:e\.g|i\.e|etc)\b""", ic)
    private val roman = mapOf("i" to 1, "ii" to 2, "iii" to 3, "iv" to 4, "v" to 5, "vi" to 6, "vii" to 7, "viii" to 8, "ix" to 9, "x" to 10)

    fun parse(text: String): Marker? {
        qMarker.find(text)?.let { m -> return Marker(MarkerKind.QNUM, "", m.groupValues[1].toInt(), m.groupValues[2].trim()) }
        qStart.find(text)?.let { m -> return Marker(MarkerKind.QNUM, "", 0, m.groupValues[1].trim()) } // value 0 = unnumbered
        if (notMarker.containsMatchIn(text)) return null
        val m = idMarker.find(text) ?: return null
        val (open, id, close, rest) = m.destructured
        val shape = (if (open.isNotEmpty()) "(" else "") + close.replace(']', ')')
        return when {
            id[0].isDigit() -> Marker(MarkerKind.NUM, shape, id.toInt(), rest.trim())
            id.length > 1 || id.lowercase() in setOf("i", "v", "x") ->
                roman[id.lowercase()]?.let { Marker(MarkerKind.ROMAN, shape, it, rest.trim()) }
            id[0].isUpperCase() -> Marker(MarkerKind.UPPER, shape, id[0] - 'A' + 1, rest.trim())
            else -> Marker(MarkerKind.LOWER, shape, id[0] - 'a' + 1, rest.trim())
        }
    }

    // Options written on one line: "(a) Femur (b) Tibia (c) Humerus (d) Fibula", "A. X B. Y", "1) x 2) y".
    private val inline = Regex("""(?:^|(?<=\s))([(\[]?)([A-Ha-h]|[1-8])([)\].])\s+""")

    /**
     * Splits a line holding several options into one line per option: "(a) Femur (b) Tibia (c) Ulna",
     * also after the question text ("Which is longest? A. Femur B. Tibia C. Ulna D. Fibula"). Only
     * when the markers count up from a/A/1 in one style — two at the start of a line, three or more
     * mid-line — so ordinary text ("…vitamin A. B12 deficiency…") is never split.
     */
    fun splitInlineOptions(text: String): List<String> {
        val ms = inline.findAll(text).toList()
        if (ms.size < 2) return listOf(text)
        fun key(m: MatchResult) = Triple(m.groupValues[1], m.groupValues[2][0].let { c -> if (c.isDigit()) 'd' else if (c.isUpperCase()) 'U' else 'l' }, m.groupValues[3])
        fun value(m: MatchResult) = m.groupValues[2][0].let { c -> if (c.isDigit()) c - '0' else c.lowercaseChar() - 'a' + 1 }
        for ((si, s) in ms.withIndex()) {
            if (value(s) != 1) continue
            val chain = mutableListOf(s)
            for (m in ms.drop(si + 1)) if (key(m) == key(s) && value(m) == value(chain.last()) + 1) chain += m
            if (chain.size < (if (s.range.first == 0) 2 else 3)) continue
            val head = text.substring(0, s.range.first).trim()
            val parts = chain.mapIndexed { i, m ->
                text.substring(m.range.first, if (i + 1 < chain.size) chain[i + 1].range.first else text.length).trim()
            }
            return listOfNotNull(head.ifEmpty { null }) + parts
        }
        return listOf(text)
    }
}
