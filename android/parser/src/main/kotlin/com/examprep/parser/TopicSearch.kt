package com.examprep.parser

/**
 * Turns what the student types ("bones", "kidney stone") into an SQLite FTS4 MATCH expression.
 *
 * - Each word becomes a prefix term ("bones" → bones*, which the porter tokenizer reads as bone*).
 * - With [related] on, a word that matches a body-system keyword also matches its medical roots,
 *   so "bones" finds questions about osteomyelitis, fractures, the femur… even if "bone" never appears.
 * - FTS4 standard syntax: OR binds tighter than the implicit AND, so "bone* OR osteo* stone*" means
 *   (bone OR osteo) AND stone, with no parentheses needed (Android's SQLite may lack the enhanced syntax).
 */
object TopicSearch {
    data class Query(
        /** FTS4 MATCH expression, or null when there's nothing to search for. */
        val match: String?,
        /** The words the student typed, cleaned. */
        val words: List<String>,
        /** Extra roots added for related-term matching, for showing "Also matching: …". */
        val related: List<String>,
        /** Every prefix used, for highlighting and ranking. */
        val prefixes: List<String>,
    )

    /** Keyword → related roots (each used as a prefix). Kept short and high-precision. */
    val RELATED: Map<String, List<String>> = mapOf(
        "bone" to listOf("osteo", "skelet", "fractur", "ossif", "femur", "humer", "tibia", "vertebr", "skull"),
        "heart" to listOf("cardi", "myocard", "coronar", "arrhythm", "valv"),
        "kidney" to listOf("renal", "nephr", "glomerul"),
        "liver" to listOf("hepat", "cirrho", "biliar"),
        "lung" to listOf("pulmon", "respirat", "bronch", "pneumo"),
        "brain" to listOf("cerebr", "neuro", "encephal"),
        "nerve" to listOf("neuro", "neural", "palsy"),
        "blood" to listOf("haemat", "hemat", "anemi", "anaemi", "coagul", "platelet"),
        "skin" to listOf("dermat", "cutane"),
        "eye" to listOf("ocular", "ophthalm", "retin", "cornea", "glaucom"),
        "ear" to listOf("cochlea", "hearing", "audiometr", "tympan", "otitis"),
        "child" to listOf("pediatr", "paediatr", "infant", "neonat", "newborn"),
        "pregnan" to listOf("obstet", "gestat", "antenatal", "fetal", "foetal"),
        "infection" to listOf("infect", "bacter", "viral", "virus", "fung", "parasit"),
        "cancer" to listOf("tumor", "tumour", "malignan", "carcinom", "sarcom", "lymphom", "neoplas"),
        "hormone" to listOf("hormon", "endocrin", "thyroid", "pituitar", "adrenal"),
        "muscle" to listOf("muscul", "myopath", "myositis"),
        "joint" to listOf("arthr", "synovi"),
        "tooth" to listOf("teeth", "dental"),
        "stomach" to listOf("gastr", "peptic"),
        "intestin" to listOf("bowel", "colon", "enter"),
        "drug" to listOf("pharmac", "dose", "toxic"),
    )

    private val nonWord = Regex("""[^\p{L}\p{N}]+""")

    /** A topic wrapped in quotes ("\"bones\"") means exact words only, wherever the topic is used. */
    fun exact(text: String): String = "\"" + text.trim().trim('"') + "\""

    fun build(text: String, related: Boolean = true): Query {
        val quoted = text.trim().let { it.length >= 2 && it.startsWith('"') && it.endsWith('"') }
        @Suppress("NAME_SHADOWING") val related = related && !quoted
        val words = text.lowercase().split(nonWord).filter { it.length >= 2 }.distinct().take(6)
        if (words.isEmpty()) return Query(null, emptyList(), emptyList(), emptyList())
        val extra = mutableListOf<String>()
        val groups = words.map { w ->
            val roots = if (related && w.length >= 3) relatedRoots(w) else emptyList()
            extra += roots
            (listOf(w) + roots).distinct()
        }
        val match = groups.joinToString(" ") { g -> g.joinToString(" OR ") { "$it*" } }
        return Query(match, words, extra.distinct(), groups.flatten().distinct())
    }

    private fun relatedRoots(word: String): List<String> =
        RELATED.entries
            .filter { (key, _) -> word.startsWith(key) || (key.startsWith(word) && word.length >= 4) }
            .flatMap { it.value }
            .filter { it != word }

    /**
     * Relevance score for ranking results: matches in the question count most, then the options,
     * then the explanation.
     */
    fun score(prefixes: List<String>, stem: String, options: List<String>, sections: Collection<String>): Int {
        if (prefixes.isEmpty()) return 0
        val rx = Regex("""\b(?:${prefixes.joinToString("|") { Regex.escape(it) }})""", RegexOption.IGNORE_CASE)
        return 6 * rx.findAll(stem).count() +
            3 * options.sumOf { rx.findAll(it).count() } +
            sections.sumOf { rx.findAll(it).count() }
    }
}
