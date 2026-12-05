package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Test

class RefreshHistoryTest {

    private val day = 24L * 3600_000
    private val now = 1_800_000_000_000L

    private fun lesson(date: String) = Lesson(date, 1, "08:00", "08:45", "A", "", "", "", emptyList())

    private val withPast = listOf(lesson("2026-10-20"), lesson("2026-11-03"))

    @Test
    fun firstLoginTakesTheWholeHistory() {
        assertEquals(RefreshHistory.FULL_STEPS, RefreshHistory.stepsFor(emptyList(), "2026-11-20", 0, now))
    }

    @Test
    fun noPastMonthsStoredMeansTheHistoryWasNeverLoaded() {
        val onlyThisMonth = listOf(lesson("2026-11-03"), lesson("2026-11-10"))
        assertEquals(RefreshHistory.FULL_STEPS, RefreshHistory.stepsFor(onlyThisMonth, "2026-11-20", now - day, now))
    }

    @Test
    fun withHistoryAndAFreshFullLoadOnlyTheCurrentMonthIsRefreshed() {
        assertEquals(0, RefreshHistory.stepsFor(withPast, "2026-11-20", now - day, now))
    }

    @Test
    fun theEarlyDaysOfAMonthAlsoRefreshThePreviousMonth() {
        assertEquals(1, RefreshHistory.stepsFor(withPast, "2026-11-01", now - day, now))
        assertEquals(1, RefreshHistory.stepsFor(withPast, "2026-11-07", now - day, now))
        assertEquals(0, RefreshHistory.stepsFor(withPast, "2026-11-08", now - day, now))
    }

    @Test
    fun theFullHistoryIsRepeatedEveryFewDays() {
        val almost = now - (RefreshHistory.FULL_EVERY_MS - 1)
        val due = now - RefreshHistory.FULL_EVERY_MS
        assertEquals(0, RefreshHistory.stepsFor(withPast, "2026-11-20", almost, now))
        assertEquals(RefreshHistory.FULL_STEPS, RefreshHistory.stepsFor(withPast, "2026-11-20", due, now))
    }

    @Test
    fun unknownTimeOfTheLastFullLoadMeansDoItOnce() {
        // обновились с версии, где этого времени не хранили: один раз берём всё и запоминаем
        assertEquals(RefreshHistory.FULL_STEPS, RefreshHistory.stepsFor(withPast, "2026-11-20", 0, now))
    }

    @Test
    fun aClockThatWentBackTakesTheWholeHistoryToBeSafe() {
        assertEquals(RefreshHistory.FULL_STEPS, RefreshHistory.stepsFor(withPast, "2026-11-20", now + day, now))
    }

    @Test
    fun theUserCanAskForTheFullRefresh() {
        assertEquals(RefreshHistory.FULL_STEPS, RefreshHistory.stepsFor(withPast, "2026-11-20", now - 1000, now, forceFull = true))
    }

    @Test
    fun anUnreadableDateTakesTheWholeHistory() {
        assertEquals(RefreshHistory.FULL_STEPS, RefreshHistory.stepsFor(withPast, "завтра", now - 1000, now))
    }

    @Test
    fun theYearBoundaryCountsPastMonthsCorrectly() {
        val lessons = listOf(lesson("2026-12-15"))
        // январь 2027: декабрь это прошлый месяц, история есть
        assertEquals(0, RefreshHistory.stepsFor(lessons, "2027-01-20", now - day, now))
        assertEquals(1, RefreshHistory.stepsFor(lessons, "2027-01-03", now - day, now))
        // а в декабре уроки декабря прошлыми не считаются
        assertEquals(RefreshHistory.FULL_STEPS, RefreshHistory.stepsFor(lessons, "2026-12-20", now - day, now))
    }
}
