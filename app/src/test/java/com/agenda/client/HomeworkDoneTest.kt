package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Отметки «Сделано» у домашних заданий: ключи, хранение набора, счётчик «осталось», порядок на главной. */
class HomeworkDoneTest {

    private val today = "2026-11-25"

    private fun lesson(date: String, order: Int, subject: String, homework: String) =
        Lesson(date, order, "08:00", "08:45", subject, "", "Учитель", homework, emptyList())

    // ---------- ключ ----------

    @Test
    fun keyHasDateSubjectAndATextHash() {
        val k = HomeworkDoneLogic.key("2026-11-26", "Matematică", "упр. 5")
        assertTrue(k.startsWith("2026-11-26|matematică|"))
        assertEquals(16, k.substringAfterLast('|').length)
    }

    @Test
    fun keyIgnoresCaseAndExtraSpaces() {
        assertEquals(
            HomeworkDoneLogic.key("2026-11-26", "Matematică", "Упр.  5\n"),
            HomeworkDoneLogic.key("2026-11-26", " matematică ", "упр. 5")
        )
    }

    @Test
    fun aChangedTextIsANewTask() {
        assertNotEquals(
            HomeworkDoneLogic.key("2026-11-26", "Fizică", "§12"),
            HomeworkDoneLogic.key("2026-11-26", "Fizică", "§12, 13")
        )
    }

    @Test
    fun otherDayOrSubjectIsAnotherTask() {
        val base = HomeworkDoneLogic.key("2026-11-26", "Fizică", "§12")
        assertNotEquals(base, HomeworkDoneLogic.key("2026-11-27", "Fizică", "§12"))
        assertNotEquals(base, HomeworkDoneLogic.key("2026-11-26", "Chimie", "§12"))
    }

    @Test
    fun hashIsStableAcrossRuns() {
        // значение зафиксировано: если хэш изменится, у людей пропадут все отметки
        assertEquals("2026-11-26|fizică|", HomeworkDoneLogic.key("2026-11-26", "Fizică", "§12").substringBeforeLast('|') + "|")
        assertEquals(HomeworkDoneLogic.key("2026-11-26", "Fizică", "§12"), HomeworkDoneLogic.key("2026-11-26", "Fizică", "§12"))
        assertEquals("af63dc4c8601ec8c", HomeworkDoneLogic.key("d", "s", "a").substringAfterLast('|')) // FNV-1a("a")
    }

    // ---------- набор отметок ----------

    @Test
    fun markingAndUnmarkingNeverChangesTheOriginalSet() {
        val empty = emptySet<String>()
        val one = HomeworkDoneLogic.with(empty, "k", true)
        assertEquals(setOf("k"), one)
        assertTrue(empty.isEmpty())
        assertTrue(HomeworkDoneLogic.isDone(one, "k"))
        val back = HomeworkDoneLogic.with(one, "k", false)
        assertTrue(back.isEmpty())
        assertEquals(setOf("k"), one)
    }

    @Test
    fun markingTwiceKeepsOne() {
        val twice = HomeworkDoneLogic.with(HomeworkDoneLogic.with(emptySet(), "k", true), "k", true)
        assertEquals(1, twice.size)
    }

    // ---------- забывание старого ----------

    @Test
    fun oldMarksAreForgotten() {
        val old = HomeworkDoneLogic.key("2026-09-01", "A", "x")      // 85 дней назад
        val recent = HomeworkDoneLogic.key("2026-11-10", "A", "x")
        val future = HomeworkDoneLogic.key("2026-12-05", "A", "x")
        val pruned = HomeworkDoneLogic.prune(setOf(old, recent, future), today)
        assertEquals(setOf(recent, future), pruned)
    }

    @Test
    fun theBoundaryDayStaysAndMalformedKeysGo() {
        val edge = HomeworkDoneLogic.key(PortalMerge.shiftIso(today, -HomeworkDoneLogic.KEEP_DAYS)!!, "A", "x")
        val garbage = "что-то|без|даты"
        assertEquals(setOf(edge), HomeworkDoneLogic.prune(setOf(edge, garbage), today))
    }

    @Test
    fun unknownTodayKeepsEverything() {
        val set = setOf("2020-01-01|a|b")
        assertEquals(set, HomeworkDoneLogic.prune(set, "не дата"))
    }

    // ---------- сколько осталось ----------

    private val extras = PortalExtras(
        lessons = listOf(
            lesson("2026-11-25", 1, "Fizică", "§12"),
            lesson("2026-11-25", 2, "Matematică", "упр. 5"),
            lesson("2026-11-26", 1, "Istorie", "параграф 3"),
            lesson("2026-11-20", 1, "Chimie", "старое") // «Последние дни»: в счётчик не входит
        )
    )

    private fun keyOf(date: String, subject: String, text: String) = HomeworkDoneLogic.key(date, subject, text)

    @Test
    fun progressCountsOnlyUpcomingTasks() {
        val rows = HomeworkLogic.rows(extras, today)
        assertEquals(HwProgress(3, 3), HomeworkDoneLogic.progress(rows, emptySet()))
    }

    @Test
    fun doneTasksReduceWhatIsLeft() {
        val rows = HomeworkLogic.rows(extras, today)
        val done = setOf(keyOf("2026-11-25", "Fizică", "§12"), keyOf("2026-11-26", "Istorie", "параграф 3"))
        assertEquals(HwProgress(3, 1), HomeworkDoneLogic.progress(rows, done))
    }

    @Test
    fun aMarkOnAPastTaskDoesNotChangeTheCounter() {
        val rows = HomeworkLogic.rows(extras, today)
        assertEquals(HwProgress(3, 3), HomeworkDoneLogic.progress(rows, setOf(keyOf("2026-11-20", "Chimie", "старое"))))
    }

    @Test
    fun noTasksNoProgress() {
        assertEquals(HwProgress(0, 0), HomeworkDoneLogic.progress(emptyList(), emptySet()))
        assertNull(HomeworkDoneLogic.progressLine(HwProgress(0, 0)))
    }

    @Test
    fun progressLineReadsLikeAHuman() {
        assertEquals("Осталось сделать: 3 из 8", HomeworkDoneLogic.progressLine(HwProgress(8, 3)))
        assertEquals("Всё сделано", HomeworkDoneLogic.progressLine(HwProgress(8, 0)))
    }

    // ---------- главная ----------

    @Test
    fun homeShowsOpenTasksFirstAndDoneOnesAfterThem() {
        val done = setOf(keyOf("2026-11-25", "Fizică", "§12"))
        val hw = HomeLogic.homeworkSoon(extras, today, done = done)
        assertEquals(listOf("Matematică", "Istorie", "Fizică"), hw.map { it.subject })
    }

    @Test
    fun aDoneTaskDoesNotPushOutAnOpenOneFromTheLimitedBlock() {
        val lessons = (1..6).map { lesson("2026-11-25", it, "Предмет $it", "задание $it") }
        val firstDone = setOf(keyOf("2026-11-25", "Предмет 1", "задание 1"))
        val hw = HomeLogic.homeworkSoon(PortalExtras(lessons = lessons), today, max = 4, done = firstDone)
        assertEquals(listOf("Предмет 2", "Предмет 3", "Предмет 4", "Предмет 5"), hw.map { it.subject })
    }

    @Test
    fun doneTasksFillTheFreeSpaceInsteadOfDisappearing() {
        val done = setOf(keyOf("2026-11-25", "Fizică", "§12"), keyOf("2026-11-25", "Matematică", "упр. 5"))
        val hw = HomeLogic.homeworkSoon(extras, today, done = done)
        assertEquals(3, hw.size)
        assertEquals("Istorie", hw.first().subject)
    }

    @Test
    fun theKeyOfAHomeTaskMatchesTheKeyOnTheHomeworkScreen() {
        val row = HomeworkLogic.rows(extras, today).filterIsInstance<HwRow.Item>().first { it.subject == "Fizică" }
        val home = HomeLogic.homeworkSoon(extras, today).first { it.subject == "Fizică" }
        assertEquals(HomeworkDoneLogic.key(row.date, row.subject, row.text), home.doneKey)
    }

    @Test
    fun withoutMarksTheOrderIsAsBefore() {
        val hw = HomeLogic.homeworkSoon(extras, today)
        assertEquals(listOf("Fizică", "Matematică", "Istorie"), hw.map { it.subject })
        assertFalse(hw.isEmpty())
    }
}
