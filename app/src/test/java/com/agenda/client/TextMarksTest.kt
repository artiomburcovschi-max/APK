package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMarksTest {

    @Test
    fun scaleMatchesTheAgreedPoints() {
        assertEquals(10, TextMark.FOARTE_BINE.points)
        assertEquals(8, TextMark.BINE.points)
        assertEquals(6, TextMark.SUFICIENT.points)
        assertEquals(5, TextMark.INSUFICIENT.points)
    }

    @Test
    fun parseUnderstandsWordsCodesAndSpelling() {
        assertEquals(TextMark.FOARTE_BINE, TextMarks.parse("Foarte bine"))
        assertEquals(TextMark.FOARTE_BINE, TextMarks.parse("  FOARTE   BINE "))
        assertEquals(TextMark.FOARTE_BINE, TextMarks.parse("F.B."))
        assertEquals(TextMark.INSUFICIENT, TextMarks.parse("Rău"))
        assertEquals(TextMark.INSUFICIENT, TextMarks.parse("rau"))
    }

    @Test
    fun parseRejectsEverythingElse() {
        assertNull(TextMarks.parse(""))
        assertNull(TextMarks.parse("9"))
        assertNull(TextMarks.parse("Abs"))
        assertNull(TextMarks.parse("bine bine"))
    }

    @Test
    fun codesSurviveTheCacheRoundTrip() {
        for (mark in TextMark.entries) assertEquals(mark, TextMark.fromCode(mark.code))
        assertNull(TextMark.fromCode("ZZ"))
        assertNull(TextMark.fromCode(null))
    }

    @Test
    fun withMarksDoesNothingWhenTheSettingIsOff() {
        val items = listOf(SubjectGrades("Sport", emptyList(), textMarks = listOf(TextMark.BINE)))

        assertEquals(items, TextMarks.withMarks(items, include = false))
    }

    @Test
    fun withMarksAppendsPointsWhenOnAndKeepsDatesAndMarks() {
        val item = SubjectGrades("Sport", listOf(9), dates = listOf("2026-10-01"), textMarks = listOf(TextMark.BINE, TextMark.FOARTE_BINE))

        val result = TextMarks.withMarks(listOf(item), include = true)[0]

        assertEquals(listOf(9, 8, 10), result.scores)
        assertEquals(listOf<String?>("2026-10-01"), result.dates)
        assertEquals(item.textMarks, result.textMarks)
    }

    @Test
    fun withMarksLeavesSubjectsWithoutMarksAlone() {
        val item = SubjectGrades("Chimie", listOf(9, 10))

        assertEquals(listOf(item), TextMarks.withMarks(listOf(item), include = true))
    }

    @Test
    fun scaleNoteMentionsEveryWord() {
        val note = TextMarks.scaleNote()
        assertTrue(note.contains("Foarte bine = 10") && note.contains("Bine = 8") && note.contains("Suficient = 6") && note.contains("Rău = 5"))
    }
}
