package com.agenda.client

import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * Что движку нужно от приложения. Реализует MainActivity. Методы «главного потока» вызываются в нём,
 * onMainPage и onMonthPage приходят из потока моста WebView (там можно спокойно разбирать страницу и писать на диск).
 */
interface PortalEngineHost {
    val accountType: AccountType

    /** id ребёнка, чьи данные нужны (пусто: тот, кого портал откроет сам). */
    fun targetChildId(): String

    /** Логин и пароль из защищённого хранилища; null: не сохранены. Просится только когда на странице найдена форма входа. */
    fun loadCredentials(): Pair<String, String>?

    /** Время последних удачных данных («05.12 10:00») для сообщений об ошибках; null: ещё не было. */
    fun lastSuccessText(): String?

    /** Главный поток: этап обновления изменился (процент у движка в progress), показать строку статуса. */
    fun onEngineStatus(status: String)

    /** Главный поток: обновление закончено ошибкой. retryNow: можно сразу нажать «Обновить» (и оно повторится само при выходе на экран). */
    fun onEngineFailed(message: String, retryNow: Boolean)

    /** Поток моста: страница с данными прочитана (после листания прошлых месяцев). */
    fun onMainPage(html: String)

    /** Поток моста: HTML одного прошлого месяца календаря. */
    fun onMonthPage(html: String)
}

/**
 * Движок портала: скрытый WebView, скрипт входа (assets/portal_bot.js), мост AndroidBridge, сторож зависания, сброс сеанса,
 * быстрый путь повторного обновления и загрузка «Detalii lecție» с уже открытой страницы. Вынесен из MainActivity:
 * Activity больше не знает ни про WebView-клиентов, ни про JavaScript, а только говорит start() и слушает PortalEngineHost.
 *
 * Все публичные методы вызываются из главного потока.
 */
class PortalWebEngine(private val webView: WebView, private val host: PortalEngineHost) {

    private val tag = "AGENDA_DEBUG"
    private val handler = Handler(Looper.getMainLooper())

    /** null: обновление не идёт. */
    var progress: RefreshProgress? = null
        private set

    // Сторож обновления (RefreshWatchdog). Время в elapsedRealtime: идёт и пока телефон спит, и не зависит от перевода часов
    private var refreshStartedAt = 0L
    private var lastSignalAt = 0L
    private val watchdogTick = object : Runnable {
        override fun run() {
            checkWatchdog()
            if (progress != null) handler.postDelayed(this, RefreshWatchdog.CHECK_INTERVAL_MS)
        }
    }

    // Сколько прошлых месяцев листает скрипт в ЭТОМ обновлении (RefreshHistory) и сколько раз уже сбрасывали сеанс
    private var refreshSteps = 0
    private var sessionResets = 0

    // Быстрый путь (SessionFastPath): последняя страница, на которой данные были прочитаны. Только в памяти: в адресе номер сеанса
    private var lastGoodUrl: String? = null
    private var lastGoodAt = 0L
    private var fastPathActive = false

    // «Detalii lecție»: запросы к странице портала. Ответ приходит через AndroidBridge по номеру запроса.
    private var detailsToken = 0
    private val detailsCallbacks = HashMap<Int, (String?, String?) -> Unit>()

    private val botScript: String by lazy {
        try {
            webView.context.assets.open(BOT_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            Log.e(tag, "Не прочитался $BOT_ASSET: ${e.message}")
            ""
        }
    }

    init {
        setupWebView()
    }

    // ---------- управление обновлением ----------

    /**
     * Начать обновление: открыть портал и запустить скрипт. steps: сколько прошлых месяцев листать (RefreshHistory).
     * Если прошлое чтение было недавно, сначала пробуем открыть ту же страницу сеанса: без выбора роли и входа.
     */
    fun start(steps: Int) {
        beginTracking(steps)
        loadPortal()
    }

    /**
     * Начать отсчёт обновления, не открывая WebView: прогресс, строка статуса и сторож. Так работает быстрый HTTP-путь
     * (PortalRefresher), пользуясь общей полоской. Закончить его надо через finishTracking() или fail().
     */
    fun beginTracking(steps: Int) {
        refreshSteps = steps
        sessionResets = 0
        progress = RefreshProgress.advance(null, RefreshStage.OPENING)
        host.onEngineStatus(RefreshStatusText.LOADING)
        startWatchdog()
    }

    /** HTTP-путь не сработал: то же обновление продолжается через WebView, полоска не откатывается назад, сторож начинает отсчёт заново. */
    fun startFallback(steps: Int) {
        refreshSteps = steps
        sessionResets = 0
        if (progress == null) progress = RefreshProgress.advance(null, RefreshStage.OPENING)
        host.onEngineStatus(RefreshStatusText.LOADING)
        startWatchdog()
        loadPortal()
    }

    /** Обновление закончено, WebView не участвовал: убрать процент и сторожа. */
    fun finishTracking() {
        handler.removeCallbacks(watchdogTick)
        progress = null
    }

    private fun loadPortal() {
        // После сна или фона WebView мог оставить зависший запрос и замершие таймеры: сбрасываем и будим его
        webView.stopLoading()
        webView.onResume()
        webView.resumeTimers()

        val fastUrl = SessionFastPath.urlToTry(lastGoodUrl, lastGoodAt, SystemClock.elapsedRealtime())
        fastPathActive = fastUrl != null
        Log.d(tag, "Переход на ${if (fastUrl != null) "страницу прошлого сеанса (быстрый путь)" else "стартовую страницу"}, прошлых месяцев листать: $refreshSteps")
        webView.loadUrl(fastUrl ?: PORTAL_ROOT)
    }

    /** Данные прочитаны или обновление закончено без ошибки: убрать процент. sessionOk: сеанс жив, запомнить страницу для быстрого пути. */
    fun finish(sessionOk: Boolean) {
        handler.removeCallbacks(watchdogTick)
        progress = null
        if (sessionOk) rememberSession() else forgetSession()
    }

    /** Закончить обновление ошибкой: убрать полоску и остановить страницу (about:blank гасит скрипт, чтобы он не отозвался позже). */
    fun fail(message: String, retryNow: Boolean = false) {
        handler.removeCallbacks(watchdogTick)
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
        } catch (e: Exception) {
            Log.e(tag, "Не удалось остановить страницу: ${e.message}")
        }
        progress = null
        forgetSession()
        host.onEngineFailed(message, retryNow)
    }

    /** Приложение вышло на экран: будим скрытый WebView (в фоне его таймеры замирают), зависшее обновление закрываем сразу. */
    fun onHostStart() {
        webView.onResume()
        webView.resumeTimers()
        if (progress != null) checkWatchdog()
    }

    /** Приложение закрывается: ничего из очереди не должно сработать позже. */
    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        detailsCallbacks.clear()
    }

    /** Смена аккаунта: сеанс портала, данные страниц и кэш WebView стираются. */
    fun wipeSession() {
        forgetSession()
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        webView.clearCache(true)
        webView.clearHistory()
    }

    /** Подвинуть полоску на этап stage (из главного потока). Прогресс только растёт. */
    fun advance(stage: RefreshStage, sub: Int = 0) {
        val current = progress ?: return
        lastSignalAt = SystemClock.elapsedRealtime() // любой сигнал страницы: она жива
        progress = RefreshProgress.advance(current, stage, sub)
        host.onEngineStatus(RefreshStatusText.LOADING)
    }

    private fun rememberSession() {
        val url = webView.url
        if (SessionFastPath.isSafeUrl(url)) {
            lastGoodUrl = url
            lastGoodAt = SystemClock.elapsedRealtime()
        } else {
            forgetSession()
        }
    }

    private fun forgetSession() {
        lastGoodUrl = null
        lastGoodAt = 0L
        fastPathActive = false
    }

    // ---------- сторож: обновление не должно висеть на одном проценте ----------

    private fun startWatchdog() {
        refreshStartedAt = SystemClock.elapsedRealtime()
        lastSignalAt = refreshStartedAt
        handler.removeCallbacks(watchdogTick)
        handler.postDelayed(watchdogTick, RefreshWatchdog.CHECK_INTERVAL_MS)
    }

    private fun checkWatchdog() {
        if (progress == null) {
            handler.removeCallbacks(watchdogTick)
            return
        }
        val verdict = RefreshWatchdog.verdict(refreshStartedAt, lastSignalAt, SystemClock.elapsedRealtime())
        if (verdict == WatchdogVerdict.OK) return
        Log.w(tag, "Обновление зависло: $verdict")
        // retryNow: после зависания можно сразу нажать «Обновить», а при следующем выходе на экран оно повторится само
        fail(RefreshWatchdog.message(verdict, host.lastSuccessText()), retryNow = true)
    }

    private fun suffixLast(): String = host.lastSuccessText()?.let { ". Показаны данные от $it" }.orEmpty()

    // ---------- WebView ----------

    private fun setupWebView() {
        val ws = webView.settings
        ws.javaScriptEnabled = true
        ws.domStorageEnabled = true
        // Скрытому WebView нужны только страницы портала по сети: доступ к файлам и чужим провайдерам содержимого закрыт
        ws.allowFileAccess = false
        ws.allowContentAccess = false
        // Картинки не нужны: приложение читает DOM и тексты (кнопки входа ищутся по alt, а он остаётся)
        ws.blockNetworkImage = true
        webView.addJavascriptInterface(WebAppInterface(), "AndroidBridge")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                Log.d(tag, "JS: ${consoleMessage?.message()}")
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            // Не пускаем во встроенный браузер YouTube, иконки и счётчики (см. HostPolicy)
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url ?: return null
                val reqHost = url.host ?: return null
                if (request.isForMainFrame) return null // саму страницу не режем никогда
                // Чужие адреса (YouTube, счётчики) и тяжёлое (картинки, шрифты, видео): страницам портала это не нужно
                if (HostPolicy.shouldBlock(reqHost, url.path)) {
                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            // Сертификат портала не подошёл: никогда не продолжаем (handler.proceed() здесь не вызывается нигде).
            // Если сломалась сама страница портала, обновление закрываем с понятным статусом, а не оставляем на проценте.
            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                handler?.cancel()
                val errHost = try { Uri.parse(error?.url.orEmpty()).host } catch (e: Exception) { null }
                Log.w(tag, "SSL-ошибка (${error?.primaryError}) для $errHost: соединение отклонено")
                if (HostPolicy.isPortalHost(errHost) && progress != null) {
                    fail("Не удалось установить защищённое соединение с порталом. Проверь сеть и дату на телефоне")
                }
            }

            // Нет сети или портал недоступен: без этого полоска зависла бы на «Обновление…» навсегда.
            // Реагируем только на ошибки соединения главной страницы (отмена прежней загрузки ошибкой не считается).
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
                // В Kotlin константы Java-родителя доступны только через имя класса: WebViewClient.ERROR_*
                val connectionErrors = listOf(
                    WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT,
                    WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_IO, WebViewClient.ERROR_FAILED_SSL_HANDSHAKE
                )
                val code = error?.errorCode
                if (request?.isForMainFrame == true && code != null && code in connectionErrors) {
                    fail("Не удалось открыть портал. Проверь интернет${suffixLast()}")
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // В лог только хозяин страницы: в полном адресе номер сеанса
                val pageHost = try { Uri.parse(url.orEmpty()).host } catch (e: Exception) { null }
                Log.d(tag, "Страница загружена, хост: $pageHost")

                if (progress == null || !HostPolicy.isPortalHost(pageHost)) return
                advance(RefreshStage.PAGE_LOADED)
                if (botScript.isEmpty()) {
                    fail("Не найден скрипт входа ($BOT_ASSET). Переустанови приложение")
                    return
                }
                // Логин и пароль сюда НЕ попадают: когда на странице найдётся форма входа, скрипт попросит их у приложения
                // (onLoginFormFound), и они уйдут одним вызовом прямо в форму. Параметры уходят JSON-объектом:
                // JSONObject сам экранирует кавычки и спецсимволы, в текст скрипта они не подставляются.
                val params = JSONObject()
                    .put("role", host.accountType.portalAlt)      // какую кнопку нажимать на стартовой странице: «Părinte» или «Elev»
                    .put("child", host.targetChildId())           // какого ребёнка открыть (id из меню портала); пусто = как откроет портал
                    .put("steps", refreshSteps)                   // сколько прошлых месяцев листать (0: только текущий)
                    .put("fast", fastPathActive)                  // страница сеанса из быстрого пути: «пустую» страницу признаём раньше
                    .toString()
                webView.evaluateJavascript("window.__WYG_PARAMS = $params;\n$botScript", null)
            }
        }
    }

    /** Форма входа найдена: отдаём ей логин и пароль, прочитанные из CredentialStore прямо сейчас. */
    private fun fillLoginForm() {
        if (progress == null) return
        val pageHost = try { Uri.parse(webView.url.orEmpty()).host } catch (e: Exception) { null }
        if (!HostPolicy.isPortalHost(pageHost)) {
            Log.w(tag, "Форма входа не на странице портала ($pageHost): данные не отдаём")
            return
        }
        val creds = host.loadCredentials()
        if (creds == null) {
            fail("Логин и пароль не найдены. Войди заново в разделе «Аккаунт»")
            return
        }
        webView.evaluateJavascript(
            "if (window._wygFillLogin) { window._wygFillLogin(${JSONObject.quote(creds.first)}, ${JSONObject.quote(creds.second)}); }",
            null
        )
    }

    /** Портал показал страницу без формы входа и таблицы. */
    private fun handleNoLoginForm(sample: String) {
        if (progress == null) return

        // Быстрый путь открыл страницу, где нет ни входа, ни данных: сеанс не пережил паузу. Идём обычным полным входом.
        if (fastPathActive) {
            Log.d(tag, "Быстрый путь не сработал (сеанс не жив), полный вход со стартовой страницы")
            forgetSession()
            lastSignalAt = SystemClock.elapsedRealtime()
            webView.loadUrl(PORTAL_ROOT)
            return
        }

        // Если там «сеанс завершён», стираем куки и открываем вход заново
        if (!SessionExpiry.looksExpired(sample)) {
            // Не «сеанс завершён» по нашим словам. Начало текста пишем в лог: если портал говорит иначе, видно, какие слова добавить
            Log.d(tag, "Страница без формы входа и таблицы, начало текста: ${sample.replace(Regex("\\s+"), " ").take(120)}")
            return
        }
        if (!SessionExpiry.shouldReset(sample, sessionResets)) {
            fail("Сеанс портала не восстановился. Нажми «Обновить» ещё раз", retryNow = true)
            return
        }
        sessionResets++
        Log.w(tag, "Сеанс портала истёк: стираем куки и открываем вход заново")
        progress = RefreshProgress.advance(null, RefreshStage.OPENING)
        lastSignalAt = SystemClock.elapsedRealtime()
        host.onEngineStatus(RefreshStatusText.LOADING)
        CookieManager.getInstance().removeAllCookies {
            handler.post {
                CookieManager.getInstance().flush()
                if (progress != null) webView.loadUrl(PORTAL_ROOT)
            }
        }
    }

    // ---------- мост JavaScript ----------

    @Keep // JavaScript страницы портала вызывает методы по имени: R8 не должен их ни убрать, ни переименовать
    inner class WebAppInterface {

        @JavascriptInterface
        fun onProgress(stage: String, sub: Int) {
            val parsed = RefreshStage.fromName(stage) ?: return
            handler.post { advance(parsed, sub) }
        }

        /** Ответ страницы на запрос «Detalii lecție» (см. callPortal): месяц календаря и HTML либо текст окна урока. */
        @JavascriptInterface
        fun onDetailsReply(token: Int, month: String, payload: String) {
            handler.post { detailsCallbacks.remove(token)?.invoke(month, payload) }
        }

        @JavascriptInterface
        fun onDetailsFail(token: Int) {
            handler.post { detailsCallbacks.remove(token)?.invoke(null, null) }
        }

        /**
         * На странице найдена форма входа: именно сейчас, и только на странице портала, достаём логин и пароль из
         * CredentialStore и отдаём их форме одним вызовом. Раньше пароль лежал в поле Activity и попадал в каждый запуск скрипта.
         */
        @JavascriptInterface
        fun onLoginFormFound() {
            handler.post { fillLoginForm() }
        }

        /** Страница не показала ни формы входа, ни кнопок, ни таблицы; sample = начало её текста (решает SessionExpiry). */
        @JavascriptInterface
        fun onNoLoginForm(sample: String) {
            handler.post { handleNoLoginForm(sample) }
        }

        @JavascriptInterface
        fun onTimeout() {
            handler.post {
                fail(
                    "Не удалось войти (${host.accountType.label.lowercase()}). Проверь логин, пароль и тип входа. " +
                        "Сменить их можно в разделе «Аккаунт»${suffixLast()}"
                )
            }
        }

        /** Прошлый месяц календаря (скрипт листает «назад» до начала семестра). */
        @JavascriptInterface
        fun processMonth(html: String) {
            host.onMonthPage(html)
        }

        /** Основная страница: оценки, ДЗ, досье, пропуски. */
        @JavascriptInterface
        fun processHTML(html: String) {
            host.onMainPage(html)
        }
    }

    // ---------- «Detalii lecție»: доступ к уже открытой странице портала ----------

    /**
     * Выполняет скрипт на странице портала и ждёт ответа (onDetailsReply или onDetailsFail). Если ответа нет
     * за DETAILS_TIMEOUT_MS (страница сменилась, сеанс истёк), колбэк получает null: загрузчик не зависает.
     */
    private fun callPortal(script: String, onDone: (String?, String?) -> Unit) {
        val token = ++detailsToken
        detailsCallbacks[token] = onDone
        handler.postDelayed({ detailsCallbacks.remove(token)?.invoke(null, null) }, DETAILS_TIMEOUT_MS)
        webView.evaluateJavascript(script.replace("%TOKEN%", token.toString()), null)
    }

    /** Загрузка деталей урока и пролистывание календаря на уже открытой странице (см. LessonDetailsLoader). */
    val pageAccess: PortalPageAccess = object : PortalPageAccess {
        override fun snapshot(onDone: (CalendarSnapshot?) -> Unit) {
            callPortal(DETAILS_JS_COMMON + """
                (function(token) {
                    try {
                        var c = document.getElementById('orar_calendar_calendar');
                        if (!c) { AndroidBridge.onDetailsFail(token); return; }
                        AndroidBridge.onDetailsReply(token, monthKey(), c.outerHTML);
                    } catch (e) { AndroidBridge.onDetailsFail(token); }
                })(%TOKEN%);
            """.trimIndent()) { month, html -> onDone(if (html == null) null else CalendarSnapshot(month.orEmpty(), html)) }
        }

        override fun turnMonth(forward: Boolean, onDone: (CalendarSnapshot?) -> Unit) {
            callPortal(DETAILS_JS_COMMON + """
                (function(token, forward) {
                    try {
                        var key = monthKey();
                        var b = document.querySelector(forward ? '.fc-next-button' : '.fc-prev-button');
                        if (!b || !key) { AndroidBridge.onDetailsFail(token); return; }
                        b.click();
                        var waited = 0, stable = 0, last = -1;
                        var t = setInterval(function() {
                            waited++;
                            var k = monthKey();
                            var n = document.querySelectorAll('.lesson-card').length;
                            if (k !== key) { stable = (n === last) ? stable + 1 : 0; last = n; }
                            var settled = (k !== key) && ((n > 0 && stable >= 2) || stable >= 4);
                            if (settled || waited >= 16) {
                                clearInterval(t);
                                var c = document.getElementById('orar_calendar_calendar');
                                if (k === key || !c) { AndroidBridge.onDetailsFail(token); return; }
                                AndroidBridge.onDetailsReply(token, k, c.outerHTML);
                            }
                        }, 500);
                    } catch (e) { AndroidBridge.onDetailsFail(token); }
                })(%TOKEN%, ${forward});
            """.trimIndent()) { month, html -> onDone(if (html == null) null else CalendarSnapshot(month.orEmpty(), html)) }
        }

        override fun fetchPage(path: String, onDone: (String?) -> Unit) {
            // Путь проверяем ещё раз тут: в скрипт попадает только адрес внутри нашего портала
            val safe = LessonLinks.safePath(path)
            if (safe == null) { onDone(null); return }
            callPortal(DETAILS_JS_COMMON + """
                (function(token, path) {
                    try {
                        if (location.origin !== '${LessonLinks.HOST}') { AndroidBridge.onDetailsFail(token); return; }
                        fetch(location.origin + path, { credentials: 'include' })
                            .then(function(r) { if (!r.ok) { throw new Error('http ' + r.status); } return r.text(); })
                            .then(function(text) { AndroidBridge.onDetailsReply(token, '', text); })
                            .catch(function(e) { AndroidBridge.onDetailsFail(token); });
                    } catch (e) { AndroidBridge.onDetailsFail(token); }
                })(%TOKEN%, ${JSONObject.quote(safe)});
            """.trimIndent()) { _, text -> onDone(text) }
        }
    }

    private companion object {
        const val BOT_ASSET = "portal_bot.js"
        const val PORTAL_ROOT = "https://agenda.sime.md/"
        const val DETAILS_TIMEOUT_MS = 15_000L

        /** Общая часть скриптов «Detalii lecție»: какой месяц сейчас показан в календаре (сетка или список «Agenda»). */
        const val DETAILS_JS_COMMON = """
function monthKey() {
    var c = document.querySelector('.fc-daygrid-day:not(.fc-day-other)');
    var d = c ? c.getAttribute('data-date') : '';
    if (!d) { var r = document.querySelector('tr.fc-list-day'); d = r ? r.getAttribute('data-date') : ''; }
    return d ? d.substring(0, 7) : '';
}
"""
    }
}
