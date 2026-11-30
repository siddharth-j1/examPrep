package com.examprep.parser

/**
 * Explanation text keeps the PDF page's hard line breaks ("…require AERB\nclearance or…").
 * Reflow joins wrapped lines into paragraphs, but keeps a break:
 *  - before bullets ("•", "-", "–"), numbered points ("1.", "2)") and "Step 2:" headings,
 *  - before short heading lines ("Key points:"), and after any line ending with ":".
 * Display-only: stored text stays as extracted so it can be compared with the source.
 */
object TextReflow {
    private val blockStart = Regex("""^(?:[•▪●◦*–-]|\d{1,2}[.)]\s|Step\s+\d+\b)""")
    private val bulletNoSpace = Regex("""^([•▪●◦])(?=\S)""")
    private val brokenWord = Regex("""(\p{L})- (\p{Ll})""") // "supraop- tic" → "supraoptic"

    /** "WHO Criteria for SAM (6–59 months):", not a wrapped sentence like "following are met:". */
    private fun isHeading(line: String) = line.endsWith(":") && line.length <= 80 && line.first().isUpperCase()

    fun reflow(text: String): String {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val out = StringBuilder()
        lines.forEachIndexed { i, raw ->
            val line = bulletNoSpace.replace(raw, "$1 ")
            if (i > 0) {
                val prev = lines[i - 1]
                val newBlock = blockStart.containsMatchIn(line) || isHeading(line) || prev.endsWith(":")
                when {
                    newBlock -> out.append('\n')
                    prev.endsWith("-") && line.first().isLowerCase() -> out.setLength(out.length - 1) // re-join "hyphen-\nated"
                    else -> out.append(' ')
                }
            }
            out.append(line)
        }
        return brokenWord.replace(out.toString(), "$1$2")
    }
}
