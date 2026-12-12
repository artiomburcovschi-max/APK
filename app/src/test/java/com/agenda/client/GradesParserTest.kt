package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GradesParserTest {

    // Собирает HTML одной таблицы так же, как на реальной странице
    // (атрибуты headers скопированы оттуда, оценки выдуманные).
    private fun table(id: String, label: String, vararg rows: String): String =
        """<table id="$id" aria-label="$label"><tbody>${rows.joinToString("")}</tbody></table>"""

    private fun row(subject: String, scores: String, teza: String = "", media: String = "", n: Int = 1): String =
        """<tr>
            <td headers="DISCIPLINA">$subject</td>
            <td headers="LISTA_EVALUATION$n">$scores</td>
            <td headers="TEZA$n">$teza</td>
            <td headers="MED_SEM$n">$media</td>
        </tr>"""

    @Test
    fun normalSubjectWithScores() {
        val html = table("report_table_sem1", "Semestrul I", row("Chimie", "9, 10, 8, 9, 10"))

        val result = GradesParser.parse(html)

        assertEquals(1, result.size)
        assertEquals("Chimie", result[0].subject)
        assertEquals(listOf(9, 10, 8, 9, 10), result[0].scores)
        assertEquals("Semestrul I", result[0].semester)
        assertEquals("", result[0].media)
    }

    // Главный тест на надёжность: колонки стоят в другом порядке.
    // Парсер по номерам колонок на нём падал бы, парсер по headers проходит.
    @Test
    fun columnsInDifferentOrderStillParse() {
        val html = """
            <table id="report_table_sem1" aria-label="Semestrul I"><tbody>
              <tr>
                <td headers="MED_SEM1">9.2</td>
                <td headers="LISTA_EVALUATION1">9, 10</td>
                <td headers="TEZA1"></td>
                <td headers="DISCIPLINA">Matematică</td>
              </tr>
            </tbody></table>
        """.trimIndent()

        val result = GradesParser.parse(html)

        assertEquals(1, result.size)
        assertEquals("Matematică", result[0].subject)
        assertEquals(listOf(9, 10), result[0].scores)
        assertEquals("9.2", result[0].media)
    }

    @Test
    fun emptyScoresGiveEmptyList() {
        val html = table("report_table_sem1", "Semestrul I", row("Educație fizică", ""))

        val result = GradesParser.parse(html)

        assertEquals(1, result.size)
        assertTrue(result[0].scores.isEmpty())
    }

    @Test
    fun faraNotaStaysInMedia() {
        val html = table("report_table_sem1", "Semestrul I", row("Dezvoltare personală", "", media = "Fără notă"))

        assertEquals("Fără notă", GradesParser.parse(html)[0].media)
    }

    @Test
    fun twoSemestersAreBothParsed() {
        val html = table("report_table_sem1", "Semestrul I", row("Chimie", "9, 10")) +
                table("report_table_sem2", "Semestrul II", row("Chimie", "8", n = 2))

        val result = GradesParser.parse(html)

        assertEquals(2, result.size)
        assertEquals("Semestrul I", result[0].semester)
        assertEquals("Semestrul II", result[1].semester)
        assertEquals(listOf(8), result[1].scores)
    }

    @Test
    fun rowWithoutSubjectCellIsSkipped() {
        val html = """
            <table id="report_table_sem1" aria-label="Semestrul I"><tbody>
              <tr><td></td></tr>
              <tr><td headers="DISCIPLINA">Informatica</td><td headers="LISTA_EVALUATION1">10</td></tr>
            </tbody></table>
        """.trimIndent()

        val result = GradesParser.parse(html)

        assertEquals(1, result.size)
        assertEquals("Informatica", result[0].subject)
    }

    @Test
    fun garbageInScoresIsIgnored() {
        val html = table("report_table_sem1", "Semestrul I", row("Fizica", "9, abc, 10"))

        assertEquals(listOf(9, 10), GradesParser.parse(html)[0].scores)
    }

    @Test
    fun missingLabelGivesEmptySemester() {
        val html = """<table id="report_table_sem1"><tbody>
            <tr><td headers="DISCIPLINA">Biologie</td><td headers="LISTA_EVALUATION1">10</td></tr>
        </tbody></table>"""

        assertEquals("", GradesParser.parse(html)[0].semester)
    }

    @Test
    fun htmlWithoutTablesReturnsEmpty() {
        val result = GradesParser.parse("<html><body><div>Нет таблиц с оценками</div></body></html>")
        assertTrue(result.isEmpty())
    }

    // ---------- текстовые оценки (квалификативы) ----------

    @Test
    fun textMarksAreCapturedInsteadOfBeingDropped() {
        val html = table("report_table_sem1", "Semestrul I", row("Educaţie fizică", "Foarte bine, Bine"))

        val result = GradesParser.parse(html)

        assertEquals(1, result.size)
        assertTrue(result[0].scores.isEmpty())
        assertEquals(listOf(TextMark.FOARTE_BINE, TextMark.BINE), result[0].textMarks)
    }

    @Test
    fun numbersAndTextMarksInOneCellAreSplitAndNumberOrderIsKept() {
        val html = table("report_table_sem1", "Semestrul I", row("Dezvoltare personală", "10, FB, 9, Suficient, 8"))

        val subject = GradesParser.parse(html)[0]

        assertEquals(listOf(10, 9, 8), subject.scores) // порядок чисел прежний: по нему к оценкам привязываются даты
        assertEquals(listOf(TextMark.FOARTE_BINE, TextMark.SUFICIENT), subject.textMarks)
    }

    @Test
    fun textMarksIgnoreCaseAndDiacritics() {
        val html = table(
            "report_table_sem1", "Semestrul I",
            row("A", "FOARTE BINE, bine, SUFICIENT"),
            row("B", "Insuficient, I, Rău, rau, RĂU")
        )

        val result = GradesParser.parse(html)

        assertEquals(listOf(TextMark.FOARTE_BINE, TextMark.BINE, TextMark.SUFICIENT), result[0].textMarks)
        assertEquals(List(5) { TextMark.INSUFICIENT }, result[1].textMarks)
    }

    @Test
    fun shortCodesAreRecognised() {
        val html = table("report_table_sem1", "Semestrul I", row("A", "FB, B, S, I"))

        assertEquals(
            listOf(TextMark.FOARTE_BINE, TextMark.BINE, TextMark.SUFICIENT, TextMark.INSUFICIENT),
            GradesParser.parse(html)[0].textMarks
        )
    }

    @Test
    fun unknownWordsAndEmptyPartsAreStillIgnored() {
        val html = table("report_table_sem1", "Semestrul I", row("A", "9, , Abs, N, foarte bine bine, 10"))

        val subject = GradesParser.parse(html)[0]

        assertEquals(listOf(9, 10), subject.scores)
        assertTrue(subject.textMarks.isEmpty())
    }

    @Test
    fun numericOnlySubjectsHaveNoTextMarks() {
        val html = table("report_table_sem1", "Semestrul I", row("Chimie", "9, 10, 8"))

        assertTrue(GradesParser.parse(html)[0].textMarks.isEmpty())
    }

    // ---------- номера семестров и дата начала семестра (для слияния оценок) ----------

    @Test
    fun semesterNumbersComeFromTheTableIds() {
        val html = table("report_table_sem1", "Alfa", row("Chimie", "9")) +
            table("report_table_sem2", "Beta", row("Chimie", "8", n = 2))

        assertEquals(mapOf("Alfa" to 1, "Beta" to 2), GradesParser.semesterNumbers(html))
    }

    @Test
    fun beginSemesterDateIsReadFromTheHiddenField() {
        val html = """<input type="hidden" id="P1_BEGIN_SEMESTER_DATE" value="11.01.2027">"""

        assertEquals("2027-01-11", GradesParser.beginSemesterIso(html))
        assertEquals(null, GradesParser.beginSemesterIso("<html></html>"))
        assertEquals(null, GradesParser.beginSemesterIso("""<input id="P1_BEGIN_SEMESTER_DATE" value="не дата">"""))
    }

    @Test
    fun anEmptyOrMissingTableStillParsesToAnEmptyListSoTheMergeCanTakeOver() {
        assertTrue(GradesParser.parse("<html><body>нет таблицы</body></html>").isEmpty())
        assertTrue(GradesParser.parse(table("report_table_sem1", "Semestrul I")).isEmpty())
    }

    // ---------- теза: колонка TEZA1 / TEZA2 с живого портала ----------

    @Test
    fun theThesisIsReadFromTheTeza1Column() {
        val html = table("report_table_sem1", "Semestrul I", row("Chimie", "9, 10", teza = "9", media = "9.5"))

        val subject = GradesParser.parse(html).single()

        assertEquals(9, subject.thesis)
        assertEquals(listOf(9, 10), subject.scores) // оценки не задеты
        assertEquals("9.5", subject.media)
    }

    @Test
    fun theSecondSemesterThesisComesFromTeza2() {
        val html = table("report_table_sem2", "Semestrul II", row("Fizica", "8", teza = "10", n = 2))

        assertEquals(10, GradesParser.parse(html).single().thesis)
    }

    @Test
    fun anEmptyTezaCellMeansNoThesis() {
        val html = table("report_table_sem1", "Semestrul I", row("Chimie", "9, 10", teza = ""))

        assertEquals(null, GradesParser.parse(html).single().thesis)
    }

    @Test
    fun theTezaColumnIsNotAnUnknownHeader() {
        val html = table("report_table_sem1", "Semestrul I", row("Chimie", "9", teza = "9")) +
            table("report_table_sem2", "Semestrul II", row("Fizica", "8", teza = "10", n = 2))

        assertEquals(emptyList<String>(), GradesParser.unknownHeaders(html))
    }

    @Test
    fun aColumnThatOnlyContainsTezaIsNotTheThesisAndIsReportedAsUnknown() {
        // искать надо по префиксу: чужая колонка «...TEZA...» посередине имени тезой не считается
        val html = """<table id="report_table_sem1" aria-label="Semestrul I"><tbody><tr>
            <td headers="DISCIPLINA">Chimie</td><td headers="LISTA_EVALUATION1">9</td>
            <td headers="MEDIA_TEZA1">7</td></tr></tbody></table>"""

        assertEquals(null, GradesParser.parse(html).single().thesis)
        assertEquals(listOf("MEDIA_TEZA1"), GradesParser.unknownHeaders(html))
    }
}
