package com.examprep.parser

import kotlinx.serialization.Serializable

/**
 * One visual line of page text, in reading order.
 * [page] is 1-based; [y] is the top of the line as a fraction of page height (0 = top, 1 = bottom);
 * [x0]..[x1] its horizontal extent as fractions of page width.
 * A line with [image] set is a picture (that id in the extraction), placed where it sits in the
 * reading order so the parser can attach it to the right question; its [text] is empty.
 */
@Serializable
data class TextLine(
    val page: Int,
    val y: Float,
    val text: String,
    val bold: Boolean = false,
    val x0: Float = 0f,
    val x1: Float = 1f,
    val image: Int? = null,
    /** The line's text colour as 0xRRGGBB when it isn't plain black/grey (answers are often coloured). */
    val color: Int? = null,
)

@Serializable
data class ParsedQuestion(
    val number: Int,
    val page: Int,
    val stem: String,
    val options: List<String>,
    /** 0-based index into [options], or null when no answer was found. */
    val answerIndex: Int?,
    /** Named explanation sections, keyed lower-case: "concept", "explanation", "final answer", "quick recall"… */
    val sections: Map<String, String> = emptyMap(),
    /** Problems found by validation; a question with flags needs review before it is used. */
    val flags: List<String> = emptyList(),
    /** Where the question starts on its page (0 = top, 1 = bottom). */
    val y: Float = 0f,
    /** Where its answer ends: page and height. [page]/[y] to [endPage]/[endY] is the original snippet. */
    val endPage: Int = 0,
    val endY: Float = 1f,
    /** Its horizontal extent (its column on a two-column page), as fractions of page width. */
    val x0: Float = 0f,
    val x1: Float = 1f,
    /** Tags from the PDF: "subject" (from headings), "topic", "chapter", "year"… */
    val meta: Map<String, String> = emptyMap(),
    /** The answer exactly as the PDF wrote it ("Correct Answer: Serum ceruloplasmin"), if any. */
    val answerText: String? = null,
    /** Pictures that belong to the question (ids of image lines in the input). */
    val images: List<Int> = emptyList(),
    /** Pictures inside the answer explanation. */
    val explanationImages: List<Int> = emptyList(),
    /** Per option, its picture(s) when the option is a picture ("A. [graph]"); empty when none has one. */
    val optionImages: List<List<Int>> = emptyList(),
)

enum class QuestionStyle { HEADER, QDOT, BARE }

data class ParseResult(
    val style: QuestionStyle,
    val questions: List<ParsedQuestion>,
)
