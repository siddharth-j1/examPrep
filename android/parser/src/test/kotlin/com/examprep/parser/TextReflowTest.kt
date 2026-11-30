package com.examprep.parser

import org.junit.Assert.assertEquals
import org.junit.Test

class TextReflowTest {
    @Test
    fun joinsWrappedLines() {
        assertEquals(
            "Because USG is non-ionizing, it does not require AERB clearance or permission.",
            TextReflow.reflow("Because USG is non-ionizing, it\ndoes not require AERB\nclearance or permission."),
        )
    }

    @Test
    fun keepsBulletsStepsAndHeadings() {
        val input = """
            Step 1: WHO Diagnostic Criteria for SAM:
            According to WHO, SAM is diagnosed when any of the
            following are met:
            1. MUAC <115 mm, corresponding to the RED zone on Shakir
            tape.
            2. Weight-for-height Z-score <−3 SD.
            WHO Criteria for SAM (6–59 months):
            •MUAC<11.5 cm (Red zone).
            •Bilateral pitting pedal edema.
        """.trimIndent()
        val expected = """
            Step 1: WHO Diagnostic Criteria for SAM:
            According to WHO, SAM is diagnosed when any of the following are met:
            1. MUAC <115 mm, corresponding to the RED zone on Shakir tape.
            2. Weight-for-height Z-score <−3 SD.
            WHO Criteria for SAM (6–59 months):
            • MUAC<11.5 cm (Red zone).
            • Bilateral pitting pedal edema.
        """.trimIndent()
        assertEquals(expected, TextReflow.reflow(input))
    }

    @Test
    fun rejoinsHyphenatedWords() {
        assertEquals(
            "damage the supraoptic/paraventricular nuclei of the hypothalamic tract",
            TextReflow.reflow("damage the supraop- tic/paraventricular nuclei of the hypothala-\nmic tract"),
        )
    }
}
