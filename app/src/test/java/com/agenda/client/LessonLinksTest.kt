package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Календарь здесь собран по структуре настоящего, но с выдуманными кодами и номером сеанса. */
class LessonLinksTest {

    private fun event(date: String, order: Int, subject: String, id: String = "AAA1", teacher: String = "") =
        """<a href="javascript:apex.theme42.dialog('\u002Fords\u002Fr\u002Fagenda\u002Fmain\u002Fcalendar-info?p19_orar_id=$id\u0026p19_catalog_id=BBB2\u0026p19_eleve_id=CCC3\u0026p19_study_year=2026\u0026p19_lesson_date=$date\u0026session=111\u0026cs=abc-_Z\u0026dialogCs=def-_Y',{title:'Detalii lec\u021Bie',h:'580',w:'720',mxw:'960',modal:true,dialog:null,dlgCls:'t-Dialog-page--standard '+''},'','#orar_calendar_calendar')"><div class="lesson-card"><div class="lesson-left"><div class="lesson-order">$order</div></div><div class="lesson-right"><div class="lesson-line1"><span class="lesson-text-wrap">$subject</span></div><div class="lesson-line2"><span class="lesson-teacher">$teacher</span></div></div></div></a>"""

    private val profileLink =
        """<a class="t-Button" href="javascript:apex.theme42.dialog('\u002Fords\u002Fr\u002Fagenda\u002Fmain\u002F5?p5_user_session_id=X\u0026session=111',{title:'Profilul meu'},'',apex.gPageContext${'$'})">Profil</a>"""

    @Test
    fun findsLessonLinksAndDecodesTheEscapes() {
        val links = LessonLinks.parse(profileLink + event("02.11.2026", 1, "Limba rusă", "AAA1"))
        assertEquals(1, links.size)
        val l = links[0]
        assertEquals("2026-11-02", l.date)
        assertEquals(1, l.order)
        assertEquals("Limba rusă", l.subject)
        assertEquals(
            "/ords/r/agenda/main/calendar-info?p19_orar_id=AAA1&p19_catalog_id=BBB2&p19_eleve_id=CCC3&p19_study_year=2026&p19_lesson_date=02.11.2026&session=111&cs=abc-_Z&dialogCs=def-_Y",
            l.path
        )
    }

    @Test
    fun otherDialogsOfThePortalAreNotLessons() {
        assertTrue(LessonLinks.parse(profileLink).isEmpty())
    }

    @Test
    fun severalLessonsAreKeptInOrder() {
        val html = event("02.11.2026", 1, "A") + event("02.11.2026", 2, "B") + event("03.11.2026", 1, "C")
        assertEquals(listOf("A", "B", "C"), LessonLinks.parse(html).map { it.subject })
    }

    @Test
    fun entitiesInTheSubjectAreDecoded() {
        val l = LessonLinks.parse(event("02.11.2026", 1, "Fizică &amp; chimie"))[0]
        assertEquals("Fizică & chimie", l.subject)
    }

    @Test
    fun findByDateAndOrder() {
        val links = LessonLinks.parse(event("02.11.2026", 1, "A", "ID1") + event("02.11.2026", 2, "B", "ID2"))
        assertTrue(LessonLinks.find(links, "2026-11-02", 2, "whatever")!!.path.contains("p19_orar_id=ID2"))
        assertNull(LessonLinks.find(links, "2026-11-02", 3, "A"))
        assertNull(LessonLinks.find(links, "2026-11-04", 1, "A"))
    }

    @Test
    fun theSameCardDrawnTwiceIsOneLesson() {
        val links = LessonLinks.parse(event("03.11.2026", 3, "Română", "ID1") + event("03.11.2026", 3, "Română", "ID1"))
        assertTrue(LessonLinks.find(links, "2026-11-03", 3, "Română")!!.path.contains("ID1"))
    }

    @Test
    fun sameSubjectInTheSlotIsToldApartByTeacher() {
        val links = LessonLinks.parse(
            event("03.11.2026", 3, "Română", "ID1", "Orlova Alina") + event("03.11.2026", 3, "Română", "ID2", "Jelihovschi Natalia")
        )
        assertTrue(LessonLinks.find(links, "2026-11-03", 3, "Română", "Jelihovschi Natalia")!!.path.contains("ID2"))
        assertNull(LessonLinks.find(links, "2026-11-03", 3, "Română")) // не знаем учителя: не гадаем
        assertNull(LessonLinks.find(links, "2026-11-03", 3, "Română", "Другой"))
    }

    @Test
    fun whenTwoCardsShareASlotTheSubjectDecides() {
        val links = LessonLinks.parse(event("02.11.2026", 3, "Istorie", "ID1") + event("02.11.2026", 3, "Biologie", "ID2"))
        assertTrue(LessonLinks.find(links, "2026-11-02", 3, "  biologie ")!!.path.contains("ID2"))
        // не угадываем: если предмет не совпал ни с одним, ничего не открываем
        assertNull(LessonLinks.find(links, "2026-11-02", 3, "Chimie"))
    }

    @Test
    fun onlyPathsInsideThePortalPass() {
        assertEquals("/ords/r/agenda/main/calendar-info?a=1", LessonLinks.safePath("/ords/r/agenda/main/calendar-info?a=1"))
        assertNull(LessonLinks.safePath("https://evil.example/ords/r/agenda/main/calendar-info?a=1"))
        assertNull(LessonLinks.safePath("//evil.example/x"))
        assertNull(LessonLinks.safePath("/ords/r/agenda/main/5?a=1"))
        assertNull(LessonLinks.safePath("/ords/r/agenda/main/calendar-info?a=1 b"))
        assertNull(LessonLinks.safePath("/ords/r/agenda/main/calendar-info?a='1"))
        assertEquals("https://agenda.sime.md/ords/r/agenda/main/calendar-info?a=1", LessonLinks.absoluteUrl("/ords/r/agenda/main/calendar-info?a=1"))
    }

    @Test
    fun aLinkWithAForeignHostInsideTheDialogCallIsDropped() {
        val html = event("02.11.2026", 1, "A").replace("\\u002Fords\\u002Fr\\u002Fagenda\\u002Fmain\\u002Fcalendar-info", "https://evil.example/calendar-info")
        assertTrue(LessonLinks.parse(html).isEmpty())
    }

    @Test
    fun cardWithoutANumberIsSkipped() {
        assertTrue(LessonLinks.parse(event("02.11.2026", 1, "A").replace("lesson-order", "x-order")).isEmpty())
    }

    @Test
    fun monthStepsCountForwardAndBack() {
        assertEquals(0, CalendarMonths.stepsBetween("2026-11", "2026-11"))
        assertEquals(-2, CalendarMonths.stepsBetween("2026-11", "2026-09"))
        assertEquals(3, CalendarMonths.stepsBetween("2026-11", "2027-02"))
        assertNull(CalendarMonths.stepsBetween("", "2026-09"))
        assertNull(CalendarMonths.stepsBetween("2026-13", "2026-09"))
    }
}
