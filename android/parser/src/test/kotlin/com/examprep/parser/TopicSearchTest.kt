package com.examprep.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicSearchTest {
    @Test
    fun relatedTermsForBones() {
        val q = TopicSearch.build("Bones")
        assertEquals(listOf("bones"), q.words)
        assertTrue("osteo" in q.related && "fractur" in q.related)
        assertTrue(q.match!!.startsWith("bones* OR osteo* OR skelet*"))
    }

    @Test
    fun exactWordsOnly() {
        assertEquals("bones*", TopicSearch.build("bones", related = false).match)
    }

    @Test
    fun quotedTopicMeansExactWords() {
        assertEquals("bones*", TopicSearch.build(TopicSearch.exact("bones")).match)
        assertEquals("\"bones\"", TopicSearch.exact("\"bones\""))
    }

    @Test
    fun multipleWordsAreAndedGroups() {
        val q = TopicSearch.build("kidney stone", related = true)
        // OR binds tighter than the implicit AND in FTS4 standard syntax.
        assertEquals("kidney* OR renal* OR nephr* OR glomerul* stone*", q.match)
    }

    @Test
    fun junkInputGivesNoQuery() {
        assertNull(TopicSearch.build("  ? - ").match)
        assertEquals("ca*", TopicSearch.build("Ca++").match) // symbols stripped, short word kept
    }

    @Test
    fun scoringPrefersStemMatches() {
        val p = TopicSearch.build("bone").prefixes
        val inStem = TopicSearch.score(p, "Osteomyelitis of the femur", listOf("a", "b"), listOf())
        val inExplanation = TopicSearch.score(p, "A child with fever", listOf("a", "b"), listOf("osteomyelitis"))
        assertTrue(inStem > inExplanation)
    }
}
