package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FallbackPageAccessTest {

    /** Подставной источник: что вернуть и сколько раз к нему обратились. */
    private class Fake(val name: String, var snap: CalendarSnapshot?, var page: String?) : PortalPageAccess {
        val calls = mutableListOf<String>()
        override fun snapshot(onDone: (CalendarSnapshot?) -> Unit) { calls.add("snapshot"); onDone(snap) }
        override fun turnMonth(forward: Boolean, onDone: (CalendarSnapshot?) -> Unit) { calls.add("turn"); onDone(snap) }
        override fun fetchPage(path: String, onDone: (String?) -> Unit) { calls.add("fetch"); onDone(page) }
    }

    private val snap = CalendarSnapshot("2026-12", "<html/>")

    @Test
    fun thePrimarySourceIsUsedFirstAndTheSecondOneIsNotTouched() {
        val http = Fake("http", snap, "page")
        val web = Fake("web", snap, "page")
        val access = FallbackPageAccess({ http }, { web })

        var got: CalendarSnapshot? = null
        access.snapshot { got = it }

        assertEquals(snap, got)
        assertEquals(listOf("snapshot"), http.calls)
        assertTrue(web.calls.isEmpty())
    }

    @Test
    fun whenThePrimaryFailsTheSecondOneIsTried() {
        val http = Fake("http", null, null)
        val web = Fake("web", snap, "page")
        val access = FallbackPageAccess({ http }, { web })

        var got: CalendarSnapshot? = null
        access.snapshot { got = it }

        assertEquals(snap, got)
        assertEquals(listOf("snapshot"), web.calls)
    }

    @Test
    fun bothFailingGivesNull() {
        val access = FallbackPageAccess({ Fake("a", null, null) }, { Fake("b", null, null) })

        var called = false
        var got: CalendarSnapshot? = snap
        access.snapshot { called = true; got = it }

        assertTrue(called)
        assertNull(got)
    }

    @Test
    fun afterASnapshotTheSameSourceIsKeptForTurningAndFetching() {
        val http = Fake("http", null, "http-page") // HTTP-сеанса нет
        val web = Fake("web", snap, "web-page")
        val access = FallbackPageAccess({ http }, { web })

        access.snapshot { }
        var page: String? = null
        access.fetchPage("/ords/r/agenda/main/calendar-info?x") { page = it }

        // страница берётся у того, кто дал снимок (WebView), а не у HTTP, который к тому же умеет её отдать
        assertEquals("web-page", page)
        assertEquals(listOf("snapshot"), http.calls)
        assertEquals(listOf("snapshot", "fetch"), web.calls)
    }

    @Test
    fun aNewSnapshotChoosesTheSourceAgain() {
        val http = Fake("http", null, null)
        val web = Fake("web", snap, "w")
        val access = FallbackPageAccess({ http }, { web })
        access.snapshot { }

        http.snap = snap // HTTP-сеанс появился
        access.snapshot { }

        assertEquals(listOf("snapshot", "snapshot"), http.calls) // снова пробуем главный источник первым
    }

    @Test
    fun theOrderFollowsTheCurrentPrimaryEachTime() {
        var httpFirst = true
        val http = Fake("http", snap, "h")
        val web = Fake("web", snap, "w")
        val access = FallbackPageAccess({ if (httpFirst) http else web }, { if (httpFirst) web else http })

        access.snapshot { }
        httpFirst = false
        access.snapshot { }

        assertEquals(listOf("snapshot"), http.calls)
        assertEquals(listOf("snapshot"), web.calls)
    }
}
