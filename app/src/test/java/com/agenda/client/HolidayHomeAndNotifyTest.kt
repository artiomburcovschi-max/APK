package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HolidayHomeAndNotifyTest {

    private val plan = SchoolYears.Y2026_2027
    private val plans = listOf(plan)

    // ---------- карточка на «Главной» ----------

    @Test
    fun theCardAppearsWhenHolidaysStartWithinTwoWeeks() {
        val card = SchoolYearLogic.homeCard(plan, "2026-12-20")!!
        assertEquals("Зимние каникулы через 5 дней (с 25.12)", card.title)
        assertEquals("25.12 – 10.01 · 17 дней", card.detail)
        assertFalse(card.ongoing)
    }

    @Test
    fun theCardShowsOngoingHolidaysWithTheDaysLeft() {
        val card = SchoolYearLogic.homeCard(plan, "2026-12-30")!!
        assertEquals("Сейчас зимние каникулы: ещё 12 дней (до 10.01)", card.title)
        assertEquals("25.12 – 10.01 · 17 дней", card.detail)
        assertTrue(card.ongoing)
    }

    @Test
    fun theCardIsHiddenWhenHolidaysAreFarOrThereIsNoYear() {
        assertNull(SchoolYearLogic.homeCard(plan, "2026-11-20"))   // зимние только через 35 дней
        assertNull(SchoolYearLogic.homeCard(null, "2026-12-20"))   // года в приложении нет
        assertNull(SchoolYearLogic.homeCard(plan, "2027-09-15"))   // всё позади (за пределами плана)
    }

    @Test
    fun theCardUsesTheSameThresholdAsTheOldHint() {
        assertNotNull(SchoolYearLogic.homeCard(plan, "2026-12-11"))  // ровно через 14 дней
        assertNull(SchoolYearLogic.homeCard(plan, "2026-12-10"))     // через 15
        assertEquals(SchoolYearLogic.homeHint(plan, "2026-12-11"), SchoolYearLogic.homeCard(plan, "2026-12-11")!!.title)
    }

    // ---------- уведомления о каникулах ----------

    @Test
    fun theNextReminderIsTheNearestHolidayMinusTheChosenDays() {
        val p = HolidayNotifyPlanner.next(plans, "2026-12-10", 12, 1, null)!!
        assertEquals(HolidayKind.WINTER, p.holiday.kind)
        assertEquals(14, p.daysUntilFire) // начало 25.12, напоминание 24.12, до него 14 дней
        assertEquals("2026-12-25|1", p.key)

        assertEquals(15, HolidayNotifyPlanner.next(plans, "2026-12-10", 12, 0, null)!!.daysUntilFire) // в день начала
        assertEquals(12, HolidayNotifyPlanner.next(plans, "2026-12-10", 12, 3, null)!!.daysUntilFire) // за три дня
    }

    @Test
    fun aHolidayThatAlreadyStartedIsSkippedAndTheNextOneIsTaken() {
        // 26.12 зимние идут: ближайшие впереди весенние (1 марта 2027)
        val p = HolidayNotifyPlanner.next(plans, "2026-12-26", 12, 1, null)!!
        assertEquals(HolidayKind.SPRING, p.holiday.kind)
        assertEquals((SchoolYearLogic.daysBetween("2026-12-26", "2027-03-01")!!) - 1, p.daysUntilFire)
    }

    @Test
    fun onTheDayItselfTheReminderIsStillDueUntilTheEvening() {
        // напоминание за день до 25.12 приходится на 24.12
        assertEquals(0, HolidayNotifyPlanner.next(plans, "2026-12-24", 7, 1, null)!!.daysUntilFire)
        assertEquals(0, HolidayNotifyPlanner.next(plans, "2026-12-24", 19, 1, null)!!.daysUntilFire)
        // после 20:00 «завтра каникулы» уже не показываем: берём следующие каникулы
        assertEquals(HolidayKind.SPRING, HolidayNotifyPlanner.next(plans, "2026-12-24", 20, 1, null)!!.holiday.kind)
    }

    @Test
    fun theAlreadyShownReminderIsNotRepeated() {
        val first = HolidayNotifyPlanner.next(plans, "2026-12-24", 10, 1, null)!!
        val second = HolidayNotifyPlanner.next(plans, "2026-12-24", 10, 1, first.key)!!
        assertEquals(HolidayKind.SPRING, second.holiday.kind)
        // другое «за сколько дней» это другой ключ: напоминание придёт ещё раз
        assertEquals(HolidayKind.WINTER, HolidayNotifyPlanner.next(plans, "2026-12-24", 10, 0, first.key)!!.holiday.kind)
    }

    @Test
    fun nothingIsLeftToRemindAfterTheLastHoliday() {
        assertNull(HolidayNotifyPlanner.next(plans, "2027-06-01", 10, 1, null))
        assertNull(HolidayNotifyPlanner.next(plans, "не дата", 10, 1, null))
        assertNull(HolidayNotifyPlanner.next(emptyList(), "2026-12-10", 10, 1, null))
    }

    @Test
    fun anUnknownDaysSettingFallsBackToTheDefault() {
        assertEquals(1, HolidayNotifyPlanner.normalizeDaysBefore(7))
        assertEquals(1, HolidayNotifyPlanner.normalizeDaysBefore(-1))
        for (n in listOf(0, 1, 2, 3)) assertEquals(n, HolidayNotifyPlanner.normalizeDaysBefore(n))
        assertEquals(1, HolidayNotifyPlanner.next(plans, "2026-12-10", 12, 9, null)!!.daysBefore)
    }

    @Test
    fun theDelayIsCountedToNineInTheMorning() {
        assertEquals(90L, HolidayNotifyPlanner.delayMinutes(0, 7, 30))      // сегодня до девяти
        assertEquals(1L, HolidayNotifyPlanner.delayMinutes(0, 9, 0))        // девять уже наступило: почти сразу
        assertEquals(1L, HolidayNotifyPlanner.delayMinutes(0, 15, 10))      // включили днём в нужный день
        assertEquals(18L * 60, HolidayNotifyPlanner.delayMinutes(1, 15, 0)) // завтра в 9:00
        assertEquals(3 * 1440L + 540, HolidayNotifyPlanner.delayMinutes(3, 0, 0))
        assertTrue(HolidayNotifyPlanner.delayMinutes(5, 23, 59) > 0)
    }

    @Test
    fun theNotificationTextsAreRussianAndReadable() {
        val h = Holiday(HolidayKind.AUTUMN, "2026-10-24", "2026-11-01")
        assertEquals("Осенние каникулы начинаются сегодня", HolidayNotifyPlanner.title(h, 0))
        assertEquals("Осенние каникулы начинаются завтра", HolidayNotifyPlanner.title(h, 1))
        assertEquals("Осенние каникулы начинаются через 2 дня", HolidayNotifyPlanner.title(h, 2))
        assertEquals("Осенние каникулы начинаются через 3 дня", HolidayNotifyPlanner.title(h, 3))
        assertEquals("24.10 – 01.11 · 9 дней", HolidayNotifyPlanner.text(h))
    }

    @Test
    fun aHolidayLengthIsCountedWithBothEnds() {
        assertEquals(9, SchoolYearLogic.lengthDays(Holiday(HolidayKind.AUTUMN, "2026-10-24", "2026-11-01")))
        assertEquals(1, SchoolYearLogic.lengthDays(Holiday(HolidayKind.SPRING, "2027-03-01", "2027-03-01")))
        assertNull(SchoolYearLogic.lengthDays(Holiday(HolidayKind.SPRING, "bad", "2027-03-01")))
    }

    @Test
    fun theRemindersFollowOneAnotherThroughTheYear() {
        // Как в жизни: после показанного напоминания в его день следующим идут другие каникулы.
        // Показанный ключ защищает от повтора в тот же день, а прошедшие дни отсекаются самой датой.
        val steps = listOf(
            Triple("2026-09-02", null as String?, HolidayKind.AUTUMN),
            Triple("2026-10-23", "2026-10-24|1", HolidayKind.WINTER),
            Triple("2026-12-24", "2026-12-25|1", HolidayKind.SPRING),
            Triple("2027-02-28", "2027-03-01|1", HolidayKind.EASTER),
            Triple("2027-04-30", "2027-05-01|1", HolidayKind.SUMMER)
        )
        for ((today, lastKey, expected) in steps) {
            assertEquals(today, expected, HolidayNotifyPlanner.next(plans, today, 10, 1, lastKey)!!.holiday.kind)
        }
        assertNull(HolidayNotifyPlanner.next(plans, "2027-05-31", 10, 1, "2027-06-01|1"))
    }
}
