package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** Весь поток входа и чтения календаря на подставном сервере (страницы построены по описанию протокола, не с живого портала). */
class PortalHttpFlowTest {

    private val origin = ApexProtocol.ORIGIN
    private val mainUrl = "$origin/ords/r/agenda/main/main-page?session=12345"

    private val publicPage = """<a href="javascript:apex.theme42.dialog('$origin/ords/r/agenda/main/login_desktop?p_dialog_cs=ABC&amp;p101_user_type=1',{})">P</a>
        <a href="javascript:apex.theme42.dialog('$origin/ords/r/agenda/main/login_desktop?p_dialog_cs=ABC&amp;p101_user_type=2',{})">E</a>"""

    private val loginForm = """<input name="p_flow_id" value="100"><input name="p_flow_step_id" value="101"><input name="p_instance" value="3377">
        <input name="p_page_submission_id" value="PS"><input id="pSalt" value="S1"><input id="pPageItemsProtected" value="PR">
        <input name="P101_USER_TYPE" value="1"><input data-for="P101_USER_TYPE" value="CK1">
        <input name="P101_USER_TYPE_NAME" value="Părinte"><input data-for="P101_USER_TYPE_NAME" value="CK2">"""

    private val okLogin = """{"redirectURL":"javascript:window.location.href=atob(\"L29yZHMvci9hZ2VuZGEvbWFpbi9tYWluLXBhZ2U/c2Vzc2lvbj0xMjM0NQ==\")"}"""

    private fun mainPage(table: Boolean = true, child: String = "AAA", begin: String = "01.09.2026") = """
        <input name="p_flow_id" value="100"><input name="p_flow_step_id" value="1"><input name="p_instance" value="12345"><input id="pSalt" value="S2">
        <input id="P1_BEGIN_SEMESTER_DATE" value="$begin">
        ${if (table) """<table id="report_table_sem1" aria-label="Semestrul I"></table>""" else ""}
        <div id="t_TreeNav"><a class="a-TreeView-label${if (child == "AAA") " is-current" else ""}" href="/ords/r/agenda/main/main-page?user_eleve_id=AAA&amp;session=12345">A</a>
        <a class="a-TreeView-label${if (child == "BBB") " is-current" else ""}" href="/ords/r/agenda/main/main-page?user_eleve_id=BBB&amp;session=12345">B</a></div>
        <div id="orar_calendar_calendar"></div><script>{"ajaxIdentifier":"PLUGIN=CALTOKEN"}</script>"""

    private val card = """<div class="lesson-card"><div class="lesson-order">1</div><div class="lesson-time"><span>08:00</span><span>08:45</span></div><span class="lesson-text-wrap">Chimie</span><span class="lesson-grade">10</span></div>"""
    private val events = """[{"start":"2026-12-01","title":${org.json.JSONObject.quote(card)}}]"""

    /** Подставной портал: отвечает по таблице адрес -> ответ и запоминает запросы. */
    private class FakeTransport : HttpTransport {
        val log = mutableListOf<String>()
        val posts = mutableListOf<Pair<String, Map<String, String>>>()
        val routes = mutableMapOf<String, (Map<String, String>?) -> HttpReply>()
        var failWith: IOException? = null
        override fun get(url: String, referer: String?): HttpReply = handle("GET", url, null)
        override fun postForm(url: String, fields: Map<String, String>, referer: String?, ajax: Boolean): HttpReply {
            posts.add(url to fields)
            return handle("POST", url, fields)
        }
        override fun cancel() = Unit
        private fun handle(method: String, url: String, fields: Map<String, String>?): HttpReply {
            log.add("$method ${url.substringBefore('?')}")
            failWith?.let { throw it }
            val key = routes.keys.firstOrNull { url.contains(it) } ?: return HttpReply(404, "not found", url)
            return routes[key]!!(fields)
        }
    }

    private fun server(table: Boolean = true, child: String = "AAA", login: String = okLogin, calendar: String = events) = FakeTransport().apply {
        routes["main/public"] = { HttpReply(200, publicPage, "$origin/ords/r/agenda/main/public") }
        routes["login_desktop?p_dialog_cs"] = { HttpReply(200, loginForm, "$origin/ords/r/agenda/main/login_desktop?x") }
        routes["wwv_flow.accept"] = { HttpReply(200, login, "$origin/ords/wwv_flow.accept") }
        routes["user_eleve_id=BBB"] = { HttpReply(200, mainPage(table, "BBB"), "$origin/ords/r/agenda/main/main-page?user_eleve_id=BBB&session=12345") }
        routes["main-page?session"] = { HttpReply(200, mainPage(table, child), mainUrl) }
        routes["wwv_flow.ajax"] = { HttpReply(200, calendar, "$origin/ords/wwv_flow.ajax") }
    }

    private fun request(child: String = "", previous: String? = null, tableOptional: Boolean = false) =
        HttpRefreshRequest(1, "ion", "secret", child, "2026-12-06", previous, tableOptional)

    private fun run(t: FakeTransport, req: HttpRefreshRequest = request(), stages: MutableList<RefreshStage> = mutableListOf()) =
        PortalHttpFlow(t).run(req) { s, _ -> stages.add(s) }

    // ---------- успешный путь ----------

    @Test
    fun theWholeFlowWalksTheDocumentedSteps() {
        val t = server()

        val r = run(t)

        assertEquals(
            listOf(
                "GET $origin/ords/r/agenda/main/public",
                "GET $origin/ords/r/agenda/main/login_desktop",
                "POST $origin/ords/wwv_flow.accept",
                "GET $origin/ords/r/agenda/main/main-page",
                "POST $origin/ords/wwv_flow.ajax"
            ),
            t.log
        )
        assertTrue(r.mainHtml.contains("report_table_sem1"))
        assertEquals(1, r.lessons.size)
        assertEquals("Chimie", r.lessons[0].subject)
        assertEquals(listOf(10), r.lessons[0].grades)
        assertFalse(r.usedPreviousSession)
    }

    @Test
    fun theLoginPostCarriesTheTokensAndTheCredentials() {
        val t = server()
        run(t)

        val (url, fields) = t.posts.first()

        assertEquals("$origin/ords/wwv_flow.accept?p_context=main/login_desktop/3377", url)
        assertEquals("LOGIN", fields["p_request"])
        val json = org.json.JSONObject(fields["p_json"]!!)
        assertEquals("S1", json.getString("salt"))
        val items = json.getJSONObject("pageItems").getJSONArray("itemsToSubmit")
        assertEquals("ion", items.getJSONObject(2).getString("v"))
        assertEquals("secret", items.getJSONObject(3).getString("v"))
    }

    @Test
    fun theCalendarRequestUsesThePluginTokenTheSessionAndTheSemesterRange() {
        val t = server()
        run(t)

        val (url, fields) = t.posts.last()

        assertEquals("$origin/ords/wwv_flow.ajax?p_context=main/main-page/12345", url)
        assertEquals("PLUGIN=CALTOKEN", fields["p_request"])
        assertEquals("20260901000000", fields["x02"]) // начало семестра из P1_BEGIN_SEMESTER_DATE
        assertEquals("20270201000000", fields["x03"]) // первое число через месяц после следующего
        assertEquals("GET", fields["x01"])
    }

    @Test
    fun theHistoryIsFullWhenTheRangeStartsAtTheSemester() {
        val r = run(server())
        assertTrue(r.historyFull)
        assertEquals("2026-09-01", r.session.rangeStartIso)
        assertEquals(1, r.session.events.size)
    }

    @Test
    fun progressStagesGoInOrderSoTheBarOnlyGrows() {
        val stages = mutableListOf<RefreshStage>()
        run(server(), stages = stages)

        assertEquals(stages.sortedBy { it.ordinal }, stages)
        assertTrue(RefreshStage.LOGGING_IN in stages && RefreshStage.PAGING_BACK in stages)
    }

    // ---------- сеанс жив: без входа ----------

    @Test
    fun aLiveSessionSkipsTheLogin() {
        val t = server()

        val r = run(t, request(previous = mainUrl))

        assertTrue(r.usedPreviousSession)
        assertEquals(listOf("GET $origin/ords/r/agenda/main/main-page", "POST $origin/ords/wwv_flow.ajax"), t.log)
    }

    @Test
    fun anExpiredSessionFallsBackToTheFullLogin() {
        val t = server()
        t.routes["main-page?session"] = { HttpReply(200, "<html>login_desktop expired</html>", "$origin/ords/r/agenda/main/public") }
        // после входа главная снова отдаётся нормально
        var calls = 0
        t.routes["main-page?session"] = {
            calls++
            if (calls == 1) HttpReply(200, "<html>Sesiunea a expirat</html>", mainUrl) else HttpReply(200, mainPage(), mainUrl)
        }

        val r = run(t, request(previous = mainUrl))

        assertFalse(r.usedPreviousSession)
        assertTrue(t.log.contains("POST $origin/ords/wwv_flow.accept"))
    }

    // ---------- ребёнок ----------

    @Test
    fun anotherChildIsOpenedThroughTheTreeMenu() {
        val t = server(child = "AAA")

        val r = run(t, request(child = "BBB"))

        // после обычной главной был ещё один GET: по ссылке нужного ребёнка
        assertEquals(2, t.log.count { it.startsWith("GET $origin/ords/r/agenda/main/main-page") })
        assertTrue(r.mainHtml.contains("a-TreeView-label is-current\" href=\"/ords/r/agenda/main/main-page?user_eleve_id=BBB"))
    }

    @Test
    fun theRightChildIsNotSwitched() {
        val t = server(child = "AAA")
        run(t, request(child = "AAA"))
        assertEquals(1, t.log.count { it.startsWith("GET $origin/ords/r/agenda/main/main-page") })
    }

    // ---------- ошибки ----------

    @Test
    fun aWrongPasswordStopsImmediatelyWithoutRequestingTheMainPage() {
        val t = server(login = """{"error":{"errors":[{"message":"Utilizator sau parolă incorectă"}]}}""")

        try {
            run(t)
            fail("ждали ApexLoginException")
        } catch (e: ApexLoginException) {
            assertTrue(e.message!!.contains("логин или пароль"))
        }
        assertFalse(t.log.any { it.startsWith("GET $origin/ords/r/agenda/main/main-page") })
        assertFalse(t.log.any { it.contains("wwv_flow.ajax") })
    }

    @Test
    fun anUnexplainedLoginResponseIsAStructureErrorNotAPasswordError() {
        val t = server(login = "<html>Internal error</html>")

        try {
            run(t)
            fail("ждали ApexStructureException")
        } catch (e: ApexStructureException) {
            assertEquals("login-post", e.step)
        }
    }

    @Test
    fun aChangedPublicPageIsAStructureError() {
        val t = server()
        t.routes["main/public"] = { HttpReply(200, "<html>новая вёрстка</html>", "$origin/ords/r/agenda/main/public") }

        try {
            run(t)
            fail("ждали ApexStructureException")
        } catch (e: ApexStructureException) {
            assertEquals("public", e.step)
        }
    }

    @Test
    fun aServerErrorOnAStepIsAStructureError() {
        val t = server()
        t.routes["wwv_flow.ajax"] = { HttpReply(500, "oops", "$origin/ords/wwv_flow.ajax") }

        try {
            run(t)
            fail("ждали ApexStructureException")
        } catch (e: ApexStructureException) {
            assertEquals("calendar", e.step)
        }
    }

    @Test
    fun aBrokenCalendarAnswerIsAStructureError() {
        try {
            run(server(calendar = "<html>not json</html>"))
            fail("ждали ApexStructureException")
        } catch (e: ApexStructureException) {
            assertEquals("calendar", e.step)
        }
    }

    @Test
    fun noNetworkIsAnIoExceptionNotAStructureError() {
        val t = server().apply { failWith = IOException("Unable to resolve host") }

        try {
            run(t)
            fail("ждали IOException")
        } catch (e: IOException) {
            assertTrue(e.shortReason().contains("resolve"))
        }
    }

    // ---------- таблица Reușită ----------

    @Test
    fun aMissingTableIsASeparateKindOfFallback() {
        try {
            run(server(table = false))
            fail("ждали ApexStructureException")
        } catch (e: ApexStructureException) {
            assertTrue(e.missingTable)
            assertEquals("main-page", e.step)
        }
    }

    @Test
    fun aMissingTableIsFineWhenItIsKnownToBeOptional() {
        val t = server(table = false)

        val r = run(t, request(tableOptional = true))

        assertNotNull(r.session)
        assertEquals(1, r.lessons.size)
    }

    @Test
    fun theMissingTableIsDetectedBeforeTheCalendarIsRequested() {
        val t = server(table = false)
        try { run(t) } catch (e: ApexStructureException) { }
        assertFalse(t.log.any { it.contains("wwv_flow.ajax") })
    }

    // ---------- фоновая проверка: короткий период календаря ----------

    @Test
    fun aBackgroundRequestAsksOnlyThePreviousCurrentAndNextMonth() {
        val t = server()
        val req = HttpRefreshRequest(1, "ion", "secret", "", "2026-12-06", null, false, calendarMonthsBack = 1)

        val r = run(t, req)

        val fields = t.posts.last().second
        assertEquals("20261101000000", fields["x02"]) // первое число прошлого месяца, а не начало семестра
        assertEquals("20270201000000", fields["x03"]) // как и в обычном запросе: до конца следующего месяца
        assertEquals("2026-11-01", r.session.rangeStartIso)
        assertFalse(r.historyFull) // семестр начался раньше: прошлые месяцы целиком не загружены
        assertEquals(1, r.lessons.size) // то, что пришло, разобрано как обычно
    }

    @Test
    fun aBackgroundRequestWithoutMonthsBackKeepsTheSemesterRange() {
        val t = server()
        run(t, HttpRefreshRequest(1, "ion", "secret", "", "2026-12-06", null, false, calendarMonthsBack = null))
        assertEquals("20260901000000", t.posts.last().second["x02"])
    }
}
