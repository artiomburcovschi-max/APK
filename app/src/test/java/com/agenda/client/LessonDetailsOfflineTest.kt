package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Загрузчик «Detalii lecție» с сохранением: что видно без сети и до обновления. */
class LessonDetailsOfflineTest {

    private fun lesson(order: Int = 2, subject: String = "Matematică") =
        Lesson("2026-10-20", order, "09:00", "09:45", subject, "", "", "", emptyList())

    private fun details(topic: String) =
        LessonDetails("2026-10-20", 2, "Matematică", topic, "", "", "", null, "", null, false, false, null)

    private val calendar =
        """<a href="javascript:apex.theme42.dialog('\u002Fords\u002Fr\u002Fagenda\u002Fmain\u002Fcalendar-info?p19_lesson_date=20.10.2026\u0026cs=z',{title:'x'},'','#c')"><div class="lesson-card"><div class="lesson-order">2</div><span class="lesson-text-wrap">Matematică</span></div></a>"""

    private class FakePage(var calendar: String?, var pageText: String? = "PAGE") : PortalPageAccess {
        var fetches = 0
        override fun snapshot(onDone: (CalendarSnapshot?) -> Unit) = onDone(calendar?.let { CalendarSnapshot("2026-10", it) })
        override fun turnMonth(forward: Boolean, onDone: (CalendarSnapshot?) -> Unit) = onDone(null)
        override fun fetchPage(path: String, onDone: (String?) -> Unit) { fetches++; onDone(pageText) }
    }

    private var clock = 10_000_000L
    private val storage = MemoryDetailsStorage()
    private var topic = "Тема 1"

    private fun loader(page: PortalPageAccess) =
        LessonDetailsLoader(page, parser = { details(topic) }, now = { clock }, storage = storage)

    private fun run(l: LessonDetailsLoader, lesson: Lesson = lesson(), portalReady: Boolean = true): DetailsResult {
        var out: DetailsResult? = null
        l.load(lesson, portalReady) { out = it }
        return out!!
    }

    @Test
    fun aLoadedLessonIsSavedWithItsTime() {
        val l = loader(FakePage(calendar))
        val r = run(l) as DetailsResult.Ok
        assertFalse(r.fromCache)
        assertEquals(clock, r.savedAt)
        assertEquals("Тема 1", l.cached(lesson())!!.details.topic)
        assertEquals(clock, l.cached(lesson())!!.savedAt)
    }

    @Test
    fun cachedIsNullForALessonNeverOpened() {
        assertNull(loader(FakePage(calendar)).cached(lesson()))
    }

    @Test
    fun noNetworkShowsTheSavedDetailsAndSaysWhyItDidNotRefresh() {
        val page = FakePage(calendar)
        val l = loader(page)
        run(l)
        clock += 60 * 60_000 // час спустя
        page.pageText = null
        val r = run(l) as DetailsResult.Ok
        assertTrue(r.fromCache)
        assertEquals(DetailsError.NETWORK, r.refreshError)
        assertEquals(clock - 60 * 60_000, r.savedAt)
        assertEquals("Тема 1", r.details.topic)
    }

    @Test
    fun noPortalPageShowsTheSavedDetailsToo() {
        val page = FakePage(calendar)
        val l = loader(page)
        run(l)
        clock += 60 * 60_000
        page.calendar = null
        val r = run(l) as DetailsResult.Ok
        assertEquals(DetailsError.NO_SESSION, r.refreshError)
    }

    @Test
    fun whilePortalIsBusyRefreshingSavedDetailsStillShow() {
        val page = FakePage(calendar)
        val l = loader(page)
        run(l)
        clock += 60 * 60_000
        val r = run(l, portalReady = false) as DetailsResult.Ok
        assertEquals(DetailsError.REFRESHING, r.refreshError)
        assertEquals(1, page.fetches) // портал не трогали
    }

    @Test
    fun withASessionStaleSavedDetailsGetRefreshed() {
        val page = FakePage(calendar)
        val l = loader(page)
        run(l)
        clock += 60 * 60_000
        topic = "Тема 2"
        val r = run(l) as DetailsResult.Ok
        assertFalse(r.fromCache)
        assertNull(r.refreshError)
        assertEquals("Тема 2", r.details.topic)
        assertEquals("Тема 2", l.cached(lesson())!!.details.topic)
        assertEquals(2, page.fetches)
    }

    @Test
    fun withoutAnythingSavedTheErrorIsShownAsBefore() {
        val r = run(loader(FakePage(null))) as DetailsResult.Failed
        assertEquals(DetailsError.NO_SESSION, r.error)
        val busy = run(loader(FakePage(calendar)), portalReady = false) as DetailsResult.Failed
        assertEquals(DetailsError.REFRESHING, busy.error)
    }

    @Test
    fun lessonNotFoundOnThePortalStillShowsTheSavedCopy() {
        val page = FakePage(calendar)
        val l = loader(page)
        run(l)
        clock += 60 * 60_000
        page.calendar = "<div></div>" // в календаре этого урока уже нет
        val r = run(l) as DetailsResult.Ok
        assertEquals(DetailsError.NOT_FOUND, r.refreshError)
    }

    @Test
    fun clockMovedBackIsNotTreatedAsFresh() {
        val page = FakePage(calendar)
        val l = loader(page)
        run(l)
        clock -= 5 * 60_000 // часы ушли назад: запись «из будущего» свежей не считаем
        topic = "Тема 2"
        assertFalse((run(l) as DetailsResult.Ok).fromCache)
    }

    @Test
    fun clockMovedBackDoesNotBlockThePortalForHours() {
        val page = FakePage(calendar)
        val l = loader(page)
        run(l)
        clock -= 3 * 3600_000L // часы ушли назад на три часа
        topic = "Тема 2"
        val r = run(l) as DetailsResult.Ok
        assertNull(r.refreshError) // не TOO_FAST
        assertEquals("Тема 2", r.details.topic)
    }

    @Test
    fun clearForgetsTheSavedCopies() {
        val l = loader(FakePage(calendar))
        run(l)
        assertNotNull(l.cached(lesson()))
        l.clear()
        assertNull(l.cached(lesson()))
    }

    @Test
    fun differentLessonsAreSavedSeparately() {
        val l = loader(FakePage(calendar))
        run(l)
        assertNull(l.cached(lesson(order = 3, subject = "Fizică")))
    }
}
