package com.examprep.parser

/** Text clean-up applied to every line before parsing. */
object TextNormalizer {
    // Zero-width spaces/joiners, word joiner, BOM, soft hyphen: invisible, but they break matching.
    private val invisible = Regex("[\\u00AD\\u200B-\\u200F\\u2060-\\u2064\\uFEFF]")
    private val spaces = Regex("[\\s\\u00A0\\u2000-\\u200A\\u202F\\u205F\\u3000]+")

    /**
     * Folds the look-alike characters PDFs use for plain text: full-width "Ａ１" → "A1", ligatures
     * "ﬁ" → "fi", circled/parenthesised markers "①" "⑴" "Ⓐ" "⒜" → "(1)" "(a)". Deliberately NOT full
     * Unicode NFKC: that would turn "10⁹/L" into "109/L", "m²" into "m2" and "µg" into "μg".
     */
    private fun fold(c: Char): String? = when (c) {
        in '\uFF01'..'\uFF5E' -> (c - 0xFEE0).toString()              // full-width ASCII
        in '\uFB00'..'\uFB06' -> java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFKC)
        in '\u2460'..'\u2473' -> "(${c - '\u2460' + 1})"              // ① … ⑳
        in '\u2474'..'\u2487' -> "(${c - '\u2474' + 1})"              // ⑴ … ⒇
        in '\u2488'..'\u249B' -> "${c - '\u2488' + 1}."               // ⒈ … ⒛
        in '\u249C'..'\u24B5' -> "(${'a' + (c - '\u249C')})"          // ⒜ … ⒵
        in '\u24B6'..'\u24CF' -> "(${'A' + (c - '\u24B6')})"          // Ⓐ … Ⓩ
        in '\u24D0'..'\u24E9' -> "(${'a' + (c - '\u24D0')})"          // ⓐ … ⓩ
        in '\u2776'..'\u277F' -> "(${c - '\u2776' + 1})"              // ❶ … ❿
        '\u2010', '\u2011' -> "-"                                      // hyphen look-alikes
        else -> null
    }

    /** Folded look-alikes, invisible characters removed, every kind of space collapsed to one. */
    fun clean(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in invisible.replace(s, "")) {
            val f = fold(c)
            if (f != null) sb.append(f) else sb.append(c)
        }
        return spaces.replace(sb, " ").trim()
    }
}

/** Fuzzy text similarity, used to match an answer written as text to one of the options. */
object Fuzzy {
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    fun norm(s: String): String = nonWord.replace(s.lowercase(), " ").trim()
    private fun tokens(s: String): Set<String> = norm(s).split(' ').filter { it.isNotEmpty() }.toSet()

    /**
     * 0..1. The best of: exact match after normalising, containment (one inside the other), word-set
     * overlap (Jaccard), and character edit similarity (catches typos like "hemoglobinemia" vs
     * "methemoglobinemia").
     */
    fun similarity(a: String, b: String): Double {
        val na = norm(a); val nb = norm(b)
        if (na.isEmpty() || nb.isEmpty()) return 0.0
        if (na == nb) return 1.0
        val contain = if (minOf(na.length, nb.length) >= 4 && (na.contains(nb) || nb.contains(na))) {
            0.85 + 0.1 * minOf(na.length, nb.length) / maxOf(na.length, nb.length)
        } else 0.0
        val ta = tokens(a); val tb = tokens(b)
        val jaccard = (ta intersect tb).size.toDouble() / (ta union tb).size
        val edit = 1.0 - levenshtein(na, nb).toDouble() / maxOf(na.length, nb.length)
        return maxOf(contain, jaccard, edit)
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a.length > 300 || b.length > 300) return maxOf(a.length, b.length) // not worth it
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /**
     * Index of the option [text] refers to, or null when no option is a clear winner
     * (best ≥ 0.6 and ahead of the runner-up by ≥ 0.15, or near-exact).
     */
    fun bestOption(text: String, options: List<String>): Pair<Int, Double>? {
        if (options.isEmpty() || norm(text).isEmpty()) return null
        val scores = options.map { similarity(text, it) }
        val best = scores.indices.maxBy { scores[it] }
        val runnerUp = scores.filterIndexed { i, _ -> i != best }.maxOrNull() ?: 0.0
        val s = scores[best]
        return if (s >= 0.95 || (s >= 0.6 && s - runnerUp >= 0.15)) best to s else null
    }
}
