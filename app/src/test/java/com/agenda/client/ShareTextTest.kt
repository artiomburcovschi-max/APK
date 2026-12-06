package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTextTest {

    private val text = ShareText.message()

    @Test
    fun theMessageEndsWithTheSiteLinkExactlyOnce() {
        assertTrue(text.endsWith(ShareText.SITE_URL))
        assertEquals(1, text.split(ShareText.SITE_URL).size - 1)
    }

    @Test
    fun theLinkIsSecureAndPointsAtTheSite() {
        assertEquals("https://artiomburcovschi-max.github.io/grades-site/index.html", ShareText.SITE_URL)
    }

    @Test
    fun theMessageNamesTheAppAndStaysShort() {
        assertTrue(text.contains(ShareText.APP_NAME))
        assertTrue("коротко: ${text.length} знаков", text.length <= 140)
    }

    @Test
    fun theMessageIsOneCleanLine() {
        assertFalse(text.contains("\n"))
        assertFalse(text.contains("  "))
        assertEquals(text.trim(), text)
    }

    // ---------- «Поделиться оценками» ----------

    private val sample = listOf(
        SubjectGrades("Chimie", listOf(9, 10, 8), semester = "Semestrul I"),
        SubjectGrades("Educaţie fizică", emptyList(), semester = "Semestrul I", textMarks = listOf(TextMark.FOARTE_BINE, TextMark.BINE)),
        SubjectGrades("Istorie", listOf(7), semester = "Semestrul I"),
        SubjectGrades("Fizică", emptyList(), semester = "Semestrul I") // без оценок: в текст не попадает
    )

    @Test
    fun gradesTextListsSemesterSubjectsAveragesAndOverall() {
        val lines = ShareText.grades(sample).lines()

        assertEquals("Оценки · ${ShareText.APP_NAME}", lines[0])
        assertTrue(lines.contains("Semestrul I"))
        assertTrue(lines.contains("• Chimie: 9, 10, 8 — среднее 9.00"))
        assertTrue(lines.contains("• Istorie: 7 — среднее 7.00"))
        assertEquals("Общий средний: 8.00", lines.last()) // (9 + 7) / 2: физкультура без настройки не считается
        assertFalse(lines.any { it.contains("Fizică") })
    }

    @Test
    fun textMarksAreShownButHaveNoAverageWhileTheSettingIsOff() {
        val lines = ShareText.grades(sample).lines()

        assertTrue(lines.contains("• Educaţie fizică: Foarte bine, Bine"))
    }

    @Test
    fun textMarksGetAnAverageAndJoinTheOverallWhenTheSettingIsOn() {
        val lines = ShareText.grades(sample, includeTextMarks = true).lines()

        assertTrue(lines.contains("• Educaţie fizică: Foarte bine, Bine — среднее 9.00"))
        assertEquals("Общий средний: 8.33", lines.last()) // (9 + 9 + 7) / 3
    }

    @Test
    fun descriptorSubjectsAreListedButNotCounted() {
        val items = listOf(
            SubjectGrades("Chimie", listOf(10), semester = "Semestrul I"),
            SubjectGrades("Educaţie pentru societate", listOf(25, 27), semester = "Semestrul I")
        )

        val lines = ShareText.grades(items).lines()

        assertTrue(lines.contains("• Educaţie pentru societate: 25, 27 (дескрипторы, не входят в средний)"))
        assertEquals("Общий средний: 10.00", lines.last())
    }

    @Test
    fun semestersAreSeparateBlocksEachWithItsOwnOverall() {
        val items = listOf(
            SubjectGrades("Chimie", listOf(10), semester = "Semestrul I"),
            SubjectGrades("Chimie", listOf(8), semester = "Semestrul II")
        )

        val text = ShareText.grades(items)

        assertTrue(text.contains("Semestrul I\n• Chimie: 10 — среднее 10.00\nОбщий средний: 10.00"))
        assertTrue(text.contains("Semestrul II\n• Chimie: 8 — среднее 8.00\nОбщий средний: 8.00"))
    }

    @Test
    fun noGradesAtAllGivesAShortHonestLine() {
        assertEquals("Оценок пока нет", ShareText.grades(listOf(SubjectGrades("Fizică", emptyList()))))
        assertEquals("Оценок пока нет", ShareText.grades(emptyList()))
    }
}
