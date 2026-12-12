package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.json.JSONObject

class ApexProtocolTest {

    private val base = "https://agenda.sime.md/ords/r/agenda/main/public"

    // ---------- Base64 ----------

    @Test
    fun base64DecodesPlainAndUrlSafeAndUnpadded() {
        assertEquals("/ords/r/agenda/main/main-page?session=12345",
            Base64Lite.decodeToString("L29yZHMvci9hZ2VuZGEvbWFpbi9tYWluLXBhZ2U/c2Vzc2lvbj0xMjM0NQ=="))
        assertEquals("/ords/r/agenda/main/main-page?session=12345",
            Base64Lite.decodeToString("L29yZHMvci9hZ2VuZGEvbWFpbi9tYWluLXBhZ2U_c2Vzc2lvbj0xMjM0NQ")) // url-safe, без «=»
        assertEquals("Părinte", Base64Lite.decodeToString("UMSDcmludGU="))
    }

    @Test
    fun base64RejectsGarbage() {
        assertNull(Base64Lite.decode(""))
        assertNull(Base64Lite.decode("a"))
        assertNull(Base64Lite.decode("###"))
    }

    // ---------- шаг 1: ссылка на вход ----------

    private val publicPage = """
        <html><body>
        <a href="javascript:apex.theme42.dialog('https://agenda.sime.md/ords/r/agenda/main/login_desktop?p_dialog_cs=ABC&amp;p101_user_type=1&amp;session=0',{title:'x'})">Părinte</a>
        <a href="/ords/r/agenda/main/login_desktop?p101_user_type=2&amp;p_dialog_cs=DEF&amp;session=0">Elev</a>
        </body></html>
    """.trimIndent()

    @Test
    fun theParentLinkIsFoundInsideAJavascriptDialogCall() {
        val url = ApexProtocol.findLoginDialogUrl(publicPage, base, 1)
        assertTrue(url.startsWith("https://agenda.sime.md/ords/r/agenda/main/login_desktop?"))
        assertTrue(url.contains("p101_user_type=1"))
        assertTrue(url.contains("p_dialog_cs=ABC&p101_user_type=1")) // &amp; превращён в &
    }

    @Test
    fun theStudentLinkIsRelativeAndGetsResolved() {
        val url = ApexProtocol.findLoginDialogUrl(publicPage, base, 2)
        assertTrue(url.startsWith("https://agenda.sime.md/ords/r/agenda/main/login_desktop?p101_user_type=2"))
    }

    @Test
    fun jsEscapedLinkIsUnescaped() {
        val html = """var u = "https:\/\/agenda.sime.md\/ords\/r\/agenda\/main\/login_desktop?p101_user_type=1\u0026p_dialog_cs=Z";"""
        val url = ApexProtocol.findLoginDialogUrl(html, base, 1)
        assertEquals("https://agenda.sime.md/ords/r/agenda/main/login_desktop?p101_user_type=1&p_dialog_cs=Z", url)
    }

    // Так выглядит живая страница /public: ссылка целиком записана HTML-сущностями (&#x3A; это «:», &#x5C; это «\»),
    // а внутри неё адрес ещё и в JS-экранировании (\u002F, \u0026).
    private val livePublicPage = """
        <a class="t-Button" href="javascript&#x3A;apex.theme42.dialog&#x28;&#x27;&#x5C;u002Fords&#x5C;u002Fr&#x5C;u002Fagenda&#x5C;u002Fmain&#x5C;u002Flogin_desktop&#x3F;p101_user_type&#x3D;1&#x5C;u0026p_dialog_cs&#x3D;ABC&#x5C;u0026session&#x3D;0&#x27;&#x2C;&#x7B;title&#x3A;&#x27;Autentificare&#x27;&#x7D;&#x29;">Părinte</a>
        <a class="t-Button" href="javascript&#x3A;apex.theme42.dialog&#x28;&#x27;&#x5C;u002Fords&#x5C;u002Fr&#x5C;u002Fagenda&#x5C;u002Fmain&#x5C;u002Flogin_desktop&#x3F;p101_user_type&#x3D;2&#x5C;u0026p_dialog_cs&#x3D;DEF&#x5C;u0026session&#x3D;0&#x27;&#x2C;&#x7B;title&#x3A;&#x27;Autentificare&#x27;&#x7D;&#x29;">Elev</a>
    """.trimIndent()

    @Test
    fun aHexEscapedHrefFromTheLivePublicPageIsFound() {
        assertEquals(
            "https://agenda.sime.md/ords/r/agenda/main/login_desktop?p101_user_type=1&p_dialog_cs=ABC&session=0",
            ApexProtocol.findLoginDialogUrl(livePublicPage, base, 1)
        )
        assertEquals(
            "https://agenda.sime.md/ords/r/agenda/main/login_desktop?p101_user_type=2&p_dialog_cs=DEF&session=0",
            ApexProtocol.findLoginDialogUrl(livePublicPage, base, 2)
        )
    }

    @Test
    fun entitiesAreDecodedBeforeTheJsEscapesAndInTheRightOrder() {
        assertEquals("javascript:apex.theme42.dialog('/x?a=1&b=2')", ApexProtocol.unescapeUrl("javascript&#x3A;apex.theme42.dialog&#x28;&#x27;&#x5C;u002Fx&#x3F;a&#x3D;1&#x5C;u0026b&#x3D;2&#x27;&#x29;"))
        assertEquals("a?x=1&y=2", ApexProtocol.unescapeUrl("a?x=1&amp;y=2"))
        assertEquals("a?x=1&y=2", ApexProtocol.unescapeUrl("a?x=1&#38;y=2"))
        assertEquals("a?x=1&y=2", ApexProtocol.unescapeUrl("a?x=1&#x26;y=2"))
    }

    @Test
    fun anAddressWithAnUnescapedAmpersandIsNotMangledByLegacyEntities() {
        // &sect и &copy в обычном тексте HTML раскрылись бы в § и ©, а в адресе это просто параметры
        assertEquals("/x?a=1&section=2&copy=3&para=4", ApexProtocol.unescapeUrl("/x?a=1&section=2&copy=3&para=4"))
    }

    @Test
    fun aPlainTextWithoutAmpersandsIsReturnedAsIs() {
        assertEquals("login_desktop?p101_user_type=1", ApexProtocol.unescapeUrl("login_desktop?p101_user_type=1"))
    }

    @Test
    fun missingLinkOrRoleIsAStructureError() {
        for (bad in listOf("<html>ничего</html>", """<a href="/x/login_desktop?p101_user_type=2">e</a>""")) {
            try {
                ApexProtocol.findLoginDialogUrl(bad, base, 1)
                fail("ждали ApexStructureException")
            } catch (e: ApexStructureException) {
                assertEquals("public", e.step)
            }
        }
    }

    @Test
    fun aLinkToAnotherSiteIsRefused() {
        val html = """<a href="https://evil.example.com/login_desktop?p101_user_type=1">x</a>"""
        try {
            ApexProtocol.findLoginDialogUrl(html, base, 1)
            fail("ждали ApexStructureException")
        } catch (e: ApexStructureException) {
            assertTrue(e.message!!.contains("не на портал"))
        }
    }

    @Test
    fun roleTypeMatchesTheAccount() {
        assertEquals(1, ApexProtocol.roleType(AccountType.PARENT))
        assertEquals(2, ApexProtocol.roleType(AccountType.STUDENT))
    }

    // ---------- шаг 2: форма входа ----------

    private val loginForm = """
        <form>
        <input type="hidden" name="p_flow_id" value="100" id="pFlowId">
        <input type="hidden" name="p_flow_step_id" value="101" id="pFlowStepId">
        <input type="hidden" name="p_instance" value="3377" id="pInstance">
        <input type="hidden" name="p_page_submission_id" value="PSID9" id="pPageSubmissionId">
        <input type="hidden" id="pSalt" value="987654321">
        <input type="hidden" id="pPageItemsProtected" value="PROT==">
        <input type="hidden" name="P101_USER_TYPE" id="P101_USER_TYPE" value="1">
        <input type="hidden" data-for="P101_USER_TYPE" value="CKTYPE">
        <input type="hidden" name="P101_USER_TYPE_NAME" id="P101_USER_TYPE_NAME" value="Părinte">
        <input type="hidden" data-for="P101_USER_TYPE_NAME" value="CKNAME">
        <input type="text" name="P101_USERNAME" id="P101_USERNAME" value="">
        </form>
    """.trimIndent()

    @Test
    fun loginFormTokensAreRead() {
        val f = ApexProtocol.parseLoginForm(loginForm, 1)

        assertEquals("100", f.flowId)
        assertEquals("101", f.flowStepId)
        assertEquals("3377", f.instance)
        assertEquals("PSID9", f.pageSubmissionId)
        assertEquals("987654321", f.salt)
        assertEquals("PROT==", f.protectedToken)
        assertEquals(listOf(ApexItem("P101_USER_TYPE", "1", "CKTYPE"), ApexItem("P101_USER_TYPE_NAME", "Părinte", "CKNAME")), f.items)
    }

    @Test
    fun loginFormTokensCanAlsoComeFromJsonInThePage() {
        val html = """
            <input name="p_flow_id" value="100"><input name="p_flow_step_id" value="101"><input name="p_instance" value="5">
            <input name="p_page_submission_id" value="S">
            <script>var cfg = {"salt":"777","pageItems":{"protected":"PP","itemsToSubmit":[{"n":"P101_USER_TYPE","v":"2","ck":"JSCK"}]}};</script>
        """.trimIndent()

        val f = ApexProtocol.parseLoginForm(html, 2)

        assertEquals("777", f.salt)
        assertEquals("PP", f.protectedToken)
        assertEquals(ApexItem("P101_USER_TYPE", "2", "JSCK"), f.items.first())
    }

    @Test
    fun loginFormJsonInsideAnEscapedAttributeIsStillRead() {
        // APEX иногда кладёт JSON в атрибут: кавычки там &quot;, а двоеточия бывают &#x3A;
        val html = """
            <input name="p_flow_id" value="100"><input name="p_flow_step_id" value="101"><input name="p_instance" value="5">
            <input name="p_page_submission_id" value="S">
            <div data-cfg="{&quot;salt&quot;:&quot;777&quot;,&quot;pageItems&quot;:{&quot;protected&quot;:&quot;PP&quot;,&quot;itemsToSubmit&quot;:[{&quot;n&quot;:&quot;P101_USER_TYPE&quot;,&quot;v&quot;:&quot;2&quot;,&quot;ck&quot;:&quot;JSCK&quot;}]}}"></div>
        """.trimIndent()

        val f = ApexProtocol.parseLoginForm(html, 2)

        assertEquals("777", f.salt)
        assertEquals("PP", f.protectedToken)
        assertEquals(ApexItem("P101_USER_TYPE", "2", "JSCK"), f.items.first())
    }

    @Test
    fun theRoleValueFallsBackToTheKnownRoleWhenTheFieldIsMissing() {
        val html = loginForm.replace(Regex("<input type=\"hidden\" name=\"P101_USER_TYPE\"[^>]*>"), "")
        assertEquals("1", ApexProtocol.parseLoginForm(html, 1).items.first().value)
    }

    @Test
    fun aMissingTokenIsAStructureErrorNamingTheField() {
        for (field in listOf("p_flow_id", "p_flow_step_id", "p_instance", "p_page_submission_id")) {
            val html = loginForm.replace(Regex("<input[^>]*name=\"$field\"[^>]*>"), "")
            try {
                ApexProtocol.parseLoginForm(html, 1)
                fail("ждали ошибку для $field")
            } catch (e: ApexStructureException) {
                assertEquals("login-form", e.step)
                assertTrue(e.message!!.contains(field))
            }
        }
    }

    @Test
    fun noSaltIsAStructureError() {
        try {
            ApexProtocol.parseLoginForm(loginForm.replace("""<input type="hidden" id="pSalt" value="987654321">""", ""), 1)
            fail("ждали ApexStructureException")
        } catch (e: ApexStructureException) {
            assertTrue(e.message!!.contains("salt"))
        }
    }

    @Test
    fun checksumsWithoutAProtectedTokenAreAStructureError() {
        try {
            ApexProtocol.parseLoginForm(loginForm.replace("""<input type="hidden" id="pPageItemsProtected" value="PROT==">""", ""), 1)
            fail("ждали ApexStructureException")
        } catch (e: ApexStructureException) {
            assertTrue(e.message!!.contains("protected"))
        }
    }

    // ---------- шаг 3: тело запроса входа ----------

    @Test
    fun theLoginPostGoesToWwvFlowAcceptWithTheInstance() {
        assertEquals("https://agenda.sime.md/ords/wwv_flow.accept?p_context=main/login_desktop/3377",
            ApexProtocol.loginPostUrl(ApexProtocol.parseLoginForm(loginForm, 1)))
    }

    @Test
    fun theLoginFieldsCarryEverythingTheServerChecks() {
        val form = ApexProtocol.parseLoginForm(loginForm, 1)

        val fields = ApexProtocol.buildLoginFields(form, "ion", "p\"a\\ss&=")

        assertEquals(listOf("p_flow_id", "p_flow_step_id", "p_instance", "p_page_submission_id", "p_request", "p_reload_on_submit", "p_json"), fields.keys.toList())
        assertEquals("LOGIN", fields["p_request"])
        assertEquals("S", fields["p_reload_on_submit"])
        val json = JSONObject(fields["p_json"]!!)
        assertEquals("987654321", json.getString("salt"))
        val page = json.getJSONObject("pageItems")
        assertEquals("PROT==", page.getString("protected"))
        assertEquals("", page.getString("rowVersion"))
        val items = page.getJSONArray("itemsToSubmit")
        assertEquals(4, items.length())
        assertEquals("P101_USER_TYPE", items.getJSONObject(0).getString("n"))
        assertEquals("CKTYPE", items.getJSONObject(0).getString("ck"))
        assertEquals("P101_USERNAME", items.getJSONObject(2).getString("n"))
        assertEquals("ion", items.getJSONObject(2).getString("v"))
        assertEquals("p\"a\\ss&=", items.getJSONObject(3).getString("v")) // спецсимволы пароля переживают JSON
        assertTrue(!items.getJSONObject(2).has("ck")) // у логина и пароля контрольной суммы нет
    }

    @Test
    fun theSuccessfulLoginRedirectIsDecodedFromAtob() {
        val body = """{"redirectURL":"javascript:window.location.href=atob(\"L29yZHMvci9hZ2VuZGEvbWFpbi9tYWluLXBhZ2U/c2Vzc2lvbj0xMjM0NQ==\")"}"""

        val outcome = ApexProtocol.parseLoginResponse(body, "https://agenda.sime.md/ords/wwv_flow.accept")

        assertEquals(LoginOutcome.Redirect("https://agenda.sime.md/ords/r/agenda/main/main-page?session=12345"), outcome)
    }

    @Test
    fun aPlainRedirectUrlWorksToo() {
        val body = """{"redirectURL":"https:\/\/agenda.sime.md\/ords\/r\/agenda\/main\/main-page?session=777"}"""
        assertEquals(LoginOutcome.Redirect("https://agenda.sime.md/ords/r/agenda/main/main-page?session=777"),
            ApexProtocol.parseLoginResponse(body, "https://agenda.sime.md/ords/wwv_flow.accept"))
    }

    @Test
    fun aRedirectToAnotherSiteIsNotFollowed() {
        val evil = "aHR0cHM6Ly9ldmlsLmV4YW1wbGUuY29tL3g=" // https://evil.example.com/x
        val outcome = ApexProtocol.parseLoginResponse("""atob("$evil")""", "https://agenda.sime.md/ords/wwv_flow.accept")
        assertTrue(outcome is LoginOutcome.Unknown)
    }

    @Test
    fun aWrongPasswordMessageIsRecognised() {
        val body = """{"error":{"errors":[{"message":"Nume de utilizator sau parolă incorecte."}]}}"""
        val outcome = ApexProtocol.parseLoginResponse(body, "https://agenda.sime.md/")
        assertTrue(outcome is LoginOutcome.Rejected)
    }

    @Test
    fun aRussianOrHtmlLoginErrorIsRecognisedToo() {
        assertTrue(ApexProtocol.parseLoginResponse("""{"errors":[{"message":"Неверный логин или пароль"}]}""", "https://agenda.sime.md/") is LoginOutcome.Rejected)
        assertTrue(ApexProtocol.parseLoginResponse("""<div class="t-Alert-body">Parola este invalidă</div>""", "https://agenda.sime.md/") is LoginOutcome.Rejected)
    }

    @Test
    fun aProtectionErrorIsNotMistakenForABadPassword() {
        // слово «parola» в сообщении есть, но речь о нарушении защиты состояния сеанса: это ошибка нашего запроса
        val body = """{"error":{"errors":[{"message":"Session state protection violation: checksum for parola item"}]}}"""
        assertTrue(ApexProtocol.parseLoginResponse(body, "https://agenda.sime.md/") is LoginOutcome.Unknown)
    }

    @Test
    fun anEmptyOrUnrelatedResponseIsUnknown() {
        assertTrue(ApexProtocol.parseLoginResponse("", "https://agenda.sime.md/") is LoginOutcome.Unknown)
        assertTrue(ApexProtocol.parseLoginResponse("<html>login_desktop</html>", "https://agenda.sime.md/") is LoginOutcome.Unknown)
        assertTrue(ApexProtocol.parseLoginResponse("""{"error":{"errors":[{"message":"Eroare internă"}]}}""", "https://agenda.sime.md/") is LoginOutcome.Unknown)
    }

    // ---------- шаг 4: главная и ребёнок ----------

    @Test
    fun mainPageDetection() {
        assertTrue(ApexProtocol.isMainPage("""<input id="P1_BEGIN_SEMESTER_DATE" value="x">"""))
        assertTrue(ApexProtocol.isMainPage("""<div id="orar_calendar_calendar"></div>"""))
        assertTrue(!ApexProtocol.isMainPage("<html>login_desktop</html>"))
        assertTrue(ApexProtocol.hasReusitaTable("""<table id="report_table_sem1"></table>"""))
        assertTrue(!ApexProtocol.hasReusitaTable("""<div id="orar_calendar_calendar"></div>"""))
    }

    @Test
    fun theChildLinkIsFoundInTheTreeMenu() {
        val html = """<div id="t_TreeNav"><ul>
            <li><a class="a-TreeView-label is-current" href="/ords/r/agenda/main/main-page?user_eleve_id=AAA111&amp;session=1">A</a></li>
            <li><a class="a-TreeView-label" href="/ords/r/agenda/main/main-page?user_eleve_id=BBB222&amp;clear=1&amp;session=1">B</a></li></ul></div>"""

        assertEquals("https://agenda.sime.md/ords/r/agenda/main/main-page?user_eleve_id=BBB222&clear=1&session=1",
            ApexProtocol.findChildLink(html, "https://agenda.sime.md/ords/r/agenda/main/main-page?session=1", "BBB222"))
        assertNull(ApexProtocol.findChildLink(html, base, "CCC333"))
        assertNull(ApexProtocol.findChildLink(html, base, ""))
    }

    @Test
    fun queryParamsAreReadFromUrls() {
        assertEquals("12345", ApexProtocol.queryParam("https://agenda.sime.md/x?a=1&session=12345#f", "session"))
        assertNull(ApexProtocol.queryParam("https://agenda.sime.md/x", "session"))
    }

    // ---------- шаг 5: календарь ----------

    private val mainPage = """
        <input name="p_flow_id" value="100" id="pFlowId"><input name="p_flow_step_id" value="1" id="pFlowStepId">
        <input name="p_instance" value="12345" id="pInstance"><input id="pSalt" value="555">
        <div id="orar_calendar_calendar"></div>
        <script>apex.region.create("orar_calendar",{"ajaxIdentifier":"PLUGIN=ABCdef123_-x"});</script>
    """.trimIndent()

    @Test
    fun pageContextAndPluginAreRead() {
        val ctx = ApexProtocol.parsePageContext(mainPage, "https://agenda.sime.md/ords/r/agenda/main/main-page?session=12345")

        assertEquals(ApexPageContext("100", "1", "12345", "555"), ctx)
        assertEquals("PLUGIN=ABCdef123_-x", ApexProtocol.findCalendarPlugin(mainPage))
        assertEquals("https://agenda.sime.md/ords/wwv_flow.ajax?p_context=main/main-page/12345", ApexProtocol.calendarUrl(ctx))
    }

    @Test
    fun theCalendarTokenAndSaltInEscapedMarkupAreFound() {
        val html = """
            <input name="p_flow_id" value="100" id="pFlowId"><input name="p_flow_step_id" value="1" id="pFlowStepId">
            <input name="p_instance" value="12345" id="pInstance">
            <div id="orar_calendar_calendar" data-cfg="{&quot;salt&quot;:&quot;555&quot;,&quot;ajaxIdentifier&quot;:&quot;PLUGIN&#x3D;ABCdef123_-x&quot;}"></div>
        """.trimIndent()

        val ctx = ApexProtocol.parsePageContext(html, "https://agenda.sime.md/ords/r/agenda/main/main-page?session=12345")

        assertEquals("555", ctx.salt)
        assertEquals("PLUGIN=ABCdef123_-x", ApexProtocol.findCalendarPlugin(html))
    }

    @Test
    fun aCalendarInfoLinkInEscapedMarkupIsFoundInAnEvent() {
        val title = "<div class='lesson-card'><a href='&#x2F;ords&#x2F;r&#x2F;agenda&#x2F;main&#x2F;calendar-info&#x3F;p_id&#x3D;7&amp;session&#x3D;1'>Matematica</a></div>"
        val events = ApexProtocol.parseCalendarEvents("""[{"start":"2026-11-03T08:00:00","title":"$title"}]""")

        assertEquals(1, events.size)
        assertEquals("/ords/r/agenda/main/calendar-info?p_id=7&session=1", events[0].linkPath)
    }

    @Test
    fun theInstanceFallsBackToTheSessionInTheUrl() {
        val html = mainPage.replace("""<input name="p_instance" value="12345" id="pInstance">""", "")
        assertEquals("999", ApexProtocol.parsePageContext(html, "https://agenda.sime.md/x?session=999").instance)
    }

    @Test
    fun withSeveralPluginTokensTheCalendarOneIsChosenByItsNeighbourhood() {
        val filler = "x".repeat(4000)
        val html = """PLUGIN=OTHER1 $filler <div id="orar_calendar_calendar"></div> "ajaxIdentifier":"PLUGIN=CAL2" $filler PLUGIN=OTHER3"""

        assertEquals("PLUGIN=CAL2", ApexProtocol.findCalendarPlugin(html))
    }

    @Test
    fun anAmbiguousOrMissingPluginIsAStructureError() {
        for (html in listOf("<html></html>", "PLUGIN=AAA and PLUGIN=BBB without any calendar word")) {
            try {
                ApexProtocol.findCalendarPlugin(html)
                fail("ждали ApexStructureException")
            } catch (e: ApexStructureException) {
                assertEquals("calendar", e.step)
            }
        }
    }

    @Test
    fun theCalendarRequestHasTheDocumentedFields() {
        val ctx = ApexPageContext("100", "1", "12345", "555")

        val f = ApexProtocol.buildCalendarFields(ctx, "PLUGIN=ABC", "2026-09-01", "2027-01-01")

        assertEquals("PLUGIN=ABC", f["p_request"])
        assertEquals("GET", f["x01"])
        assertEquals("20260901000000", f["x02"])
        assertEquals("20270101000000", f["x03"])
        assertEquals("555", JSONObject(f["p_json"]!!).getString("salt"))
        assertEquals("12345", f["p_instance"])
    }

    @Test
    fun theRangeStartsAtTheSemesterAndEndsAfterNextMonth() {
        assertEquals("2026-09-01" to "2027-02-01", ApexProtocol.calendarRange("2026-12-06", "2026-09-01"))
    }

    @Test
    fun withoutASemesterDateTheRangeGoesFourMonthsBack() {
        assertEquals("2026-08-01" to "2027-02-01", ApexProtocol.calendarRange("2026-12-06", null))
        assertEquals("2026-08-01" to "2027-02-01", ApexProtocol.calendarRange("2026-12-06", "2027-01-11")) // «начало» в будущем: игнорируем
    }

    @Test
    fun monthsShiftAcrossYears() {
        assertEquals("2027-01", ApexProtocol.shiftMonth("2026-12", 1))
        assertEquals("2026-12", ApexProtocol.shiftMonth("2027-01", -1))
        assertEquals("2024-11", ApexProtocol.shiftMonth("2026-03", -16))
        assertEquals("2027-02", ApexProtocol.shiftMonth("2026-12", 2))
    }

    private val card = """<div class="lesson-card"><div class="lesson-left"><div class="lesson-order">2</div><div class="lesson-time"><span>09:00</span><span>09:45</span></div></div><div class="lesson-right"><div class="lesson-line1"><span class="lesson-text-wrap">Chimie</span></div><span class="lesson-grade">9</span></div></div>"""
    private val link = "/ords/r/agenda/main/calendar-info?p19_lesson_date=01.10.2026&p19_orar_id=77&cs=ZZ"

    private fun eventsJson(extra: String = "") =
        """[{"start":"2026-10-01T09:00:00","title":${JSONObject.quote(card)},"url":${JSONObject.quote("javascript:apex.theme42.dialog('$link',{})")}$extra},
            {"start":"2026-10-02","title":${JSONObject.quote(card.replace(">Chimie<", ">Istorie<"))}}]"""

    @Test
    fun eventsGiveDatesTitlesAndCalendarInfoLinks() {
        val events = ApexProtocol.parseCalendarEvents(eventsJson())

        assertEquals(2, events.size)
        assertEquals("2026-10-01", events[0].date)
        assertTrue(events[0].titleHtml.contains("lesson-card"))
        assertEquals(link, events[0].linkPath)
        assertNull(events[1].linkPath)
    }

    @Test
    fun anObjectWrapperAndEmptyArrayWork() {
        assertEquals(2, ApexProtocol.parseCalendarEvents("""{"events":${eventsJson()}}""").size)
        assertTrue(ApexProtocol.parseCalendarEvents("[]").isEmpty())
    }

    @Test
    fun notJsonOrNoArrayIsAStructureError() {
        for (bad in listOf("<html>Error</html>", "{\"x\":1}", "[{")) {
            try {
                ApexProtocol.parseCalendarEvents(bad)
                fail("ждали ApexStructureException для $bad")
            } catch (e: ApexStructureException) {
                assertEquals("calendar", e.step)
            }
        }
    }

    @Test
    fun eventsWithoutADateOrTitleAreSkipped() {
        val json = """[{"start":"","title":"x"},{"start":"2026-10-01"},{"start":"2026-10-01","title":"<div class='lesson-card'></div>"}]"""
        assertEquals(1, ApexProtocol.parseCalendarEvents(json).size)
    }

    @Test
    fun eventsBecomeLessonsThroughTheSameParserAsTheWebViewCalendar() {
        val lessons = ApexProtocol.lessonsFromEvents(ApexProtocol.parseCalendarEvents(eventsJson()))

        assertEquals(2, lessons.size)
        assertEquals("Chimie", lessons[0].subject)
        assertEquals("2026-10-01", lessons[0].date)
        assertEquals(2, lessons[0].order)
        assertEquals(listOf(9), lessons[0].grades)
        assertEquals("Istorie", lessons[1].subject)
    }

    @Test
    fun aWordGradeInACalendarEventIsKeptAsATextMark() {
        val json = """[{"start":"2026-10-01","title":${JSONObject.quote(card.replace(">9<", ">Foarte bine<"))}}]"""

        val lesson = ApexProtocol.lessonsFromEvents(ApexProtocol.parseCalendarEvents(json)).single()

        assertTrue(lesson.grades.isEmpty())
        assertEquals(listOf(TextMark.FOARTE_BINE), lesson.textMarks)
    }

    @Test
    fun theSnapshotCarriesLinksThatLessonLinksUnderstands() {
        val events = ApexProtocol.parseCalendarEvents(eventsJson())

        val links = LessonLinks.parse(ApexProtocol.snapshotHtml(events, "2026-10"))

        assertEquals(1, links.size)
        assertEquals(LessonLink("2026-10-01", 2, "Chimie", "", link), links[0])
        assertTrue(LessonLinks.parse(ApexProtocol.snapshotHtml(events, "2026-11")).isEmpty())
    }

    // ---------- уроки из календаря и из DOM ----------

    private fun lesson(date: String, subject: String) = Lesson(date, 1, "08:00", "08:45", subject, "", "", "", emptyList())

    @Test
    fun calendarLessonsWinAndDomLessonsFillOnlyMissingDays() {
        val calendar = listOf(lesson("2026-12-01", "Chimie"))
        val dom = listOf(lesson("2026-12-01", "Старое из DOM"), lesson("2026-12-02", "Istorie"))

        val result = ApexProtocol.combineLessons(calendar, dom)

        assertEquals(listOf("Chimie", "Istorie"), result.map { it.subject })
    }

    @Test
    fun withoutACalendarTheDomLessonsAreUsedAsIs() {
        val dom = listOf(lesson("2026-12-02", "Istorie"))

        assertEquals(dom, ApexProtocol.combineLessons(null, dom))
    }

    @Test
    fun anEmptyCalendarStillReplacesNothingButKeepsDomDays() {
        assertEquals(listOf("Istorie"), ApexProtocol.combineLessons(emptyList(), listOf(lesson("2026-12-02", "Istorie"))).map { it.subject })
    }
}
