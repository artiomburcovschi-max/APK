package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GradeAlertPlannerTest {

    private fun added(subject: String, score: Int, pos: Int = 0) =
        GradeChange(ChangeType.ADDED, "1", subject, pos, null, score)

    private fun modified(subject: String, old: Int, new: Int) =
        GradeChange(ChangeType.MODIFIED, "1", subject, 0, old, new)

    private fun removed(subject: String, old: Int) =
        GradeChange(ChangeType.REMOVED, "1", subject, 0, old, null)

    private fun entry(date: String, no: Int, subject: String) =
        AbsenceEntry(date, no, subject, AbsenceStatus.UNMOTIVATED, 1)

    private fun sem(m: Int, u: Int) = SemesterAbsences(m, u, m + u)

    private fun absences(entries: List<AbsenceEntry> = emptyList(), s1: SemesterAbsences? = sem(0, 1), s2: SemesterAbsences? = null) =
        AbsenceData(entries, s1, s2, emptyList(), null)

    // ---------- оценки ----------

    @Test
    fun oneNewGrade() {
        val a = GradeAlertPlanner.plan(listOf(added("Matematică", 9)), null)!!
        assertEquals("Matematică: новая оценка 9", a.title)
    }

    @Test
    fun severalNewGradesInOneSubject() {
        val a = GradeAlertPlanner.plan(listOf(added("Fizică", 9, 3), added("Fizică", 8, 4)), null)!!
        assertEquals("Fizică: новые оценки 9, 8", a.title)
    }

    @Test
    fun newGradesInDifferentSubjectsAreListedWithARemainder() {
        val changes = listOf(
            added("A", 9), added("B", 8), added("C", 10), added("D", 7), added("E", 6)
        )
        val a = GradeAlertPlanner.plan(changes, null)!!
        assertEquals("Новые оценки: 5", a.title)
        assertEquals("A: 9; B: 8; C: 10 и ещё 2", a.text)
    }

    @Test
    fun aCorrectionAloneIsReportedAsACorrection() {
        val a = GradeAlertPlanner.plan(listOf(modified("Istorie", 7, 8)), null)!!
        assertEquals("Istorie: оценка исправлена", a.title)
        assertEquals("7 → 8", a.text)
    }

    @Test
    fun newGradesWinOverCorrections() {
        val a = GradeAlertPlanner.plan(listOf(modified("A", 7, 8), added("B", 10)), null)!!
        assertEquals("B: новая оценка 10", a.title)
    }

    @Test
    fun aRemovedGradeAloneIsNotWorthANotification() {
        assertNull(GradeAlertPlanner.plan(listOf(removed("A", 5)), null))
    }

    @Test
    fun noChangesNoNotification() {
        assertNull(GradeAlertPlanner.plan(emptyList(), null))
    }

    // ---------- пропуски ----------

    @Test
    fun firstLoadOfAbsencesIsNotNews() {
        assertNull(GradeAlertPlanner.absenceChange(null, absences()))
        assertNull(GradeAlertPlanner.absenceChange(absences(), null))
    }

    @Test
    fun unchangedSummaryMeansNothingNewEvenIfTheListJustAppeared() {
        // подробный список мог дорисоваться позже: это не новые пропуски
        val before = absences(entries = emptyList())
        val after = absences(entries = listOf(entry("2026-11-04", 3, "Matematică")))
        assertNull(GradeAlertPlanner.absenceChange(before, after))
    }

    @Test
    fun aNewAbsenceIsNamed() {
        val before = absences(s1 = sem(0, 1))
        val after = absences(listOf(entry("2026-11-04", 3, "Matematică")), s1 = sem(0, 2))
        val change = GradeAlertPlanner.absenceChange(before, after)!!
        assertEquals(1, change.totalDelta)
        val a = GradeAlertPlanner.plan(emptyList(), change)!!
        assertEquals("Новый пропуск", a.title)
        assertEquals("Matematică, 3 урок, 04.11", a.text)
    }

    @Test
    fun summaryChangedButListNotThereIsAGenericUpdate() {
        val change = GradeAlertPlanner.absenceChange(absences(s1 = sem(0, 1)), absences(s1 = sem(0, 3)))!!
        val a = GradeAlertPlanner.plan(emptyList(), change)!!
        assertEquals("Обновление пропусков", a.title)
        assertEquals("Пропусков стало больше на 2", a.text)
    }

    @Test
    fun statusChangeKeepingTheTotalIsStillAnUpdate() {
        val change = GradeAlertPlanner.absenceChange(absences(s1 = sem(0, 2)), absences(s1 = sem(1, 1)))!!
        assertEquals(0, change.totalDelta)
        assertEquals("Изменилась сводка пропусков", GradeAlertPlanner.plan(emptyList(), change)!!.text)
    }

    @Test
    fun withoutSummariesTheListDecides() {
        val before = absences(s1 = null)
        val same = absences(s1 = null)
        assertNull(GradeAlertPlanner.absenceChange(before, same))
        val after = absences(listOf(entry("2026-11-04", 1, "A"), entry("2026-11-05", 2, "B")), s1 = null)
        val change = GradeAlertPlanner.absenceChange(before, after)!!
        assertNull(change.totalDelta)
        assertEquals("Новые пропуски: 2", GradeAlertPlanner.plan(emptyList(), change)!!.title)
    }

    @Test
    fun manyNewAbsencesAreCutWithARemainder() {
        val list = (1..5).map { entry("2026-11-0$it", it, "S$it") }
        val after = absences(list, s1 = sem(0, 6))
        val a = GradeAlertPlanner.plan(emptyList(), GradeAlertPlanner.absenceChange(absences(), after))!!
        assertEquals("Новые пропуски: 5", a.title)
        assertTrue(a.text.endsWith("и ещё 2"))
    }

    // ---------- вместе ----------

    @Test
    fun gradesAndAbsencesInOneNotification() {
        val change = GradeAlertPlanner.absenceChange(absences(s1 = sem(0, 1)), absences(s1 = sem(0, 2)))
        val a = GradeAlertPlanner.plan(listOf(added("Matematică", 9)), change)!!
        assertEquals("Новые оценки и пропуски", a.title)
        assertEquals("Matematică: новая оценка 9. Обновление пропусков", a.text)
    }

    @Test
    fun shortDateKeepsWeirdInputAsIs() {
        assertEquals("04.11", GradeAlertPlanner.shortDate("2026-11-04"))
        assertEquals("вчера", GradeAlertPlanner.shortDate("вчера"))
    }
}
