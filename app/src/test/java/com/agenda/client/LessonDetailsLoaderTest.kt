package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LessonDetailsLoaderTest {

    private fun lesson(date: String = "2026-10-20", order: Int = 2, subject: String = "Matematică") =
        Lesson(date, order, "09:00", "09:45", subject, "", "", "", emptyList())

    private fun calendar(vararg lessons: Triple<String, Int, String>) = lessons.joinToString("") { (d, o, s) ->
        """<a href="javascript:apex.theme42.dialog('\u002Fords\u002Fr\u002Fagenda\u002Fmain\u002Fcalendar-info?p19_lesson_date=$d\u0026cs=z',{title:'x'},'','#c')"><div class="lesson-card"><div class="lesson-order">$o</div><span class="lesson-text-wrap">$s</span></div></a>"""
    }

    private fun details(date: String = "2026-10-20") =
        LessonDetails(date, 2, "Matematică", "Tema", "", "", "", null, "", null, false, false, null)

    /** Подделка страницы портала: календарь по месяцам, на месте листаем вперёд и назад. */
    private class FakePage(
        val months: Map<String, String>,
        var shown: String,
        val pageText: String? = "PAGE"
    ) : PortalPageAccess {
        var snapshots = 0
        var turns = 0
        val fetched = mutableListOf<String>()
        var session = true

        private fun snap() = if (session) CalendarSnapshot(shown, months[shown].orEmpty()) else null
        override fun snapshot(onDone: (CalendarSnapshot?) -> Unit) { snapshots++; onDone(snap()) }
        override fun turnMonth(forward: Boolean, onDone: (CalendarSnapshot?) -> Unit) {
            turns++
            val y = shown.substring(0, 4).toInt(); val m = shown.substring(5).toInt()
            val idx = y * 12 + (m - 1) + if (forward) 1 else -1
            shown = String.format("%04d-%02d", idx / 12, idx % 12 + 1)
            onDone(snap())
        }
        override fun fetchPage(path: String, onDone: (String?) -> Unit) { fetched.add(path); onDone(pageText) }
    }

    private var clock = 1_000_000L
    private fun loader(page: PortalPageAccess, parser: (String) -> LessonDetails? = { details() }) =
        LessonDetailsLoader(page, parser, now = { clock })

    private fun run(l: LessonDetailsLoader, lesson: Lesson): DetailsResult {
        var out: DetailsResult? = null
        l.load(lesson) { out = it }
        return out!!
    }

    @Test
    fun loadsALessonFromTheShownMonth() {
        val page = FakePage(mapOf("2026-10" to calendar(Triple("20.10.2026", 2, "Matematică"))), "2026-10")
        val r = run(loader(page), lesson()) as DetailsResult.Ok
        assertFalse(r.fromCache)
        assertEquals(1, page.fetched.size)
        assertTrue(page.fetched[0].startsWith(LessonLinks.PATH_PREFIX))
        assertEquals(0, page.turns)
    }

    @Test
    fun turnsBackToAnEarlierMonth() {
        val page = FakePage(
            mapOf("2026-11" to "", "2026-10" to "", "2026-09" to calendar(Triple("15.09.2026", 2, "Matematică"))),
            "2026-11"
        )
        val r = run(loader(page), lesson(date = "2026-09-15"))
        assertTrue(r is DetailsResult.Ok)
        assertEquals(2, page.turns)
    }

    @Test
    fun turnsForwardToALaterMonth() {
        val page = FakePage(mapOf("2026-10" to "", "2026-11" to calendar(Triple("03.11.2026", 2, "Matematică"))), "2026-10")
        assertTrue(run(loader(page), lesson(date = "2026-11-03")) is DetailsResult.Ok)
        assertEquals(1, page.turns)
    }

    @Test
    fun givesUpWhenTheLessonIsNotInItsMonth() {
        val page = FakePage(mapOf("2026-10" to calendar(Triple("21.10.2026", 5, "Altceva"))), "2026-10")
        val r = run(loader(page), lesson()) as DetailsResult.Failed
        assertEquals(DetailsError.NOT_FOUND, r.error)
        assertTrue(page.fetched.isEmpty())
        assertEquals(0, page.turns)
    }

    @Test
    fun doesNotTurnPagesForeverWhenTheMonthNeverArrives() {
        // календарь не дошёл до нужного месяца: листаем не больше MAX_STEPS
        val page = FakePage(emptyMap(), "2027-12")
        val r = run(loader(page), lesson(date = "2026-01-10")) as DetailsResult.Failed
        assertEquals(DetailsError.NOT_FOUND, r.error)
        assertEquals(CalendarMonths.MAX_STEPS, page.turns)
    }

    @Test
    fun noPortalPageMeansNoSession() {
        val page = FakePage(emptyMap(), "2026-10").also { it.session = false }
        assertEquals(DetailsError.NO_SESSION, (run(loader(page), lesson()) as DetailsResult.Failed).error)
    }

    @Test
    fun networkFailureAndForeignPage() {
        val cal = mapOf("2026-10" to calendar(Triple("20.10.2026", 2, "Matematică")))
        assertEquals(DetailsError.NETWORK, (run(loader(FakePage(cal, "2026-10", pageText = null)), lesson()) as DetailsResult.Failed).error)
        assertEquals(DetailsError.BAD_PAGE, (run(loader(FakePage(cal, "2026-10"), parser = { null }), lesson()) as DetailsResult.Failed).error)
    }

    @Test
    fun secondOpenComesFromCacheWithoutTouchingThePortal() {
        val page = FakePage(mapOf("2026-10" to calendar(Triple("20.10.2026", 2, "Matematică"))), "2026-10")
        val l = loader(page)
        run(l, lesson())
        clock += 60_000
        val again = run(l, lesson()) as DetailsResult.Ok
        assertTrue(again.fromCache)
        assertEquals(1, page.snapshots)
        assertEquals(1, page.fetched.size)
    }

    @Test
    fun cacheExpiresAndClearForgets() {
        val page = FakePage(mapOf("2026-10" to calendar(Triple("20.10.2026", 2, "Matematică"))), "2026-10")
        val l = loader(page)
        run(l, lesson())
        clock += LessonDetailsLoader.CACHE_TTL_MS + 1
        assertFalse((run(l, lesson()) as DetailsResult.Ok).fromCache)
        l.clear()
        clock += 5_000
        assertFalse((run(l, lesson()) as DetailsResult.Ok).fromCache)
    }

    @Test
    fun requestsCloserThanTheGapAreRefused() {
        val page = FakePage(mapOf("2026-10" to calendar(Triple("20.10.2026", 2, "Matematică"), Triple("20.10.2026", 3, "Fizică"))), "2026-10")
        val l = loader(page)
        run(l, lesson())
        clock += 200
        assertEquals(DetailsError.TOO_FAST, (run(l, lesson(order = 3, subject = "Fizică")) as DetailsResult.Failed).error)
        clock += 1_000
        assertTrue(run(l, lesson(order = 3, subject = "Fizică")) is DetailsResult.Ok)
    }

    @Test
    fun secondRequestWhileOneIsInFlightIsRefused() {
        var pending: ((CalendarSnapshot?) -> Unit)? = null
        val slow = object : PortalPageAccess {
            override fun snapshot(onDone: (CalendarSnapshot?) -> Unit) { pending = onDone }
            override fun turnMonth(forward: Boolean, onDone: (CalendarSnapshot?) -> Unit) {}
            override fun fetchPage(path: String, onDone: (String?) -> Unit) {}
        }
        val l = loader(slow)
        var first: DetailsResult? = null
        l.load(lesson(order = 1)) { first = it }
        clock += 5_000
        assertEquals(DetailsError.BUSY, (run(l, lesson(order = 2)) as DetailsResult.Failed).error)
        pending!!.invoke(null) // первый запрос заканчивается ошибкой, и загрузчик снова свободен
        assertEquals(DetailsError.NO_SESSION, (first as DetailsResult.Failed).error)
    }
}
