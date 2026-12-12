package com.agenda.client

import java.io.IOException

/** Ответ сервера: код, тело и адрес, на котором остановились после переходов. */
data class HttpReply(val code: Int, val body: String, val finalUrl: String)

/**
 * Транспорт запросов к порталу (в приложении поверх OkHttp с общим CookieJar, в тестах подделка).
 * Сетевые сбои выбрасывают IOException; адреса вне портала транспорт обязан отвергать.
 */
interface HttpTransport {
    fun get(url: String, referer: String? = null): HttpReply
    fun postForm(url: String, fields: Map<String, String>, referer: String?, ajax: Boolean = false): HttpReply
    fun cancel()
}

class HttpRefreshRequest(
    val role: Int,
    val username: String,
    val password: String,
    val targetChildId: String,
    val todayIso: String,
    /** Адрес главной страницы с прошлого удачного обновления (сеанс мог ещё жить): null, если нет. */
    val previousMainUrl: String?,
    /** HTML главной без таблицы Reușită допустим (у пользователя она пуста). */
    val tableOptional: Boolean,
    /**
     * null: календарь с начала семестра (обычное обновление в приложении).
     * Число: только столько прошлых месяцев плюс текущий и следующий, одним запросом (фоновая проверка: меньше трафика).
     */
    val calendarMonthsBack: Int? = null
)

/** Данные сеанса после удачного чтения: нужны, чтобы потом брать «Detalii lecție» и другие месяцы без нового входа. */
class HttpSession(
    val mainUrl: String,
    val context: ApexPageContext,
    val plugin: String,
    val events: List<CalendarEvent>,
    val rangeStartIso: String,
    val rangeEndIso: String
)

class HttpRefreshResult(
    val mainHtml: String,
    val lessons: List<Lesson>,
    val session: HttpSession,
    /** Календарь запрошен с начала семестра: прошлые месяцы уже загружены целиком. */
    val historyFull: Boolean,
    val usedPreviousSession: Boolean
)

/**
 * Вход и чтение страницы без WebView, шаги протокола APEX портала:
 *  public -> окно входа -> POST входа -> главная -> (ребёнок) -> события календаря.
 * Ошибки: ApexLoginException (портал отклонил пароль), ApexStructureException (протокол изменился: откат на WebView),
 * IOException (сети нет).
 */
class PortalHttpFlow(private val http: HttpTransport) {

    fun run(req: HttpRefreshRequest, onStage: (RefreshStage, Int) -> Unit): HttpRefreshResult {
        onStage(RefreshStage.OPENING, 0)

        // Быстрый путь: сеанс ещё жив, главная открывается сразу и без входа
        var mainUrl: String? = null
        var mainHtml: String? = null
        var reused = false
        req.previousMainUrl?.let { url ->
            val reply = http.get(url)
            if (reply.code == 200 && ApexProtocol.isMainPage(reply.body) && ApexProtocol.isPortalUrl(reply.finalUrl)) {
                mainUrl = reply.finalUrl
                mainHtml = reply.body
                reused = true
            }
        }

        if (mainHtml == null) {
            val loggedIn = login(req, onStage)
            mainUrl = loggedIn.first
            mainHtml = loggedIn.second
        }

        onStage(RefreshStage.WAITING_TABLE, 0)
        var url = mainUrl!!
        var html = mainHtml!!
        if (!ApexProtocol.isMainPage(html)) throw ApexStructureException("main-page", "после входа открылась не главная страница")

        // Открыт не тот ребёнок: переходим по его ссылке из меню
        val kids = try { ChildrenParser.parse(html) } catch (e: Exception) { null }
        if (req.targetChildId.isNotEmpty() && kids != null && kids.currentId.isNotEmpty() && kids.currentId != req.targetChildId) {
            val link = ApexProtocol.findChildLink(html, url, req.targetChildId)
            if (link != null) {
                val reply = http.get(link, referer = url)
                requireOk(reply, "child")
                if (ApexProtocol.isMainPage(reply.body)) {
                    url = reply.finalUrl
                    html = reply.body
                }
            }
        }

        if (!req.tableOptional && !ApexProtocol.hasReusitaTable(html)) {
            throw ApexStructureException("main-page", "в HTML главной нет таблицы Reușită", missingTable = true)
        }

        // Календарь Agendă одним запросом
        onStage(RefreshStage.PAGING_BACK, 0)
        val ctx = ApexProtocol.parsePageContext(html, url)
        val plugin = ApexProtocol.findCalendarPlugin(html)
        val (start, end) = if (req.calendarMonthsBack != null) {
            ApexProtocol.calendarRange(req.todayIso, null, req.calendarMonthsBack)
        } else {
            ApexProtocol.calendarRange(req.todayIso, GradesParser.beginSemesterIso(html))
        }
        val reply = http.postForm(
            ApexProtocol.calendarUrl(ctx),
            ApexProtocol.buildCalendarFields(ctx, plugin, start, end),
            referer = url,
            ajax = true
        )
        requireOk(reply, "calendar")
        val events = ApexProtocol.parseCalendarEvents(reply.body)
        val lessons = ApexProtocol.lessonsFromEvents(events)
        onStage(RefreshStage.PAGING_BACK, 5)

        val begin = GradesParser.beginSemesterIso(html)
        val full = begin != null && start <= begin
        return HttpRefreshResult(html, lessons, HttpSession(url, ctx, plugin, events, start, end), full, reused)
    }

    private fun requireOk(reply: HttpReply, step: String) {
        if (reply.code != 200) throw ApexStructureException(step, "сервер ответил кодом ${reply.code}")
    }

    /** Полный вход: возвращает адрес и HTML главной страницы. */
    private fun login(req: HttpRefreshRequest, onStage: (RefreshStage, Int) -> Unit): Pair<String, String> {
        // 1. публичная страница и ссылка на окно входа
        val pub = http.get(ApexProtocol.PUBLIC_URL)
        requireOk(pub, "public")
        onStage(RefreshStage.PAGE_LOADED, 0)
        val dialogUrl = ApexProtocol.findLoginDialogUrl(pub.body, pub.finalUrl, req.role)

        // 2. окно входа: токены формы
        onStage(RefreshStage.CHOOSING_ROLE, 0)
        val dialog = http.get(dialogUrl, referer = pub.finalUrl)
        requireOk(dialog, "login-form")
        val form = ApexProtocol.parseLoginForm(dialog.body, req.role)

        // 3. отправка логина и пароля
        onStage(RefreshStage.LOGGING_IN, 0)
        val posted = http.postForm(
            ApexProtocol.loginPostUrl(form),
            ApexProtocol.buildLoginFields(form, req.username, req.password),
            referer = dialog.finalUrl
        )
        onStage(RefreshStage.SUBMITTED, 0)
        // Сообщение об ошибке входа бывает и при кодах 4xx: смотрим тело раньше, чем код
        val outcome = ApexProtocol.parseLoginResponse(posted.body, posted.finalUrl)
        when (outcome) {
            is LoginOutcome.Rejected -> throw ApexLoginException("Портал не принял логин или пароль. Проверь их в разделе «Аккаунт»")
            is LoginOutcome.Unknown -> throw ApexStructureException("login-post", "код ${posted.code}: ${outcome.hint}")
            is LoginOutcome.Redirect -> Unit
        }
        val redirect = (outcome as LoginOutcome.Redirect).url

        // 4. главная страница
        val main = http.get(redirect, referer = dialog.finalUrl)
        requireOk(main, "main-page")
        if (!ApexProtocol.isPortalUrl(main.finalUrl)) throw ApexStructureException("main-page", "переход вне портала")
        return main.finalUrl to main.body
    }
}

/** Вспомогательное: сетевая ошибка в читаемом виде для статуса. */
fun IOException.shortReason(): String = message?.take(80) ?: javaClass.simpleName
