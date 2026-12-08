package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GradesMergeTest {

    private val s1 = "Semestrul I"
    private val s2 = "Semestrul II"

    // «Сегодня» 6 декабря 2026: известен учебный год 2026–2027 (SchoolYears), границы семестров по плану
    private val bounds = SemesterBounds.build("2026-12-06", null)

    private fun lesson(date: String, subject: String, vararg grades: Int, order: Int = 1, marks: List<TextMark> = emptyList()) =
        Lesson(date, order, "08:00", "08:45", subject, "", "", "", grades.toList(), marks)

    private fun table(subject: String, vararg scores: Int, semester: String = s1, marks: List<TextMark> = emptyList()) =
        SubjectGrades(subject, scores.toList(), semester, textMarks = marks)

    private fun merge(
        reusita: List<SubjectGrades>,
        lessons: List<Lesson> = emptyList(),
        recent: List<RecentEval> = emptyList(),
        b: SemesterBounds = bounds,
        numbers: Map<String, Int> = emptyMap()
    ) = GradesMerge.merge(reusita, lessons, recent, b, numbers)

    // ---------- Reușită пустая: список строится из Agendă ----------

    @Test
    fun emptyTableIsBuiltFromAgendaWithDatesAndSemester() {
        val lessons = listOf(
            lesson("2026-09-10", "Chimie", 9),
            lesson("2026-10-02", "Chimie", 10),
            lesson("2026-12-03", "Chimie", 8),
            lesson("2026-10-05", "Istorie", 7)
        )

        val r = merge(emptyList(), lessons)

        assertEquals(listOf("Chimie", "Istorie"), r.grades.map { it.subject })
        val chimie = r.grades[0]
        assertEquals(listOf(9, 10, 8), chimie.scores)
        assertEquals(listOf<String?>("2026-09-10", "2026-10-02", "2026-12-03"), chimie.dates)
        assertEquals(s1, chimie.semester)
        assertEquals(4, r.addedGrades)
        assertEquals(2, r.addedSubjects)
    }

    @Test
    fun emptyTableSplitsGradesBySemester() {
        val lessons = listOf(
            lesson("2026-12-03", "Chimie", 8),
            lesson("2027-01-15", "Chimie", 7),
            lesson("2027-02-20", "Chimie", 9)
        )

        val r = merge(emptyList(), lessons)

        assertEquals(listOf(s1, s2), r.grades.map { it.semester })
        assertEquals(listOf(8), r.grades[0].scores)
        assertEquals(listOf(7, 9), r.grades[1].scores)
    }

    @Test
    fun winterBreakDatesBelongToTheFirstSemesterAndSummerToTheSecond() {
        val r = merge(emptyList(), listOf(lesson("2026-12-30", "Chimie", 9), lesson("2027-06-20", "Chimie", 10)))

        assertEquals(listOf(9), r.grades.first { it.semester == s1 }.scores)
        assertEquals(listOf(10), r.grades.first { it.semester == s2 }.scores)
    }

    @Test
    fun lessonsFromPreviousYearsAreIgnored() {
        val r = merge(emptyList(), listOf(lesson("2026-05-10", "Chimie", 5), lesson("2026-10-10", "Chimie", 9)))

        assertEquals(listOf(9), r.grades.single().scores)
    }

    @Test
    fun newSubjectsInsideASemesterAreSortedByName() {
        val lessons = listOf(lesson("2026-10-01", "Matematică", 9), lesson("2026-10-02", "Biologie", 8), lesson("2026-10-03", "Chimie", 7))

        assertEquals(listOf("Biologie", "Chimie", "Matematică"), merge(emptyList(), lessons).grades.map { it.subject })
    }

    @Test
    fun nothingAnywhereGivesAnEmptyList() {
        assertTrue(merge(emptyList()).grades.isEmpty())
        assertTrue(merge(emptyList(), listOf(lesson("2026-10-01", "Chimie"))).grades.isEmpty()) // урок без оценок
    }

    // ---------- «Note recente» ----------

    @Test
    fun emptyTableIsBuiltFromNoteRecenteWhenThereAreNoLessons() {
        val recent = listOf(RecentEval("2026-11-20", "Chimie", 10), RecentEval("2026-11-10", "Chimie", 9))

        val r = merge(emptyList(), recent = recent)

        assertEquals(listOf(9, 10), r.grades.single().scores) // от старых к новым
        assertEquals(listOf<String?>("2026-11-10", "2026-11-20"), r.grades.single().dates)
    }

    @Test
    fun noteRecenteDoesNotDuplicateAGradeThatIsInTheCalendarOnTheSameDay() {
        val lessons = listOf(lesson("2026-11-10", "Chimie", 9))
        val recent = listOf(RecentEval("2026-11-10", "Chimie", 9))

        assertEquals(listOf(9), merge(emptyList(), lessons, recent).grades.single().scores)
    }

    @Test
    fun noteRecenteGradeNearACalendarGradeWithTheSameScoreIsTheSameGrade() {
        // дата оценки в «Note recente» может отличаться от даты урока на пару дней
        val lessons = listOf(lesson("2026-11-03", "Chimie", 9))
        val recent = listOf(RecentEval("2026-11-05", "Chimie", 9))

        assertEquals(listOf(9), merge(emptyList(), lessons, recent).grades.single().scores)
    }

    @Test
    fun twoDifferentTensFromNoteRecenteAreBothKept() {
        val recent = listOf(RecentEval("2026-11-20", "Chimie", 10), RecentEval("2026-11-01", "Chimie", 10))

        assertEquals(listOf(10, 10), merge(emptyList(), recent = recent).grades.single().scores)
    }

    @Test
    fun noteRecenteFillsTheMonthsTheCalendarDidNotLoad() {
        val lessons = listOf(lesson("2026-10-02", "Chimie", 9))
        val recent = listOf(RecentEval("2026-11-25", "Chimie", 10)) // ноябрь в календаре не загружен

        assertEquals(listOf(9, 10), merge(emptyList(), lessons, recent).grades.single().scores)
    }

    // ---------- Reușită есть: аккуратное дополнение ----------

    @Test
    fun aCompleteTableIsLeftAsIs() {
        val t = listOf(table("Chimie", 9, 10))
        val lessons = listOf(lesson("2026-09-10", "Chimie", 9), lesson("2026-10-02", "Chimie", 10))

        val r = merge(t, lessons)

        assertEquals(t, r.grades)
        assertEquals(0, r.addedGrades)
    }

    @Test
    fun aGradeNotYetInTheTableIsAppendedWithItsDate() {
        val t = listOf(table("Chimie", 9, 10))
        val lessons = listOf(
            lesson("2026-09-10", "Chimie", 9),
            lesson("2026-10-02", "Chimie", 10),
            lesson("2026-12-03", "Chimie", 8)
        )

        val chimie = merge(t, lessons).grades.single()

        assertEquals(listOf(9, 10, 8), chimie.scores)
        assertEquals(listOf<String?>(null, null, "2026-12-03"), chimie.dates)
        assertEquals(s1, chimie.semester)
    }

    @Test
    fun aTableWithMoreGradesThanTheCalendarIsNotShortenedOrDuplicated() {
        val t = listOf(table("Chimie", 9, 10, 8, 7))
        val lessons = listOf(lesson("2026-12-03", "Chimie", 7)) // в календаре загружен только один месяц

        assertEquals(t, merge(t, lessons).grades)
    }

    @Test
    fun whenEqualScoresArePartlyMissingTheNewestOnesAreTaken() {
        val t = listOf(table("Chimie", 10))
        val lessons = listOf(lesson("2026-09-01", "Chimie", 10), lesson("2026-10-01", "Chimie", 10))

        val chimie = merge(t, lessons).grades.single()

        assertEquals(listOf(10, 10), chimie.scores)
        assertEquals(listOf<String?>(null, "2026-10-01"), chimie.dates)
    }

    @Test
    fun noteRecenteAlsoCompletesAPartialTable() {
        val t = listOf(table("Chimie", 9))
        val recent = listOf(RecentEval("2026-12-01", "Chimie", 10))

        assertEquals(listOf(9, 10), merge(t, recent = recent).grades.single().scores)
    }

    @Test
    fun runningTheMergeTwiceGivesTheSameListWithoutDuplicates() {
        val lessons = listOf(lesson("2026-12-03", "Chimie", 8))
        val once = merge(listOf(table("Chimie", 9)), lessons).grades
        // следующее обновление: портал внёс оценку в таблицу, а календарь прежний
        val twice = merge(listOf(table("Chimie", 9, 8)), lessons).grades

        assertEquals(listOf(9, 8), once.single().scores)
        assertEquals(listOf(9, 8), twice.single().scores)
    }

    // ---------- названия предметов ----------

    @Test
    fun namesAreMatchedIgnoringCaseSpacesAndDiacriticVariants() {
        val t = listOf(table("Educaţie fizică", 9)) // с седилью
        val lessons = listOf(lesson("2026-12-03", "EDUCAȚIE  FIZICĂ", 10)) // с запятой, другой регистр

        val r = merge(t, lessons)

        assertEquals(1, r.grades.size)
        assertEquals("Educaţie fizică", r.grades.single().subject) // название берём из Reușită
        assertEquals(listOf(9, 10), r.grades.single().scores)
    }

    @Test
    fun aShorterNameThatFitsOneTableSubjectIsTheSameSubject() {
        val t = listOf(table("Limba și literatura română", 9), table("Matematică", 8))
        val lessons = listOf(lesson("2026-12-03", "Limba română", 10))

        val r = merge(t, lessons)

        assertEquals(2, r.grades.size)
        assertEquals(listOf(9, 10), r.grades[0].scores)
        assertEquals(0, r.addedSubjects)
    }

    @Test
    fun anAmbiguousNameIsSkippedAndExplainedInTheNotes() {
        val t = listOf(table("Limba română", 9), table("Limba franceză", 8))
        val lessons = listOf(lesson("2026-12-03", "Limba", 10))

        val r = merge(t, lessons)

        assertEquals(t, r.grades)
        assertEquals(1, r.notes.size)
        assertTrue(r.notes[0].contains("Limba"))
    }

    @Test
    fun aSubjectMissingFromTheTableIsAppendedToTheEndOfItsSemester() {
        val t = listOf(table("Chimie", 9), table("Chimie", 8, semester = s2))
        val lessons = listOf(lesson("2026-11-10", "Informatică", 10))

        val r = merge(t, lessons)

        assertEquals(listOf("Chimie", "Informatică", "Chimie"), r.grades.map { it.subject })
        assertEquals(s1, r.grades[1].semester) // блок 1-го семестра не разорван
        assertEquals(1, r.addedSubjects)
    }

    @Test
    fun theMissingSemesterGetsALabelInTheStyleOfTheTable() {
        val t = listOf(table("Chimie", 9, semester = "Semestrul 1"))
        val lessons = listOf(lesson("2027-02-10", "Chimie", 7))

        val r = merge(t, lessons, b = SemesterBounds.build("2027-02-20", null))

        assertEquals(listOf("Semestrul 1", "Semestrul 2"), r.grades.map { it.semester })
    }

    @Test
    fun tableSemesterNumbersFromTheirIdsAreRespected() {
        // название ни о чём не говорит: номер семестра берём по id таблицы (report_table_semN)
        val t = listOf(table("Chimie", 9, semester = "Alfa"), table("Chimie", 8, semester = "Beta"))
        val lessons = listOf(lesson("2027-02-10", "Chimie", 10))

        val r = merge(t, lessons, b = SemesterBounds.build("2027-02-20", null), numbers = mapOf("Alfa" to 1, "Beta" to 2))

        assertEquals(listOf(9), r.grades[0].scores)
        assertEquals(listOf(8, 10), r.grades[1].scores)
    }

    @Test
    fun descriptorSubjectsGetNothingFromTheCalendar() {
        val t = listOf(table("Educaţie pentru societate", 25, 27))
        val lessons = listOf(lesson("2026-12-03", "Educaţie pentru societate", 10))

        assertEquals(t, merge(t, lessons).grades)
    }

    // ---------- текстовые оценки ----------

    @Test
    fun textMarksFromAgendaAreKeptWhenTheTableIsEmpty() {
        val lessons = listOf(
            lesson("2026-10-02", "Educaţie fizică", marks = listOf(TextMark.FOARTE_BINE)),
            lesson("2026-11-02", "Educaţie fizică", marks = listOf(TextMark.BINE))
        )

        val pe = merge(emptyList(), lessons).grades.single()

        assertTrue(pe.scores.isEmpty())
        assertEquals(listOf(TextMark.FOARTE_BINE, TextMark.BINE), pe.textMarks)
    }

    @Test
    fun textMarksAreCompletedWithoutDuplicates() {
        val t = listOf(table("Educaţie fizică", marks = listOf(TextMark.FOARTE_BINE)))
        val lessons = listOf(
            lesson("2026-10-02", "Educaţie fizică", marks = listOf(TextMark.FOARTE_BINE)),
            lesson("2026-11-02", "Educaţie fizică", marks = listOf(TextMark.BINE))
        )

        assertEquals(listOf(TextMark.FOARTE_BINE, TextMark.BINE), merge(t, lessons).grades.single().textMarks)
    }

    @Test
    fun numbersAndTextMarksOnTheSameLessonAreBothMerged() {
        val lessons = listOf(lesson("2026-10-02", "Dezvoltare personală", 9, marks = listOf(TextMark.BINE)))

        val d = merge(emptyList(), lessons).grades.single()

        assertEquals(listOf(9), d.scores)
        assertEquals(listOf(TextMark.BINE), d.textMarks)
    }

    // ---------- порядок и номера семестров ----------

    @Test
    fun tableOrderIsPreservedAndSemestersStayInBlocks() {
        val t = listOf(table("Zoologie", 9), table("Algebră", 8), table("Zoologie", 7, semester = s2))

        assertEquals(listOf("Zoologie", "Algebră", "Zoologie"), merge(t).grades.map { it.subject })
        assertEquals(listOf(s1, s1, s2), merge(t).grades.map { it.semester })
    }

    // ---------- границы семестров ----------

    @Test
    fun boundsFromTheBeginDateOfTheSecondSemester() {
        val b = SemesterBounds.build("2028-02-10", "2028-01-10", plans = emptyList()) // год вне плана
        assertEquals(1, b.semesterOf("2027-10-01"))
        assertEquals(1, b.semesterOf("2027-12-31"))
        assertEquals(2, b.semesterOf("2028-01-10"))
        assertEquals(2, b.semesterOf("2028-03-01"))
        assertEquals(null, b.semesterOf("2027-05-01")) // прошлый учебный год
    }

    @Test
    fun boundsFromTheBeginDateOfTheFirstSemester() {
        val b = SemesterBounds.build("2028-10-10", "2028-09-01", plans = emptyList())
        assertEquals(1, b.semesterOf("2028-09-15"))
        assertEquals(null, b.semesterOf("2028-05-01"))
    }

    @Test
    fun boundsFallBackToTheCalendarRule() {
        val b = SemesterBounds.build("2028-03-10", null, plans = emptyList())
        assertEquals(1, b.semesterOf("2027-10-01"))
        assertEquals(2, b.semesterOf("2028-02-01"))
        assertEquals(null, b.semesterOf("2027-05-01"))
        assertEquals(null, b.semesterOf("мусор"))
    }

    @Test
    fun theKnownYearBeatsTheBeginDate() {
        val b = SemesterBounds.build("2026-12-06", "2026-01-01")
        assertEquals(1, b.semesterOf("2026-10-01"))
        assertEquals(2, b.semesterOf("2027-01-11"))
        assertEquals(1, b.semesterOf("2027-01-10")) // последний день каникул ещё в 1-м
    }

    @Test
    fun semesterLabelsAreReadAndRewritten() {
        assertEquals(1, SemesterLabels.number("Semestrul I"))
        assertEquals(2, SemesterLabels.number("Semestrul II"))
        assertEquals(2, SemesterLabels.number("Semestrul 2"))
        assertEquals(null, SemesterLabels.number("Alfa"))
        assertEquals("Semestrul II", SemesterLabels.sibling("Semestrul I", 2))
        assertEquals("Semestrul 1", SemesterLabels.sibling("Semestrul 2", 1))
        assertEquals("Semestrul I", SemesterLabels.sibling("Alfa", 1))
    }

    @Test
    fun keyIgnoresDiacriticsCaseAndPunctuation() {
        assertEquals(GradesMerge.key("Educaţie fizică"), GradesMerge.key("  EDUCAȚIE   FIZICĂ. "))
    }
}
