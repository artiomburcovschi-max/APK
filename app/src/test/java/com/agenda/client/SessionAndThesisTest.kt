package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionAndThesisTest {

    private fun grades(name: String, scores: List<Int>, semester: String = "Semestrul I", thesis: Int? = null) =
        SubjectGrades(name, scores, semester, thesis = thesis)

    // ---------- откуда теза ----------

    @Test
    fun thePortalThesisBeatsAManualOne() {
        assertEquals(ThesisValue(9, true), SessionLogic.resolve(9, 7))
        assertEquals(ThesisValue(7, false), SessionLogic.resolve(null, 7))
        assertNull(SessionLogic.resolve(null, null))
    }

    @Test
    fun anOutOfRangeThesisIsTreatedAsMissing() {
        assertNull(SessionLogic.resolve(0, 11))
        assertEquals(ThesisValue(5, false), SessionLogic.resolve(12, 5)) // мусор с портала не мешает ручной
    }

    @Test
    fun theManualThesisIsFoundBySemesterAndSubject() {
        val manual = mapOf(ThesisKeys.of("Semestrul I", "Matematica") to 8)
        assertEquals(ThesisValue(8, false), SessionLogic.thesisOf(grades("Matematica", listOf(9)), manual))
        assertNull(SessionLogic.thesisOf(grades("Matematica", listOf(9), semester = "Semestrul II"), manual))
        assertNull(SessionLogic.thesisOf(grades("Istoria", listOf(9)), manual))
    }

    // ---------- итог и строки сессии ----------

    @Test
    fun theFinalGradeIsTheMiddleOfTheAverageAndTheThesis() {
        val rows = SessionLogic.rows(listOf(grades("Matematica", listOf(8, 9), thesis = 10)), emptyMap())
        assertEquals(1, rows.size)
        assertEquals(8.5, rows[0].average, 1e-9)
        assertEquals(9.25, rows[0].finalGrade, 1e-9)
        assertEquals(ThesisValue(10, true), rows[0].thesis)
        assertEquals(2, rows[0].count)
    }

    @Test
    fun withoutAThesisTheFinalGradeEqualsTheAverage() {
        val r = SessionLogic.rows(listOf(grades("Istoria", listOf(7, 8))), emptyMap()).single()
        assertNull(r.thesis)
        assertEquals(r.average, r.finalGrade, 1e-9)
    }

    @Test
    fun subjectsWithoutNumbersAreNotInTheSession() {
        val rows = SessionLogic.rows(listOf(grades("Sport", emptyList(), thesis = 9), grades("Mate", listOf(8))), emptyMap())
        assertEquals(listOf("Mate"), rows.map { it.subject })
    }

    @Test
    fun theRowsKeepTheOrderOfTheList() {
        val rows = SessionLogic.rows(listOf(grades("B", listOf(5)), grades("A", listOf(9)), grades("C", listOf(7))), emptyMap())
        assertEquals(listOf("B", "A", "C"), rows.map { it.subject })
    }

    @Test
    fun theSummaryCountsThesesAndComparesTheOverallAverage() {
        val items = listOf(
            grades("Mate", listOf(8, 8), thesis = 10),   // итог 9
            grades("Istoria", listOf(6)),                // без тезы: 6
            grades("Fizica", listOf(10), thesis = 6)     // итог 8
        )
        val s = SessionLogic.summary(SessionLogic.rows(items, emptyMap()))
        assertEquals(3, s.subjects)
        assertEquals(2, s.withThesis)
        assertEquals((8.0 + 6.0 + 10.0) / 3, s.overallWithout!!, 1e-9)
        assertEquals((9.0 + 6.0 + 8.0) / 3, s.overallFinal!!, 1e-9)
    }

    @Test
    fun anEmptySummaryHasNoAverages() {
        val s = SessionLogic.summary(emptyList())
        assertNull(s.overallFinal)
        assertNull(s.overallWithout)
        assertEquals("Пока нет оценок по предметам.", SessionLogic.summaryText(s))
    }

    @Test
    fun theTextsShowTheNumbers() {
        val withThesis = SessionLogic.rows(listOf(grades("Mate", listOf(8, 9), thesis = 10)), emptyMap()).single()
        assertEquals("Средний 8.50 · Теза 10 (портал) · Итог 9.25", SessionLogic.numbersLine(withThesis))
        val manual = SessionLogic.rows(listOf(grades("Mate", listOf(8, 9))), mapOf(ThesisKeys.of("Semestrul I", "Mate") to 10)).single()
        assertEquals("Средний 8.50 · Теза 10 · Итог 9.25", SessionLogic.numbersLine(manual))
        val none = SessionLogic.rows(listOf(grades("Mate", listOf(8, 9))), emptyMap()).single()
        assertEquals("Средний 8.50 · Тезы нет", SessionLogic.numbersLine(none))
        assertEquals("Теза: 9", SessionLogic.pillText(ThesisValue(9, false)))
        assertEquals("Теза +", SessionLogic.pillText(null))
    }

    @Test
    fun theSummaryTextMentionsTheOverallWithTheses() {
        val s = SessionLogic.summary(SessionLogic.rows(listOf(grades("Mate", listOf(8), thesis = 10), grades("Isto", listOf(6))), emptyMap()))
        assertEquals("Теза выставлена по 1 из 2 предметов\nОбщий средний с тезами: 7.50 (без них 7.00)", SessionLogic.summaryText(s))
        val none = SessionLogic.summary(SessionLogic.rows(listOf(grades("Mate", listOf(8))), emptyMap()))
        assertEquals("Теза выставлена по 0 из 1 предметов\nОбщий средний: 8.00", SessionLogic.summaryText(none))
    }

    // ---------- выбор тезы в окне ----------

    @Test
    fun theChoiceListIsNoThesisThenOneToTen() {
        val labels = SessionLogic.choiceLabels()
        assertEquals(11, labels.size)
        assertEquals("Без тезы", labels[0])
        assertEquals("1", labels[1])
        assertEquals("10", labels[10])
    }

    @Test
    fun theChoiceIndexAndTheThesisMapBackAndForth() {
        assertEquals(0, SessionLogic.checkedIndex(null))
        assertEquals(0, SessionLogic.checkedIndex(0))
        assertEquals(8, SessionLogic.checkedIndex(8)) // пункт 0 «Без тезы», дальше «1»..«10»: оценка 8 стоит на 8-м месте
        for (t in 1..10) assertEquals(t, SessionLogic.thesisFromChoice(SessionLogic.checkedIndex(t)))
        assertNull(SessionLogic.thesisFromChoice(0))
        assertNull(SessionLogic.thesisFromChoice(-1))
        assertNull(SessionLogic.thesisFromChoice(11))
    }

    // ---------- аналитика: средние с тезой ----------

    @Test
    fun subjectAveragesTakeTheThesisIntoAccount() {
        val items = listOf(grades("Mate", listOf(8, 8)), grades("Isto", listOf(6)))
        val avg = Stats.subjectAverages(items) { if (it.subject == "Mate") 10 else null }

        assertEquals(9.0, avg[0].average, 1e-9)    // итог (8 + 10) / 2
        assertEquals(8.0, avg[0].rawAverage, 1e-9) // без тезы
        assertEquals(10, avg[0].thesis)
        assertEquals(2, avg[0].count)
        assertEquals(6.0, avg[1].average, 1e-9)
        assertNull(avg[1].thesis)
        assertEquals(7.5, Stats.overall(avg)!!, 1e-9) // (9 + 6) / 2
    }

    @Test
    fun withoutThesesTheAveragesAreExactlyAsBefore() {
        val items = listOf(grades("Mate", listOf(8, 9)))
        assertEquals(listOf(SubjectAverage("Mate", 8.5, 2)), Stats.subjectAverages(items))
        assertEquals(listOf(SubjectAverage("Mate", 8.5, 2)), Stats.subjectAverages(items) { null })
    }

    // ---------- парсер: теза и неизвестные колонки ----------

    private fun table(vararg rows: String) =
        """<table id="report_table_sem1" aria-label="Semestrul I"><tbody>${rows.joinToString("")}</tbody></table>"""

    private fun row(subject: String, scores: String, media: String, extra: String = "") =
        """<tr><td headers="DISCIPLINA">$subject</td><td headers="LISTA_EVALUATION1">$scores</td><td headers="MED_SEM1">$media</td>$extra</tr>"""

    @Test
    fun aThesisColumnIsReadWhenThePortalGivesOne() {
        val html = table(
            row("Matematica", "8, 9", "8.5", """<td headers="TEZA1">9</td>"""),
            row("Istoria", "7", "", """<td headers="TEZA1"></td>""")
        )
        val list = GradesParser.parse(html)
        assertEquals(9, list[0].thesis)
        assertEquals(listOf(8, 9), list[0].scores) // обычные оценки не задеты
        assertNull(list[1].thesis)
    }

    @Test
    fun anExamColumnCountsToo() {
        val html = table(row("Matematica", "8", "8", """<td headers="EXAMEN1">10</td>"""))
        assertEquals(10, GradesParser.parse(html)[0].thesis)
    }

    @Test
    fun withoutAThesisColumnNothingChanges() {
        val list = GradesParser.parse(table(row("Matematica", "8, 9", "8.5")))
        assertNull(list[0].thesis)
        assertEquals("8.5", list[0].media)
    }

    @Test
    fun onlyAWholeMarkFromOneToTenIsAThesis() {
        assertEquals(9, GradesParser.parseThesis("9"))
        assertEquals(9, GradesParser.parseThesis(" 9 "))
        assertEquals(9, GradesParser.parseThesis("9,00"))
        assertEquals(10, GradesParser.parseThesis("10.0"))
        assertNull(GradesParser.parseThesis("8.5"))
        assertNull(GradesParser.parseThesis("8 9"))
        assertNull(GradesParser.parseThesis("Fără notă"))
        assertNull(GradesParser.parseThesis("0"))
        assertNull(GradesParser.parseThesis("11"))
        assertNull(GradesParser.parseThesis(""))
        assertNull(GradesParser.parseThesis(null))
    }

    @Test
    fun unknownHeadersListsEveryColumnTheParserDoesNotKnow() {
        val html = table(
            row("Matematica", "8", "8", """<td headers="TEZA1">9</td><td headers="OBS EXTRA_COL">x</td>"""),
            row("Istoria", "7", "7", """<td headers="NOTA_FINALA">8</td>""")
        )
        // TEZA1 известна парсеру и в «неизвестные» не попадает
        assertEquals(listOf("OBS", "EXTRA_COL", "NOTA_FINALA"), GradesParser.unknownHeaders(html))
    }

    @Test
    fun theKnownColumnsAreNotUnknown() {
        assertEquals(emptyList<String>(), GradesParser.unknownHeaders(table(row("Matematica", "8", "8"))))
        assertEquals(emptyList<String>(), GradesParser.unknownHeaders("<html></html>"))
    }

    @Test
    fun cellsOutsideTheReportTablesAreIgnored() {
        val html = """<table id="other"><tr><td headers="FOO">1</td></tr></table>""" + table(row("Matematica", "8", "8"))
        assertEquals(emptyList<String>(), GradesParser.unknownHeaders(html))
    }

    @Test
    fun theHeaderLogSpeaksOnceAndAgainOnlyWhenSomethingChanges() {
        val log = UnknownHeaderLog()
        val first = log.messageFor(listOf("NOTA_TEZA1"), false)!!
        assertTrue(first.contains("NOTA_TEZA1"))
        assertTrue(first.contains("не найдена"))
        assertNull(log.messageFor(listOf("NOTA_TEZA1"), false)) // повтор молчит
        assertNull(log.messageFor(listOf("NOTA_TEZA1"), false))
        val found = log.messageFor(listOf("NOTA_TEZA1"), true)!! // теза появилась: сообщаем снова
        assertTrue(found.contains("есть"))
        assertNotEquals(first, found)
        assertTrue(log.messageFor(emptyList(), false)!!.contains("нет"))
    }

    // ---------- кэш ----------

    @Test
    fun theSnapshotKeepsTheThesisAndEverythingElse() {
        val items = listOf(
            SubjectGrades("Matematica", listOf(8, 9), "Semestrul I", "8.5", listOf("2026-10-01", null), listOf(TextMark.BINE), thesis = 9),
            SubjectGrades("Istoria", listOf(7), "Semestrul I")
        )
        val back = SnapshotCodec.decode(SnapshotCodec.encode(items))
        assertEquals(items, back)
        assertEquals(9, back[0].thesis)
        assertNull(back[1].thesis)
    }

    @Test
    fun anOldSnapshotWithoutTheThesisFieldStillLoads() {
        val old = """[{"subject":"Matematica","scores":[8,9],"semester":"Semestrul I","media":"8.5","dates":["2026-10-01",""]}]"""
        val back = SnapshotCodec.decode(old)
        assertEquals(1, back.size)
        assertNull(back[0].thesis)
        assertEquals(listOf("2026-10-01", null), back[0].dates)
    }

    @Test
    fun aBrokenOrEmptySnapshotGivesAnEmptyList() {
        assertTrue(SnapshotCodec.decode(null).isEmpty())
        assertTrue(SnapshotCodec.decode("не json").isEmpty())
        assertTrue(SnapshotCodec.decode("[]").isEmpty())
    }

    @Test
    fun aGarbageThesisInTheSnapshotIsDropped() {
        val raw = """[{"subject":"M","scores":[8],"thesis":42}]"""
        assertNull(SnapshotCodec.decode(raw)[0].thesis)
    }

    @Test
    fun theThesisIsNotWrittenWhenThereIsNone() {
        assertFalse(SnapshotCodec.encode(listOf(SubjectGrades("M", listOf(8)))).contains("thesis"))
    }
}
