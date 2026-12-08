package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SchoolYearTest {

    private val plan = SchoolYears.Y2026_2027

    private fun rows(today: String) = SchoolYearLogic.rows(plan, today)
    private fun row(today: String, kind: HolidayKind) = rows(today).first { it.holiday.kind == kind }

    // ---------- даты ----------

    @Test
    fun dayNumberCountsFromTheEpochAndHandlesLeapYears() {
        assertEquals(0, SchoolYearLogic.dayNumber("1970-01-01"))
        assertEquals(1, SchoolYearLogic.dayNumber("1970-01-02"))
        assertEquals(2, SchoolYearLogic.daysBetween("2028-02-28", "2028-03-01")) // 2028 високосный
        assertEquals(1, SchoolYearLogic.daysBetween("2027-02-28", "2027-03-01"))
        assertEquals(365, SchoolYearLogic.daysBetween("2026-09-01", "2027-09-01"))
        assertEquals(-5, SchoolYearLogic.daysBetween("2026-12-10", "2026-12-05"))
    }

    @Test
    fun brokenDatesGiveNull() {
        assertNull(SchoolYearLogic.dayNumber(""))
        assertNull(SchoolYearLogic.dayNumber("2026-13-01"))
        assertNull(SchoolYearLogic.dayNumber("26-12-01"))
        assertNull(SchoolYearLogic.daysBetween("x", "2026-12-01"))
    }

    // ---------- данные года ----------

    @Test
    fun builtInYearsAreConsistent() {
        for (p in SchoolYears.ALL) assertEquals(p.title, emptyList<String>(), SchoolYearLogic.problems(p))
    }

    @Test
    fun problemsCatchesBrokenData() {
        val broken = SchoolYearPlan(
            "x",
            listOf(Semester(1, "2026-09-01", "2026-12-24"), Semester(2, "2026-12-20", "2027-05-31")),
            listOf(Holiday(HolidayKind.WINTER, "2027-01-10", "2026-12-25"))
        )
        val found = SchoolYearLogic.problems(broken)
        assertTrue(found.any { it.contains("пересекаются") })
        assertTrue(found.any { it.contains("неверные даты") })
    }

    @Test
    fun theYear20262027HasTheFiveKindsInOrder() {
        assertEquals(
            listOf(HolidayKind.AUTUMN, HolidayKind.WINTER, HolidayKind.SPRING, HolidayKind.EASTER, HolidayKind.SUMMER),
            rows("2026-12-06").map { it.holiday.kind }
        )
    }

    @Test
    fun planForCoversTheWholeYearAndNothingElse() {
        assertNull(SchoolYearLogic.planFor("2026-08-31"))
        assertNotNull(SchoolYearLogic.planFor("2026-09-01"))
        assertNotNull(SchoolYearLogic.planFor("2027-08-31"))
        assertNull(SchoolYearLogic.planFor("2027-09-01"))
        assertNull(SchoolYearLogic.planFor("мусор"))
    }

    // ---------- статусы ----------

    @Test
    fun statusesOnTheDayTheseWordsWereWritten() {
        assertEquals(HolidayStatus.PAST, row("2026-12-06", HolidayKind.AUTUMN).status)
        val winter = row("2026-12-06", HolidayKind.WINTER)
        assertEquals(HolidayStatus.UPCOMING, winter.status)
        assertEquals(19, winter.daysUntil)
        assertEquals("через 19 дней", SchoolYearLogic.statusText(winter))
        assertEquals("прошли", SchoolYearLogic.statusText(row("2026-12-06", HolidayKind.AUTUMN)))
    }

    @Test
    fun ongoingHolidayCountsTodayAndTheLastDay() {
        val first = row("2026-10-24", HolidayKind.AUTUMN)
        assertEquals(HolidayStatus.ONGOING, first.status)
        assertEquals(9, first.daysLeft) // 24.10 ... 01.11 = 9 дней, считая сегодня
        assertEquals(9, first.length)
        val last = row("2026-11-01", HolidayKind.AUTUMN)
        assertEquals(HolidayStatus.ONGOING, last.status)
        assertEquals(1, last.daysLeft)
        assertEquals("идут сейчас", SchoolYearLogic.statusText(last))
        assertTrue(SchoolYearLogic.detailText(last).endsWith("сегодня последний день"))
        assertEquals(HolidayStatus.PAST, row("2026-11-02", HolidayKind.AUTUMN).status)
    }

    @Test
    fun tomorrowIsWrittenAsTomorrow() {
        assertEquals("завтра", SchoolYearLogic.statusText(row("2026-12-24", HolidayKind.WINTER)))
        assertEquals("через 2 дня", SchoolYearLogic.statusText(row("2026-12-23", HolidayKind.WINTER)))
    }

    @Test
    fun detailTextShowsRangeAndLength() {
        assertEquals("25.12 – 10.01 · 17 дней", SchoolYearLogic.detailText(row("2026-12-06", HolidayKind.WINTER)))
        assertEquals("01.03 – 08.03 · 8 дней", SchoolYearLogic.detailText(row("2026-12-06", HolidayKind.SPRING)))
    }

    @Test
    fun nextRowPrefersTheOngoingOneThenTheFirstUpcoming() {
        assertEquals(HolidayKind.WINTER, SchoolYearLogic.nextRow(rows("2026-12-06"))!!.holiday.kind)
        assertEquals(HolidayKind.AUTUMN, SchoolYearLogic.nextRow(rows("2026-10-30"))!!.holiday.kind)
        assertNull(SchoolYearLogic.nextRow(rows("2027-08-31")).takeIf { it?.status != HolidayStatus.ONGOING })
    }

    // ---------- подсказка на «Главной» ----------

    @Test
    fun hintIsHiddenWhileTheNextHolidayIsFarAway() {
        assertNull(SchoolYearLogic.homeHint(plan, "2026-12-06")) // до зимних 19 дней
        assertNull(SchoolYearLogic.homeHint(plan, "2026-12-10")) // 15 дней
    }

    @Test
    fun hintAppearsAtExactly14DaysAndCountsDown() {
        assertEquals("Зимние каникулы через 14 дней (с 25.12)", SchoolYearLogic.homeHint(plan, "2026-12-11"))
        assertEquals("Зимние каникулы через 2 дня (с 25.12)", SchoolYearLogic.homeHint(plan, "2026-12-23"))
        assertEquals("Зимние каникулы начинаются завтра (с 25.12)", SchoolYearLogic.homeHint(plan, "2026-12-24"))
    }

    @Test
    fun hintDuringTheHolidayShowsHowManyDaysAreLeft() {
        assertEquals("Сейчас зимние каникулы: ещё 17 дней (до 10.01)", SchoolYearLogic.homeHint(plan, "2026-12-25"))
        assertEquals("Сейчас зимние каникулы: ещё 2 дня (до 10.01)", SchoolYearLogic.homeHint(plan, "2027-01-09"))
        assertEquals("Сейчас зимние каникулы: сегодня последний день", SchoolYearLogic.homeHint(plan, "2027-01-10"))
    }

    @Test
    fun hintSwitchesToTheNextHolidayAfterOneEnds() {
        assertNull(SchoolYearLogic.homeHint(plan, "2027-01-11")) // до весенних почти два месяца
        assertEquals("Весенние каникулы через 14 дней (с 01.03)", SchoolYearLogic.homeHint(plan, "2027-02-15"))
        assertEquals("Пасхальные каникулы через 7 дней (с 01.05)", SchoolYearLogic.homeHint(plan, "2027-04-24"))
    }

    @Test
    fun hintForTheSummerAndOutsideTheKnownYear() {
        assertEquals("Летние каникулы через 14 дней (с 01.06)", SchoolYearLogic.homeHint(plan, "2027-05-18"))
        assertNull(SchoolYearLogic.homeHint(null, "2026-12-11"))
        assertNull(SchoolYearLogic.homeHint(SchoolYearLogic.planFor("2030-01-01"), "2030-01-01"))
    }

    @Test
    fun theThresholdIsAParameter() {
        assertEquals("Зимние каникулы через 19 дней (с 25.12)", SchoolYearLogic.homeHint(plan, "2026-12-06", thresholdDays = 20))
        assertNull(SchoolYearLogic.homeHint(plan, "2026-12-11", thresholdDays = 13))
    }

    // ---------- семестры ----------

    @Test
    fun phaseInsideTheFirstSemesterCountsDaysToItsEnd() {
        val p = SchoolYearLogic.phase(plan, "2026-12-06")!!
        assertEquals(Phase.IN_SEMESTER, p.phase)
        assertEquals(1, p.semester)
        assertEquals(18, p.days)
        assertEquals("Идёт 1-й семестр: до конца ещё 18 дней (24.12)", SchoolYearLogic.phaseText(p))
    }

    @Test
    fun phaseOnTheLastDayOfASemester() {
        val p = SchoolYearLogic.phase(plan, "2026-12-24")!!
        assertEquals(0, p.days)
        assertEquals("Идёт 1-й семестр: сегодня его последний день", SchoolYearLogic.phaseText(p))
    }

    @Test
    fun phaseBetweenSemestersPointsToTheNextOne() {
        val p = SchoolYearLogic.phase(plan, "2027-01-05")!!
        assertEquals(Phase.BETWEEN_SEMESTERS, p.phase)
        assertEquals(2, p.semester)
        assertEquals(6, p.days)
        assertEquals("Между семестрами: 2-й начнётся через 6 дней (11.01)", SchoolYearLogic.phaseText(p))
        assertEquals("Между семестрами: 2-й начнётся завтра (11.01)", SchoolYearLogic.phaseText(SchoolYearLogic.phase(plan, "2027-01-10")!!))
    }

    @Test
    fun phaseBeforeAndAfterTheYear() {
        assertEquals(Phase.BEFORE_YEAR, SchoolYearLogic.phase(plan, "2026-08-20")!!.phase)
        assertEquals("Учебный год начнётся через 12 дней (01.09)", SchoolYearLogic.phaseText(SchoolYearLogic.phase(plan, "2026-08-20")!!))
        assertEquals(Phase.AFTER_YEAR, SchoolYearLogic.phase(plan, "2027-06-15")!!.phase)
        assertEquals("Учебный год закончился", SchoolYearLogic.phaseText(SchoolYearLogic.phase(plan, "2027-06-15")!!))
    }

    @Test
    fun phaseInTheSecondSemester() {
        val p = SchoolYearLogic.phase(plan, "2027-01-11")!!
        assertEquals(Phase.IN_SEMESTER, p.phase)
        assertEquals(2, p.semester)
        assertEquals(140, p.days)
    }
}
