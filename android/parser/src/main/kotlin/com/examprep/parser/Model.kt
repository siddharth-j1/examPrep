package com.examprep.parser

import kotlinx.serialization.Serializable

/**
 * One visual line of page text, in reading order.
 * [page] is 1-based; [y] is the top of the line as a fraction of page height (0 = top, 1 = bottom).
 */
@Serializable
data class TextLine(
    val page: Int,
    val y: Float,
    val text: String,
    val bold: Boolean = false,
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
)

enum class QuestionStyle { HEADER, QDOT, BARE }

data class ParseResult(
    val style: QuestionStyle,
    val questions: List<ParsedQuestion>,
)
