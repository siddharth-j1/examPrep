package com.examprep.parser

/**
 * MCQ extractor driven by document structure and weighed evidence, not by one regex per PDF layout.
 *
 * 1. **Normalise.** Look-alike characters folded, invisible characters removed, options written on one
 *    line ("(a) X (b) Y (c) Z", also after the stem) split onto their own lines.
 * 2. **Tokenise counters.** Every line-start counter ("Q.12.", "QUESTION 3 / 40", "12.", "(b)", "C.",
 *    "3)", "(iv)", "Option B:") is a marker; counters written the same way form a *family*.
 * 3. **Find counting runs.** Same-family markers that count up (1,2,3… / A,B,C… / i,ii,iii…). A run with
 *    another run nested between its members numbers questions (*outer*). A run starting at 1/A with
 *    nothing nested is a list: options, statements in a stem, or points in an explanation.
 * 4. **Choose the question numbering by fit.** Each candidate numbering family is scored by how well
 *    its markers alternate with option lists (one list per question). Stray numbers that neither
 *    have options nor continue the count (a "1." inside an explanation) are not questions.
 * 5. **Pick each question's options.** In the document's most common option style, the last list
 *    before the answer/explanation starts; earlier lists (statements) stay in the stem, later ones
 *    (explanation points) stay in the explanation.
 * 6. **Classify the rest.** Answer line, explanation sections, metadata (Topic/Subject/Chapter…),
 *    answer-key tables, subject headings (isolated short lines; they carry on to later questions),
 *    pictures (attached where they sit in the reading order).
 * 7. **Resolve the answer from evidence.** The answer text (fuzzy-matched to the options, so case,
 *    punctuation and small typos don't matter), a letter/number cross-checked against its text, an
 *    answer-key table anywhere in the document, or a single bold option. Conflicting or unmatched
 *    evidence is flagged for review, never guessed.
 *
 * Input: lines in reading order (see [ReadingOrder]), cleaned by [LineCleaner].
 * tools/parse_pyq.py is the older prototype (kept for line dumps); this file is the reference.
 */
object McqParser {
    private enum class Cls { MARKER, ANSWER, SECTION, META, KEY, IMAGE, TEXT }

    private class L(
        val page: Int, val y: Float, val text: String, val bold: Boolean, val image: Int?,
        val x0: Float = 0f, val x1: Float = 1f, val color: Int? = null,
    ) {
        var marker: Marker? = null
        var cls = if (image != null) Cls.IMAGE else Cls.TEXT
        var value = ""          // ANSWER: the answer as written · SECTION: inline text · META: value
        var key = ""            // SECTION / META: canonical name
        var pairs: List<Pair<Int, String>> = emptyList() // KEY: (question number, answer id)
    }

    private class Run(val family: String, val members: List<Int>) {
        val first get() = members.first()
        val last get() = members.last()
        val size get() = members.size
    }

    private class Q(val start: Int, val numbered: Boolean, val run: Run?, val cut: Int)

    // ------------------------------------------------------------------ line classes

    private val IC = setOf(RegexOption.IGNORE_CASE)
    private val answerRx = Regex(
        """^(?:the\s+)?(?:(?:correct|right)\s+)?(?:answers?|ans)(?:\s+key)?(?:\s+is)?(?:\s*[:.\-–=)]+\s*|\s+(?=[(\[]?[A-Ha-h1-8](?:[)\].]|\s|$)))(.*)$""",
        IC,
    )
    private val optionAnswerRx = Regex("""^(?:correct|right)\s+(?:option|choice)(?:\s+is)?\s*[:.\-–=)]*\s*(.*)$""", IC)
    private val keyAnswerRx = Regex("""^key\s*[:\-–=]\s*(.*)$""", IC)
    private val sectionRx = Regex(
        """^(concept|explanations?|solutions?|rationale|discussion|references?|ref|final answer|quick recall|key points?|high[- ]yield(?: points?)?|clinical pearls?|summary|exp|sol)\s*(?:[:.\-–]\s*(.*))?$""",
        IC,
    )
    private val metaRx = Regex("""^(topic|sub[- ]?topic|subject|chapter|unit|system|year|source|exam|difficulty|level|tags?)\s*[:\-–]\s*(.+)$""", IC)
    private val chapterRx = Regex("""^(chapter|unit|part|module)\s+(?:\d{1,3}|[IVXLC]{1,6})\b.*$""", IC)
    private val keyHeadRx = Regex("""^(?:answers?|answer\s+keys?|keys?|answers?\s+(?:and|&)\s+explanations?)\s*[:.]?$""", IC)
    private val keyPrefixRx = Regex("""^(?:answers?\s+keys?|answers?|ans|key)\s*[:\-–.]?\s*""", IC)
    private val pairRx = Regex(
        """(?<![\p{L}\p{N}.])(\d{1,3})(?:\s*[.\-:)–=]\s*[(\[]?([A-Ha-h]|[1-8])|\s+[(\[]?([A-Ha-h]))[)\]]?(?![\p{L}\p{N}])""",
    )
    private val answerIdRx = Regex("""^(?:option\s+|choice\s+)?[(\[]?([A-Ha-h]|[1-8])[)\].]?(?![\p{L}\p{N}])\s*(.*)$""", IC)
    private val softHyphen = Regex("""([\p{L}\p{N}])- ([\p{L}\p{N}])""") // "hypothala- mic" → "hypothalamic"
    /**
     * The question points at a picture: "the image", "shown", "marked A", "point c", "the following
     * ECG". Clinical words alone ("a 12-lead ECG confirms", "mitotic figures") are not pointers.
     */
    private val imageHint = Regex(
        """\b(images?|pictures?|photo(?:graph)?s?|diagrams?|graphs?|charts?|shown|depicted|marked|labell?ed|arrows?|""" +
            """identify|spotters?|point\s+[a-e]|structures?\s+[a-e]|fig\.?\s*\d|(?:the|this|in)\s+figure|""" +
            """(?:this|these|the\s+following|following|given|above|below)\s+(?:ecg|x-?rays?|radiographs?|ct|mri|scans?|""" +
            """specimens?|instruments?|tracings?|smears?|slides?|lesions?|photos?))\b""",
        IC,
    )
    private val endsSentence = Regex("""[.?!]["')\]]?$""")
    private val unfinished = Regex(
        """(?:[,;:(/&\-–]|\b(?:and|or|of|the|with|without|to|in|for|by|a|an|from|at|on|is|are|than|as|into|via|vs\.?))$""",
        IC,
    )

    private fun canonicalSection(s: String): String = when (val k = s.lowercase()) {
        "explanation", "explanations", "solution", "solutions", "rationale", "discussion", "exp", "sol" -> "explanation"
        "reference", "references", "ref" -> "reference"
        "concept", "final answer", "quick recall" -> k
        else -> "key points"
    }

    private fun canonicalMeta(s: String): String = when (val k = s.lowercase().replace(Regex("[- ]"), "")) {
        "tag", "tags" -> "tags"
        "unit", "part", "module" -> "chapter"
        "level" -> "difficulty"
        else -> k
    }

    /** Pairs of an answer-key line ("1-b 2-c 3-a", "Answers: 11. (c) 12. (a)"), or null. */
    private fun keyPairs(t: String, minPairs: Int): List<Pair<Int, String>>? {
        val prefix = keyPrefixRx.find(t)?.takeIf { it.value.isNotBlank() }
        val body = if (prefix != null) t.substring(prefix.range.last + 1) else t
        val ms = pairRx.findAll(body).toList()
        if (ms.isEmpty() || ms[0].range.first != 0) return null
        val covered = ms.sumOf { m -> m.value.count { !it.isWhitespace() } }
        if (covered < body.count { !it.isWhitespace() } * 0.8) return null
        val pairs = ms.map { it.groupValues[1].toInt() to it.groupValues[2].ifEmpty { it.groupValues[3] } }
        if (pairs.zipWithNext().any { (a, b) -> b.first <= a.first }) return null
        if (pairs.size < (if (prefix != null) minOf(minPairs, 2) else minPairs)) return null
        // "1. A  2. B  3. C  4. D" is a list of options named A–D, not an answer key.
        if (pairs.size > 1 && pairs.withIndex().all { (i, p) -> p.second.lowercase() == ('a' + i).toString() }) return null
        return pairs
    }

    private fun classify(l: L) {
        if (l.image != null) return
        val t = l.text
        keyPairs(t, 3)?.let { l.cls = Cls.KEY; l.pairs = it; return }
        val m = Markers.parse(t)
        if (m != null && m.kind == MarkerKind.QNUM) { l.cls = Cls.MARKER; l.marker = m; return }
        // "(Ans: B)" → "Ans: B". "Answer:" alone is a label whose answer is on the next line.
        val bare = if ((t.startsWith("(") && t.endsWith(")")) || (t.startsWith("[") && t.endsWith("]"))) t.substring(1, t.length - 1).trim() else t
        (answerRx.find(bare) ?: optionAnswerRx.find(bare) ?: keyAnswerRx.find(bare))?.let {
            l.cls = Cls.ANSWER; l.value = it.groupValues[1].trim(); return
        }
        if (keyHeadRx.matches(t)) { l.cls = Cls.KEY; return }
        sectionRx.find(t)?.let { l.cls = Cls.SECTION; l.key = canonicalSection(it.groupValues[1]); l.value = it.groupValues[2].trim(); return }
        metaRx.find(t)?.let { l.cls = Cls.META; l.key = canonicalMeta(it.groupValues[1]); l.value = it.groupValues[2].trim(); return }
        chapterRx.find(t)?.let { l.cls = Cls.META; l.key = "chapter"; l.value = t; return }
        if (m != null) { l.cls = Cls.MARKER; l.marker = m }
    }

    /** A vertical answer key: three or more consecutive lines that are each one "12. (b)" pair. */
    private fun markKeyBlocks(lines: List<L>) {
        val single = lines.map { l -> if (l.image == null) keyPairs(l.text, 1)?.takeIf { it.size == 1 } else null }
        var i = 0
        while (i < lines.size) {
            if (single[i] == null) { i++; continue }
            var j = i
            while (j + 1 < lines.size && single[j + 1] != null && single[j + 1]!![0].first > single[j]!![0].first) j++
            val block = (i..j).map { single[it]!![0] }
            val isOptionList = block.withIndex().all { (k, p) -> p.second.lowercase() == ('a' + k).toString() }
            if (j - i + 1 >= 3 && !isOptionList) {
                for (k in i..j) { lines[k].cls = Cls.KEY; lines[k].marker = null; lines[k].pairs = listOf(single[k]!![0]) }
            }
            i = j + 1
        }
    }

    /** Typical line spacing and line length of the document. */
    private class Layout(lines: List<L>) {
        private val spacing: Float
        private val fullLine: Int

        init {
            val dys = lines.zipWithNext().filter { (a, b) -> a.page == b.page && b.y > a.y && a.image == null && b.image == null }
                .map { (a, b) -> b.y - a.y }.sorted()
            spacing = if (dys.isEmpty()) 0.02f else dys[dys.size / 2]
            val lens = lines.filter { it.image == null }.map { it.text.length }.sorted()
            fullLine = if (lens.isEmpty()) 80 else lens[minOf(lens.size - 1, (lens.size * 0.9).toInt())]
        }

        /** A visible gap (or a new page) between line i-1 and line i. */
        fun breakAbove(lines: List<L>, i: Int): Boolean =
            i <= 0 || lines[i].page != lines[i - 1].page || lines[i].y - lines[i - 1].y >= spacing * 1.5f

        /** The line reaches the right margin, so the text very likely continues on the next line. */
        fun wrapped(text: String) = text.length >= fullLine * 0.75
    }

    /** A short title line set apart from the text around it, such as a subject heading ("Anatomy"). */
    private fun isHeading(lines: List<L>, i: Int, layout: Layout): Boolean {
        val l = lines[i]
        if (l.cls != Cls.TEXT) return false
        val t = l.text
        val shaped = t.length <= 40 && t.split(' ').size <= 5 && t.first().isUpperCase() && t.none { it.isDigit() } &&
            !endsSentence.containsMatchIn(t) && t.last() !in ":,;-"
        val isolated = l.bold || (layout.breakAbove(lines, i) && (i + 1 >= lines.size || layout.breakAbove(lines, i + 1)))
        return shaped && isolated
    }

    // ------------------------------------------------------------------ runs

    private fun findRuns(lines: List<L>): List<Run> {
        val byFamily = lines.indices.filter { lines[it].marker != null }.groupBy { lines[it].marker!!.family }
        val runs = mutableListOf<Run>()
        for ((family, idxs) in byFamily) {
            var cur = mutableListOf<Int>()
            for (i in idxs) {
                val v = lines[i].marker!!.value
                if (cur.isNotEmpty() && v == lines[cur.last()].marker!!.value + 1) cur += i
                else {
                    if (cur.size >= 2) runs += Run(family, cur)
                    cur = mutableListOf(i)
                }
            }
            if (cur.size >= 2) runs += Run(family, cur)
        }
        return runs.sortedBy { it.first }
    }

    /** A run with another run nested between two of its members is numbering questions, not a list. */
    private fun isOuter(r: Run, runs: List<Run>): Boolean =
        r.family == "QNUM" || r.members.zipWithNext().any { (a, b) -> runs.any { it !== r && it.first > a && it.last < b } }

    private fun kindRank(k: MarkerKind): Int = when (k) {
        MarkerKind.UPPER, MarkerKind.LOWER -> 0
        MarkerKind.NUM, MarkerKind.QNUM -> 1
        MarkerKind.ROMAN -> 2 // roman numerals are usually statement lists
    }

    /**
     * Lines that start questions.
     *
     * "Q."-style numbering is explicit and always used. Otherwise each numeric family is a candidate,
     * and within it the parser picks the subsequence of markers that best explains the document:
     * one option list after each question, numbers counting up (or restarting at 1 for a new
     * chapter), and the start closest to its options. Markers it leaves out — a "1." inside an
     * explanation, numbered statements in a stem — stay ordinary text. Best total score wins.
     */
    private fun questionStarts(lines: List<L>, runs: List<Run>, optionRuns: List<Run>): List<Int> {
        val optionMembers = optionRuns.flatMapTo(HashSet()) { it.members }
        val byFamily = lines.indices
            .filter { i -> lines[i].marker?.isNumeric == true && i !in optionMembers }
            .groupBy { lines[it].marker!!.family }
        val qnum = byFamily["QNUM"]
        if (optionRuns.isEmpty()) return qnum ?: emptyList()

        // Option runs between two line positions, via prefix sums over run starts.
        val runStarts = IntArray(lines.size + 1)
        optionRuns.forEach { runStarts[it.first + 1]++ }
        for (i in 1..lines.size) runStarts[i] += runStarts[i - 1]
        fun runsBetween(a: Int, b: Int) = runStarts[b] - runStarts[a + 1] // runs starting in (a, b)
        fun fit(n: Int) = when (n) { 0 -> -1.0; 1 -> 1.0; else -> 0.3 }
        fun closeness(a: Int, b: Int): Double { // distance from a start to its options
            val next = optionRuns.firstOrNull { it.first > a && it.first < b } ?: return 0.0
            return -0.001 * (next.first - a)
        }
        // A list item: the next member of its counting run comes before any options do
        // ("1. … 2. … 3. …" statements inside one question).
        val nextInRun = HashMap<Int, Int>()
        runs.forEach { r -> r.members.zipWithNext().forEach { (a, b) -> nextInRun[a] = b } }
        fun listItem(m: Int): Double {
            val next = nextInRun[m] ?: return 0.0
            val options = optionRuns.firstOrNull { it.first > m }?.first ?: Int.MAX_VALUE
            return if (next < options) -0.5 else 0.0
        }

        fun select(ms: List<Int>): Pair<Double, List<Int>> {
            val n = ms.size
            val best = DoubleArray(n)
            val from = IntArray(n) { -1 }
            val value = { j: Int -> lines[ms[j]].marker!!.value }
            for (j in 0 until n) {
                val own = listItem(ms[j])
                best[j] = (if (value(j) == 1) 0.5 else 0.0) + own // first question of the document
                for (i in maxOf(0, j - 300) until j) {
                    val count = when (value(j)) { value(i) + 1 -> 1.0; 1 -> 0.3; else -> -1.0 }
                    val g = best[i] + fit(runsBetween(ms[i], ms[j])) + count + closeness(ms[i], ms[j]) + own
                    if (g > best[j]) { best[j] = g; from[j] = i }
                }
            }
            var end = -1
            var total = Double.NEGATIVE_INFINITY
            for (j in 0 until n) {
                val t = best[j] + fit(runsBetween(ms[j], lines.size)) + closeness(ms[j], lines.size)
                if (t > total) { total = t; end = j }
            }
            val picked = generateSequence(end.takeIf { it >= 0 }) { from[it].takeIf { p -> p >= 0 } }.map { ms[it] }.toList().reversed()
            return total to picked
        }

        if (qnum != null && qnum.size >= 2) return qnum
        val scored = byFamily.filterKeys { it != "QNUM" }.values.map(::select).filter { it.first > 0 }
        val best = scored.maxByOrNull { it.first }
        return when {
            best != null && (qnum == null || best.first > 2.0) -> best.second
            qnum != null -> qnum
            else -> emptyList()
        }
    }

    /** For a question without a number: its stem is the paragraph just above the options. */
    private fun stemStart(lines: List<L>, run: Run, lowerBound: Int, layout: Layout): Int {
        var i = run.first - 1
        if (i < lowerBound || lines[i].cls != Cls.TEXT) return run.first
        while (i - 1 >= lowerBound && lines[i - 1].cls == Cls.TEXT && !layout.breakAbove(lines, i)) i--
        return i
    }

    // ------------------------------------------------------------------ parse

    fun parse(input: List<TextLine>): ParseResult {
        val lines = input.flatMap { tl ->
            if (tl.image != null) return@flatMap listOf(L(tl.page, tl.y, "", false, tl.image, tl.x0, tl.x1))
            val t = TextNormalizer.clean(tl.text)
            if (t.isEmpty()) emptyList() else Markers.splitInlineOptions(t).map { L(tl.page, tl.y, it, tl.bold, null, tl.x0, tl.x1, tl.color) }
        }
        lines.forEach(::classify)
        markKeyBlocks(lines)
        val layout = Layout(lines)

        val runs = findRuns(lines)
        val lists = runs.filter { lines[it.first].marker!!.value == 1 && !isOuter(it, runs) }
        val candidates = lists.filter { it.size in 2..8 }
        fun kind(r: Run) = lines[r.first].marker!!.kind
        // The document's option style: letters, numbers or roman numerals, whatever the brackets.
        val preferred = candidates.groupingBy(::kind).eachCount().entries
            .sortedWith(compareBy({ -it.value }, { kindRank(it.key) })).firstOrNull()?.key
        val optionRuns = candidates.filter { kind(it) == preferred }
        val starts = questionStarts(lines, runs, optionRuns)

        fun cutAfter(s: Int, end: Int) =
            (s + 1 until end).firstOrNull { lines[it].cls == Cls.ANSWER || lines[it].cls == Cls.SECTION || lines[it].cls == Cls.KEY } ?: end

        val qs = mutableListOf<Q>()
        if (starts.isNotEmpty()) {
            for ((k, s) in starts.withIndex()) {
                val end = starts.getOrNull(k + 1) ?: lines.size
                val cut = cutAfter(s, end)
                val inside = candidates.filter { it.first > s && it.last < end && it.first < cut }
                val run = inside.lastOrNull { kind(it) == preferred }
                    ?: inside.sortedWith(compareBy({ kindRank(kind(it)) }, { -it.first })).firstOrNull()
                qs += Q(s, true, run, cut)
            }
        } else {
            // No numbering: every option list is a question; its stem is the paragraph above it.
            var lower = 0
            for (r in optionRuns) {
                val prevStructural = (r.first - 1 downTo lower).firstOrNull { lines[it].cls != Cls.TEXT }
                if (prevStructural != null && lines[prevStructural].cls == Cls.SECTION) continue // a list inside an explanation
                val st = stemStart(lines, r, lower, layout)
                qs += Q(st, false, r, r.last + 1)
                lower = r.last + 1
            }
        }

        // Do metadata lines ("Topic: …") come before their question or after it? Before, unless the
        // document has none ahead of its first question but ends with one after its last.
        val firstStart = qs.firstOrNull()?.start ?: lines.size
        val metaLeads = (0 until firstStart).any { lines[it].cls == Cls.META } ||
            lines.lastOrNull { it.cls != Cls.TEXT && it.cls != Cls.IMAGE }?.cls != Cls.META

        val out = mutableListOf<Built>()
        var subject: String? = null
        var pendingMeta = linkedMapOf<String, String>()
        var pendingImages = mutableListOf<Int>()
        for (i in 0 until firstStart) {
            val l = lines[i]
            when {
                l.cls == Cls.META -> pendingMeta[l.key] = l.value
                l.cls == Cls.IMAGE -> pendingImages += l.image!!
                isHeading(lines, i, layout) -> subject = l.text
            }
        }

        for ((k, q) in qs.withIndex()) {
            val end = qs.getOrNull(k + 1)?.start ?: lines.size
            val startLine = lines[q.start]
            // "Q." without a number, or no marker at all: numbered by position.
            val written = if (q.numbered) startLine.marker!!.value else 0
            val number = if (written > 0) written else (out.lastOrNull()?.number ?: 0) + 1
            val b = Built(number, startLine.page, startLine.y)
            b.meta.putAll(pendingMeta)
            subject?.let { b.meta.putIfAbsent("subject", it) }
            pendingMeta = linkedMapOf()

            // stem
            val stemParts = mutableListOf<String>()
            if (q.numbered) startLine.marker!!.rest.takeIf { it.isNotEmpty() }?.let { stemParts += it } else stemParts += startLine.text
            val stemEnd = q.run?.first ?: q.cut
            for (i in q.start + 1 until stemEnd) {
                val l = lines[i]
                when (l.cls) {
                    Cls.META -> b.meta[l.key] = l.value
                    // Without options, the "stem" runs to the next question: after its first
                    // picture, more pictures are explanations (e.g. a lecture slide).
                    Cls.IMAGE -> if (q.run == null && b.images.isNotEmpty()) b.explanationImages += l.image!! else b.images += l.image!!
                    Cls.KEY -> Unit
                    else -> stemParts += l.text
                }
            }
            b.stem = joinText(stemParts)

            // options
            var tailStart = stemEnd
            q.run?.let { run ->
                for ((j, m) in run.members.withIndex()) {
                    val isLast = j == run.members.lastIndex
                    val parts = mutableListOf(lines[m].marker!!.rest)
                    val pictures = mutableListOf<Int>()
                    var i = m + 1
                    if (!isLast) {
                        // Everything up to the next option belongs to this one.
                        while (i < run.members[j + 1]) {
                            val l = lines[i]
                            when (l.cls) {
                                Cls.IMAGE -> pictures += l.image!!
                                Cls.TEXT, Cls.MARKER -> parts += l.text
                                else -> Unit
                            }
                            i++
                        }
                    } else {
                        // After the last option, only lines that clearly continue it, or its picture
                        // when the option has no text ("D. [graph]").
                        while (i < end) {
                            val l = lines[i]
                            if (l.cls == Cls.IMAGE && parts.all { it.isBlank() } && pictures.isEmpty()) { pictures += l.image!!; i++; continue }
                            if (!continuesOption(lines, i, parts.joinToString(" ").trim(), layout)) break
                            parts += l.text; i++
                        }
                    }
                    // A picture in an option's place with no text is the option ("A. [graph]");
                    // next to text it is part of the question.
                    val text0 = joinText(parts.filter { it.isNotEmpty() })
                    if (text0.isEmpty()) b.optionImages += pictures.toList() else { b.optionImages += emptyList<Int>(); b.images += pictures }
                    val text = text0
                    val ticked = tick.containsMatchIn(text)
                    b.options += if (ticked) tick.replace(text, "").trim() else text
                    b.optionStyle += OptionStyle(lines[m].bold, lines[m].color, ticked)
                    tailStart = i
                }
            }

            // Trailing headings, metadata and pictures right before the next question belong to it.
            var tailEnd = end
            while (tailEnd > tailStart) {
                val i = tailEnd - 1
                val l = lines[i]
                val leads = (l.cls == Cls.META && metaLeads) || l.cls == Cls.IMAGE || isHeading(lines, i, layout)
                if (!leads) break
                tailEnd--
            }
            val trailingImages = mutableListOf<Int>()
            for (i in tailEnd until end) {
                val l = lines[i]
                when {
                    l.cls == Cls.META -> pendingMeta[l.key] = l.value
                    l.cls == Cls.IMAGE -> trailingImages += l.image!!
                    isHeading(lines, i, layout) -> subject = l.text
                }
            }
            readTail(lines, tailStart, tailEnd, b)
            b.region(lines, q.start, maxOf(tailStart, b.answerEnd + 1).coerceAtMost(end))

            // Pictures between two questions: the next one's if it talks about a picture and has
            // none of its own, otherwise part of the previous one's explanation.
            if (pendingImages.isNotEmpty()) placeBetween(pendingImages, out.lastOrNull(), b)
            pendingImages = trailingImages
            out += b
        }
        // Pictures after the last question.
        out.lastOrNull()?.let { last ->
            if (pendingImages.isEmpty()) return@let
            if (last.wantsPicture && last.answerEvidence.isEmpty()) { last.images += pendingImages.first(); last.explanationImages += pendingImages.drop(1) }
            else last.explanationImages.addAll(pendingImages)
        }

        // Text after an answer with no "Explanation:" label is this document's way of explaining only
        // if it does so regularly; a one-off (closing notes, an advert after the last question) isn't.
        val unlabelled = out.filter { it.unlabelledExplanation }
        if (unlabelled.size < out.size * 0.25) unlabelled.forEach { it.sections.remove("explanation") }

        applyAnswerKeys(lines, out, qs.map { it.start })
        out.forEach { it.inferFromEmphasis() }

        val firstMarker = qs.firstOrNull { it.numbered }?.let { lines[it.start] }
        val style = when {
            firstMarker?.marker?.kind != MarkerKind.QNUM -> QuestionStyle.BARE
            firstMarker.text.startsWith("question", ignoreCase = true) -> QuestionStyle.HEADER
            else -> QuestionStyle.QDOT
        }
        return ParseResult(style, out.map { it.build() })
    }

    /** Whether line i continues the last option (rather than starting the answer/explanation). */
    private fun continuesOption(lines: List<L>, i: Int, current: String, layout: Layout): Boolean {
        val l = lines[i]
        if (l.cls != Cls.TEXT) return false
        if (current.isEmpty()) return true // marker alone on its line, text below
        if (layout.breakAbove(lines, i)) return false
        if (l.text.first().isLowerCase()) return true
        if (unfinished.containsMatchIn(current)) return true
        return !endsSentence.containsMatchIn(current) && layout.wrapped(lines[i - 1].text)
    }

    private fun joinText(parts: List<String>): String =
        parts.joinToString(" ").replace(softHyphen, "$1$2").trim()

    // ------------------------------------------------------------------ tail & answers

    private data class OptionStyle(val bold: Boolean, val color: Int?, val ticked: Boolean)

    private val tick = Regex("""\s*[✓✔☑]\s*""")

    /**
     * Pictures between two questions go to whichever question points at a picture and has none
     * (the previous one first: they come after its options); if neither does, they explain the
     * previous question's answer.
     */
    private fun placeBetween(images: List<Int>, prev: Built?, next: Built) {
        // The question that asks for a picture takes the first one; any more explain the answer.
        when {
            prev == null -> if (next.wantsPicture) next.images += images.first() // else a cover/title picture
            prev.wantsPicture && prev.answerEvidence.isEmpty() -> { prev.images += images.first(); prev.explanationImages += images.drop(1) }
            next.wantsPicture -> { next.images.add(0, images.last()); prev.explanationImages += images.dropLast(1) }
            else -> prev.explanationImages.addAll(images)
        }
    }

    private fun readTail(lines: List<L>, from: Int, to: Int, b: Built) {
        var section: String? = null
        var answerOpen = false
        var echo = ""
        fun addSection(key: String, text: String) {
            if (text.isEmpty()) { b.sections.putIfAbsent(key, ""); return }
            b.sections[key] = ((b.sections[key] ?: "") + "\n" + text).trim()
        }
        for (i in from until to) {
            val l = lines[i]
            when (l.cls) {
                Cls.ANSWER -> {
                    if (l.value.isEmpty() && lines.getOrNull(i + 1)?.cls == Cls.KEY) continue // heading of a key table
                    b.answerEvidence += l.value
                    b.answerEnd = i
                    echo = l.value; answerOpen = true; section = null
                }
                Cls.SECTION -> { section = l.key; answerOpen = false; addSection(l.key, l.value) }
                Cls.META -> b.meta[l.key] = l.value
                // After the options, a picture is the question's only if the question points at one
                // ("the image below") and has none yet; otherwise it explains the answer (often a
                // slide with the answer marked), so it must not be shown before answering.
                Cls.IMAGE -> if (b.wantsPicture && b.answerEvidence.isEmpty()) b.images += l.image!! else b.explanationImages += l.image!!
                Cls.KEY -> Unit // applied document-wide
                Cls.MARKER, Cls.TEXT -> {
                    val s = section
                    when {
                        answerOpen && b.answerEvidence.last().isEmpty() -> {
                            b.answerEvidence[b.answerEvidence.lastIndex] = l.text; echo = l.text; b.answerEnd = i
                        }
                        answerOpen && b.continuesAnswer(echo, l.text) -> {
                            echo = "$echo ${l.text}"; b.answerEvidence[b.answerEvidence.lastIndex] = echo; b.answerEnd = i
                        }
                        s != null -> addSection(s, l.text)
                        else -> {
                            if ("explanation" !in b.sections) b.unlabelledExplanation = true
                            section = "explanation"; answerOpen = false; addSection("explanation", l.text)
                        }
                    }
                }
            }
        }
    }

    /** Answer-key pairs: each answers the nearest earlier question with that number that has no answer yet. */
    private fun applyAnswerKeys(lines: List<L>, qs: List<Built>, starts: List<Int>) {
        for ((i, l) in lines.withIndex()) {
            if (l.cls != Cls.KEY) continue
            for ((n, id) in l.pairs) {
                val open = qs.indices.filter { qs[it].number == n && qs[it].answerEvidence.isEmpty() }
                val target = open.filter { starts[it] < i }.maxOrNull() ?: open.minOrNull() ?: continue
                qs[target].answerEvidence += id
            }
        }
    }

    private class Built(val number: Int, val page: Int, val y: Float) {
        var stem = ""
        var answerEnd = -1 // index of the last line of the answer
        var endPage = page
        var endY = 1f
        var x0 = 0f
        var x1 = 1f

        /**
         * Where the question sits in the PDF, from its first line to the end of its answer
         * (lines [from, to)): shown to the user as the original snippet when reviewing.
         */
        fun region(lines: List<L>, from: Int, to: Int) {
            val inside = lines.subList(from, maxOf(from + 1, to))
            val last = inside.last()
            val next = lines.getOrNull(from + inside.size)
            endPage = last.page
            // A picture line's y is its bottom edge (its top isn't kept), so it can't mark where the
            // next thing starts: end just below the last line instead.
            endY = when {
                next != null && next.image == null && next.page == last.page && next.y > last.y -> next.y
                last.image != null -> minOf(last.y + 0.006f, 0.97f)
                else -> minOf(last.y + 0.03f, 0.97f)
            }
            // The question's column on a two-column page; the full width otherwise.
            x0 = inside.minOf { it.x0 }
            x1 = inside.maxOf { it.x1 }
            if (x1 - x0 < 0.2f) { x0 = 0f; x1 = 1f }
        }

        val options = mutableListOf<String>()
        val optionStyle = mutableListOf<OptionStyle>()
        val sections = linkedMapOf<String, String>()
        val meta = linkedMapOf<String, String>()
        val images = mutableListOf<Int>()
        val optionImages = mutableListOf<List<Int>>() // per option: its picture(s) when the option is a picture
        val explanationImages = mutableListOf<Int>()
        val answerEvidence = mutableListOf<String>()
        var answerIndex: Int? = null
        var answerText: String? = null
        var unlabelledExplanation = false
        val flags = mutableListOf<String>()

        /** A wrapped answer line: the next line completes the answer's text. */
        fun continuesAnswer(echo: String, line: String): Boolean {
            val id = answerIdRx.find(echo)
            val remainder = when {
                id == null -> echo
                id.groupValues[2].isNotEmpty() -> id.groupValues[2]
                else -> return false
            }
            val combined = Fuzzy.norm("$remainder $line")
            if (options.any { Fuzzy.norm(it).startsWith(combined) }) return true
            val before = Fuzzy.bestOption(remainder, options)?.second ?: 0.0
            val after = Fuzzy.bestOption("$remainder $line", options)?.second ?: 0.0
            return after > before + 0.05
        }

        /**
         * With no written answer, a PDF often marks the right option visually: a tick, bold, or a
         * different colour. The answer is the one option that stands out from all the others.
         */
        fun inferFromEmphasis() {
            if (answerIndex != null || answerEvidence.isNotEmpty() || options.size < 2) return
            optionStyle.indices.singleOrNull { optionStyle[it].ticked }?.let { answerIndex = it; return }
            val counts = optionStyle.map { it.copy(ticked = false) }.groupingBy { it }.eachCount()
            val odd = counts.filterValues { it == 1 }.keys
            if (odd.size == 1 && (counts.size == 2 || options.size == 2)) {
                val o = odd.single()
                // The standout must be emphasised (bold or coloured), not plainer than the rest.
                val plain = counts.keys.first { it != o }
                if ((o.bold && !plain.bold) || (o.color != null && o.color != plain.color)) answerIndex = optionStyle.indexOfFirst { it.copy(ticked = false) == o }
            }
        }

        /** The question points at a picture ("the image below") and doesn't have one yet. */
        val wantsPicture: Boolean get() = images.isEmpty() && imageHint.containsMatchIn(stem)

        fun resolve() {
            val written = answerEvidence.firstOrNull { it.isNotBlank() } ?: return
            answerText = written
            // 1. The answer is (almost exactly) one option's text: "Correct Answer: Serum ceruloplasmin".
            val whole = Fuzzy.bestOption(written, options)
            if (whole != null && whole.second >= 0.95) { answerIndex = whole.first; return }
            // 2. A letter/number, cross-checked with any text after it: "(b) Tibia", "3. Amnion".
            val id = answerIdRx.find(written)
            if (id != null) {
                val c = id.groupValues[1][0]
                val idx = if (c.isDigit()) c - '1' else c.lowercaseChar() - 'a'
                val remainder = id.groupValues[2].trim()
                val byText = if (remainder.isNotEmpty()) Fuzzy.bestOption(remainder, options) else null
                when {
                    idx in options.indices -> {
                        if (byText != null && byText.first != idx && byText.second >= 0.8 && Fuzzy.similarity(remainder, options[idx]) < 0.5) {
                            answerIndex = byText.first; flags += "answer_conflict"
                        } else answerIndex = idx
                    }
                    byText != null -> answerIndex = byText.first
                    else -> flags += "answer_out_of_range"
                }
                return
            }
            // 3. Text that is close to one option and clearly closer than to the others (typos, case).
            if (whole != null) answerIndex = whole.first else flags += "answer_unmatched"
        }

        fun build(): ParsedQuestion {
            if (answerIndex == null) resolve()
            val v = mutableListOf<String>()
            if (stem.isEmpty()) v += "empty_stem"
            if (options.size !in 2..6) v += "option_count_${options.size}"
            if (options.indices.any { options[it].isEmpty() && optionImages.getOrNull(it).isNullOrEmpty() }) v += "empty_option"
            when {
                flags.isNotEmpty() -> v += flags
                answerIndex == null -> v += "no_answer"
            }
            if (options.indices.map { Fuzzy.norm(options[it]) to optionImages.getOrNull(it).orEmpty() }.toSet().size != options.size) v += "duplicate_options"
            if (imageHint.containsMatchIn(stem) && images.isEmpty()) v += "mentions_image"
            return ParsedQuestion(
                number = number,
                page = page,
                y = y,
                endPage = endPage,
                endY = endY,
                x0 = x0,
                x1 = x1,
                stem = stem,
                options = options.toList(),
                answerIndex = answerIndex,
                sections = sections.toMap(),
                flags = v,
                meta = meta.toMap(),
                answerText = answerText,
                images = images.toList(),
                explanationImages = explanationImages.toList(),
                optionImages = if (optionImages.any { it.isNotEmpty() }) optionImages.toList() else emptyList(),
            )
        }
    }
}
