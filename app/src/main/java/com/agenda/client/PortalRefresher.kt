package com.agenda.client

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** То, что нужно оркестратору от приложения сверх PortalEngineHost: принять страницу и уроки, собранные по HTTP. */
interface PortalRefreshHost : PortalEngineHost {
    /** Поток обновления (не главный): страница главной и уроки календаря собраны. historyFull: прошлые месяцы семестра уже внутри. */
    fun onHttpPage(html: String, lessons: List<Lesson>, historyFull: Boolean)
}

/**
 * Выбор способа обновления. Сначала быстрый HTTP-путь (PortalHttpFlow: вход и чтение страницы запросами, около секунды вместо
 * десятка секунд WebView). Если портал вернул не то, что ждём (изменились вёрстка или токены APEX), обновление автоматически идёт
 * через WebView (PortalWebEngine), а полоска прогресса при этом не откатывается назад.
 *   - неверный логин или пароль: ошибка сразу, без отката (WebView только повторил бы неудачный вход);
 *   - нет сети: ошибка сразу (WebView тоже не откроет портал);
 *   - всё остальное (структура): откат на WebView; два таких сбоя подряд отключают HTTP на сутки (HttpModePolicy).
 * Страница, прочитанная любым способом, идёт в один и тот же конвейер (PortalDataSync -> GradesMerge -> GradesRepository.sync).
 */
class PortalRefresher(
    context: Context,
    private val engine: PortalWebEngine,
    baseClient: OkHttpClient,
    private val host: PortalRefreshHost
) {
    private val tag = "AGENDA_DEBUG"
    private val main = Handler(Looper.getMainLooper())
    private val transport = OkHttpTransport(baseClient)
    private val flow = PortalHttpFlow(transport)
    private val modeStore = HttpModeStore(context)
    private val worker = Executors.newSingleThreadExecutor()

    private enum class Route { NONE, HTTP, WEBVIEW }

    /** Поколение обновления: ответ запоздавшей HTTP-попытки (отменили или прервал сторож) игнорируется. */
    @Volatile private var generation = 0
    private var route = Route.NONE
    private var fallbackForMissingTable = false
    @Volatile private var session: HttpSession? = null
    private val extraMonths = ConcurrentHashMap<String, List<CalendarEvent>>()

    /** Прогресс общий: им владеет движок, HTTP-путь двигает его теми же этапами (RefreshStage). */
    fun start(steps: Int) {
        fallbackForMissingTable = false
        val state = modeStore.load()
        val now = System.currentTimeMillis()
        // Пароль читаем, только если HTTP вообще можно пробовать; иначе одна строка в лог с причиной, чтобы не гадать
        val blocked = HttpModePolicy.blockReason(PortalHttpConfig.ENABLED, state, now)
        val creds = if (blocked == null) host.loadCredentials() else null
        val skip = blocked ?: if (creds == null) HttpSkip.NO_CREDENTIALS else null
        if (skip != null || creds == null) {
            Log.d(tag, HttpModePolicy.skipText(skip ?: HttpSkip.NO_CREDENTIALS, state, now))
            route = Route.WEBVIEW
            engine.start(steps) // HTTP отключён или нет сохранённого входа: как раньше
            return
        }
        route = Route.HTTP
        engine.beginTracking(steps)
        val gen = ++generation
        val req = HttpRefreshRequest(
            role = ApexProtocol.roleType(host.accountType),
            username = creds.first,
            password = creds.second,
            targetChildId = host.targetChildId(),
            todayIso = DiaryLogic.todayIso(),
            previousMainUrl = session?.mainUrl,
            tableOptional = state.tableOptional
        )
        worker.execute { runHttp(gen, steps, req) }
    }

    private fun runHttp(gen: Int, steps: Int, req: HttpRefreshRequest) {
        try {
            val result = flow.run(req) { stage, sub -> main.post { if (gen == generation) engine.advance(stage, sub) } }
            if (gen != generation) return
            session = result.session
            extraMonths.clear()
            Log.d(tag, "HTTP: страница и календарь получены (уроков ${result.lessons.size}, сеанс прежний: ${result.usedPreviousSession})")
            host.onHttpPage(result.mainHtml, result.lessons, result.historyFull)
        } catch (e: ApexLoginException) {
            post(gen) { session = null; engine.fail(e.message ?: "Портал не принял логин или пароль") }
        } catch (e: ApexStructureException) {
            post(gen) { onStructureFailure(e, steps) }
        } catch (e: IOException) {
            post(gen) { engine.fail("Не удалось открыть портал. Проверь интернет" + (host.lastSuccessText()?.let { ". Показаны данные от $it" } ?: "")) }
        } catch (e: Exception) {
            // Непредвиденная ошибка разбора: тоже не повод оставлять человека без данных
            post(gen) { onStructureFailure(ApexStructureException("unexpected", e.javaClass.simpleName), steps) }
        }
    }

    private fun post(gen: Int, block: () -> Unit) = main.post { if (gen == generation && engine.progress != null) block() }

    private fun onStructureFailure(e: ApexStructureException, steps: Int) {
        Log.w(tag, "HTTP-путь не сработал, откат на WebView: ${e.message}")
        session = null
        if (!e.missingTable) {
            modeStore.save(HttpModePolicy.afterStructureFailure(modeStore.load(), System.currentTimeMillis()))
        } else {
            fallbackForMissingTable = true
        }
        route = Route.WEBVIEW
        generation++ // запоздалые сообщения HTTP-попытки больше не нужны
        engine.startFallback(steps)
    }

    /** Движок закончил обновление ошибкой (в том числе по сторожу): запоздавший ответ HTTP не должен ничего менять. */
    fun onEngineFailed() {
        generation++
        transport.cancel()
    }

    /** Страница обработана (любым способом): учим политику HTTP. tableFound: в HTML нашлась таблица Reușită. */
    fun onPageProcessed(tableFound: Boolean) {
        var state = modeStore.load()
        if (route == Route.HTTP) {
            state = HttpModePolicy.afterSuccess(state)
        } else if (route == Route.WEBVIEW && fallbackForMissingTable) {
            state = HttpModePolicy.afterMissingTableCheck(state, tableFound, System.currentTimeMillis())
            fallbackForMissingTable = false
        }
        modeStore.save(state)
    }

    /** Обновление закончено: убрать прогресс. sessionOk: запомнить страницу WebView для его быстрого пути. */
    fun finish(sessionOk: Boolean) {
        if (route == Route.HTTP) engine.finishTracking() else engine.finish(sessionOk)
    }

    /** Смена аккаунта: сеансы (HTTP и WebView) стираются. */
    fun wipeSession() {
        generation++
        transport.cancel()
        transport.clearCookies()
        session = null
        extraMonths.clear()
        engine.wipeSession()
    }

    fun destroy() {
        generation++
        transport.cancel()
        worker.shutdownNow()
    }

    // ---------- «Detalii lecție» ----------

    /** Сначала источник, которым читали в последний раз (HTTP-сеанс или страница WebView), потом второй. */
    val pageAccess: PortalPageAccess = FallbackPageAccess(
        primary = { if (route == Route.HTTP) httpAccess else engine.pageAccess },
        secondary = { if (route == Route.HTTP) engine.pageAccess else httpAccess }
    )

    private val httpAccess = object : PortalPageAccess {
        private var shown = "" // какой месяц сейчас «показан»: календаря нет, держим счёт сами (главный поток)

        override fun snapshot(onDone: (CalendarSnapshot?) -> Unit) {
            shown = DiaryLogic.todayIso().take(7)
            monthSnapshot(shown, onDone)
        }

        override fun turnMonth(forward: Boolean, onDone: (CalendarSnapshot?) -> Unit) {
            val from = shown.ifEmpty { DiaryLogic.todayIso().take(7) }
            shown = ApexProtocol.shiftMonth(from, if (forward) 1 else -1)
            monthSnapshot(shown, onDone)
        }

        override fun fetchPage(path: String, onDone: (String?) -> Unit) {
            val url = LessonLinks.absoluteUrl(path)
            val s = session
            if (url == null || s == null) return onDone(null)
            worker.execute {
                val text = try {
                    val reply = transport.get(url, referer = s.mainUrl)
                    if (reply.code == 200) reply.body else null
                } catch (e: Exception) {
                    null
                }
                main.post { onDone(text) }
            }
        }

        private fun monthSnapshot(month: String, onDone: (CalendarSnapshot?) -> Unit) {
            val s = session ?: return onDone(null)
            val covered = month >= s.rangeStartIso.take(7) && month < s.rangeEndIso.take(7)
            if (covered) return onDone(CalendarSnapshot(month, ApexProtocol.snapshotHtml(s.events, month)))
            extraMonths[month]?.let { return onDone(CalendarSnapshot(month, ApexProtocol.snapshotHtml(it, month))) }
            // Месяц вне загруженного периода: один запрос календаря за этот месяц
            worker.execute {
                val events = try {
                    val fields = ApexProtocol.buildCalendarFields(s.context, s.plugin, "$month-01", ApexProtocol.shiftMonth(month, 1) + "-01")
                    val reply = transport.postForm(ApexProtocol.calendarUrl(s.context), fields, referer = s.mainUrl, ajax = true)
                    if (reply.code == 200) ApexProtocol.parseCalendarEvents(reply.body) else null
                } catch (e: Exception) {
                    null
                }
                if (events != null) extraMonths[month] = events
                main.post { onDone(events?.let { CalendarSnapshot(month, ApexProtocol.snapshotHtml(it, month)) }) }
            }
        }
    }
}
