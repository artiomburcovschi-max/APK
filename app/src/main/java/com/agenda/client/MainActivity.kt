package com.agenda.client

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.util.Log
import android.view.View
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
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.annotation.Keep
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import okhttp3.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Хозяин приложения: нижняя панель + «движок» (скрытый WebView, вход на портал, история оценок).
 * Экраны это фрагменты, которые меняются в области content. Список экранов и правила навигации в Navigation.kt.
 * Новый экран = значение в Section + фрагмент + одна строка в fragmentFor(): `when` над Section не соберётся,
 * пока экран не добавлен.
 */
class MainActivity : AppCompatActivity(), AppHost {

    private lateinit var bottomNav: BottomNavigationView
    private lateinit var toolbar: MaterialToolbar
    private lateinit var webView: WebView
    private lateinit var repo: GradesRepository
    private lateinit var cache: SnapshotCache
    private lateinit var extrasStore: PortalExtrasStore
    private lateinit var detailsStore: LessonDetailsStore
    private lateinit var updater: UpdateChecker
    private lateinit var installer: UpdateInstaller
    private lateinit var store: CredentialStore
    private lateinit var childStore: ChildStore

    // Пароль в полях Activity не живёт: его читает CredentialStore только в момент, когда на странице найдена форма входа
    private var accountTypeValue: AccountType = AccountType.PARENT

    private val client = OkHttpClient()
    private val TAG = "AGENDA_DEBUG"

    // Состояние для экрана «Оценки». Живёт в Activity, поэтому переживает смену разделов.
    private var gradesState: List<SubjectGrades> = emptyList()
    private var statusState: String = ""
    private var extrasState: PortalExtras = PortalExtras()  // уроки, ДЗ, учителя, пропуски
    private var progressState: RefreshProgress? = null   // null = обновление не идёт
    private var progressHiddenState = false

    // Сторож обновления (RefreshWatchdog). Время в elapsedRealtime: идёт и пока телефон спит, и не зависит от перевода часов
    private val watchdogHandler = Handler(Looper.getMainLooper())
    private var refreshStartedAt = 0L
    private var lastSignalAt = 0L
    private val watchdogTick = object : Runnable {
        override fun run() {
            checkWatchdog()
            if (progressState != null) watchdogHandler.postDelayed(this, RefreshWatchdog.CHECK_INTERVAL_MS)
        }
    }

    // Сколько прошлых месяцев листает скрипт в ЭТОМ обновлении (RefreshHistory) и сколько раз уже сбрасывали сеанс
    private var refreshSteps = 0
    private var sessionResets = 0
    private var stateListener: (() -> Unit)? = null

    // «Detalii lecție»: запросы к странице портала в скрытом WebView. Ответ приходит через AndroidBridge по номеру запроса.
    private val detailsHandler = Handler(Looper.getMainLooper())
    private var detailsToken = 0
    private val detailsCallbacks = HashMap<Int, (String?, String?) -> Unit>()
    private val detailsLoader by lazy { LessonDetailsLoader(pageAccess, storage = detailsStore) }

    // Что изменилось в пропусках при последнем разборе страницы: нужно для уведомления после записи оценок
    private var pendingAbsenceChange: AbsenceChange? = null

    // Какой экран сейчас открыт (его запоминает метка фрагмента, поэтому поворот экрана ничего не теряет)
    private var currentSection = NavLogic.START

    // true, пока мы сами переставляем отметку на нижней панели: иначе это выглядело бы как нажатие пользователя
    private var syncingNav = false

    // ---- AppHost ----
    override val grades: List<SubjectGrades> get() = gradesState
    override val status: String get() = statusState
    override val username: String get() = store.loadUsername().orEmpty()
    override val accountType: AccountType get() = accountTypeValue
    override val extras: PortalExtras get() = extrasState

    override fun recentGrades(): List<FeedItem> = repo.recentFeed()

    override val updateStatus: UpdateStatus get() = updater.status()

    override fun checkForUpdates(onResult: (UpdateCheckResult) -> Unit) {
        updater.checkNow { result ->
            runOnUiThread {
                // Человек сам попросил проверить: отложенное «не сейчас» больше не действует
                if (result is UpdateCheckResult.Available) updater.clearDismissed()
                showUpdateBanner()
                onResult(result)
            }
        }
    }

    // Скачиваем внутри приложения, сверяем SHA-256 и только потом открываем установку (см. UpdateInstaller)
    override fun openUpdate(info: UpdateInfo) = installer.start(info)

    override fun onDestroy() {
        if (::installer.isInitialized) installer.cancel() // окно скачивания не должно пережить Activity
        super.onDestroy()
    }

    override fun loadLessonDetails(lesson: Lesson, onResult: (DetailsResult) -> Unit) {
        // Пока идёт обновление, WebView занят входом и листанием месяцев: на портал не ходим, но сохранённое покажем
        detailsLoader.load(lesson, portalReady = progressState == null, onResult = onResult)
    }

    override fun cachedLessonDetails(lesson: Lesson): CachedDetails? = detailsLoader.cached(lesson)

    override fun openSection(section: Section) {
        if (section.isRoot) showRoot(section) else showSub(section)
    }

    override val progress: RefreshProgress? get() = progressState
    override val progressHidden: Boolean get() = progressHiddenState

    override fun hideProgress() {
        progressHiddenState = true
        publishState()
    }

    override fun setStateListener(listener: (() -> Unit)?) {
        stateListener = listener
    }

    override fun requestRefresh() {
        val wait = RefreshPolicy.manualWaitMs(cache.lastAttemptAt, System.currentTimeMillis())
        if (wait > 0) {
            Toast.makeText(
                this,
                "Данные свежие. Обновить можно через ${(wait + 999) / 1000} с",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            startRefresh()
        }
    }

    override fun requestFullRefresh() {
        if (progressState != null) {
            Toast.makeText(this, "Обновление уже идёт", Toast.LENGTH_SHORT).show()
            return
        }
        val wait = RefreshPolicy.manualWaitMs(cache.lastAttemptAt, System.currentTimeMillis())
        if (wait > 0) {
            Toast.makeText(this, "Данные свежие. Обновить можно через ${(wait + 999) / 1000} с", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Полное обновление: загружаю всю историю семестра", Toast.LENGTH_SHORT).show()
        startRefresh(forceFull = true)
    }

    override fun confirmLogout() {
        // Выход необратим (стирает историю), поэтому спрашиваем
        AlertDialog.Builder(this)
            .setTitle("Сменить аккаунт?")
            .setMessage("С этого телефона будут стёрты логин, пароль и вся сохранённая история оценок.")
            .setPositiveButton("Сменить") { _, _ -> performLogout() }
            .setNegativeButton("Отмена", null)
            .show()
    }

    // ---- жизненный цикл ----
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Логин и пароль берём из защищённого хранилища, а не из Intent
        store = CredentialStore(this)
        if (!store.hasCredentials()) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        // Данные каждого ребёнка лежат в своих файлах: открываем хранилища выбранного ребёнка
        childStore = ChildStore(this)
        val profile = childStore.profileKey()
        repo = GradesRepository(this, profile)
        cache = SnapshotCache(this, profile)
        extrasStore = PortalExtrasStore(this, profile)
        detailsStore = LessonDetailsStore(this, profile) // загруженные «Detalii lecție» этого ребёнка, работают без сети
        extrasState = extrasStore.load()
        updater = UpdateChecker(this, client)
        installer = UpdateInstaller(this, client)
        accountTypeValue = store.loadType()

        setContentView(R.layout.activity_main)
        bottomNav = findViewById(R.id.bottomNav)
        toolbar = findViewById(R.id.toolbar)
        webView = findViewById(R.id.webView)

        setupWindowInsets()
        setupWebView()
        setupNavigation(savedInstanceState)
        setupChildTabs()

        // Сначала показываем сохранённое: экран не пустой, портал пока не трогаем
        val cached = cache.load()
        if (cached.isNotEmpty()) {
            gradesState = cached
            statusState = "Данные от ${formatTime(cache.lastSuccessAt)}"
        } else {
            statusState = "Нажми «Обновить», чтобы загрузить оценки"
        }

        // Автообновление оценок решается в onStart(): оно срабатывает и при запуске, и при возврате в приложение

        // «Что нового» после обновления приложения: один раз на версию, не при повороте экрана
        if (savedInstanceState == null) window.decorView.post { maybeShowWhatsNew() }
    }

    /**
     * Окно «Что нового» при первом запуске новой версии (versionCode больше сохранённого last_seen_version_code).
     * Список берётся из notes сохранённого latest.json, если он про установленную версию (см. WhatsNewPolicy).
     * Версию запоминаем до показа: сбой или закрытие окна не должны показывать его снова.
     */
    private fun maybeShowWhatsNew() {
        try {
            if (isFinishing || isDestroyed) return
            val info = packageManager.getPackageInfo(packageName, 0)
            val current = PackageInfoCompat.getLongVersionCode(info).toInt()
            val prefs = getSharedPreferences("app_state", MODE_PRIVATE)
            val lastSeen = prefs.getInt("last_seen_version_code", 0)
            val items = WhatsNewPolicy.itemsFor(current, updater.storedInfo())
            val installedAsUpdate = info.firstInstallTime != info.lastUpdateTime
            val show = WhatsNewPolicy.shouldShow(current, lastSeen, installedAsUpdate, items)
            prefs.edit().putInt("last_seen_version_code", WhatsNewPolicy.nextSeen(current, lastSeen)).apply()
            if (!show) return
            WhatsNewDialog.show(this, info.versionName, items) // прокручивается, текст не обрезается
        } catch (e: Exception) {
            Log.e(TAG, "Окно «Что нового» не показано: ${e.message}")
        }
    }

    override fun onStart() {
        super.onStart()
        // Баннер "доступна новая версия" обновляем при КАЖДОМ выходе приложения на экран, а не только при создании
        // Activity: процесс может жить днями в списке недавних, и onCreate за это время не вызывается ни разу
        // (из-за этого свежая версия не появлялась, а после переустановки появлялась).
        if (!::webView.isInitialized) return // onCreate мог завершиться раньше (нет логина)

        // Вернулись из фона: будим скрытый WebView (в фоне его таймеры замирают), а зависшее за это время обновление
        // закрываем сразу, не дожидаясь очередной проверки сторожа
        webView.onResume()
        webView.resumeTimers()
        if (progressState != null) checkWatchdog()

        // Автообновление оценок при КАЖДОМ выходе на экран, не только при создании: приложение может днями
        // жить в списке недавних, и тогда оценки так и оставались бы вчерашними. Частоту ограничивает
        // RefreshPolicy (не чаще раза в 30 минут), а идущее обновление повторно не запускаем.
        if (progressState == null &&
            RefreshPolicy.shouldAutoRefresh(cache.lastAttemptAt, System.currentTimeMillis())
        ) {
            startRefresh()
        }

        showUpdateBanner()
        updater.refreshIfDue { runOnUiThread { showUpdateBanner() } }
    }

    // ---- вкладки детей ----
    /** Вкладки видны, только если в аккаунте два ребёнка и больше. Нажатие открывает данные другого ребёнка. */
    private fun setupChildTabs() {
        val scroll = findViewById<View>(R.id.childTabsScroll)
        val row = findViewById<LinearLayout>(R.id.childTabs)
        val kids = childStore.children()
        row.removeAllViews()
        if (kids.size < 2) {
            scroll.visibility = View.GONE
            return
        }
        scroll.visibility = View.VISIBLE
        val active = childStore.targetId()
        val dp = resources.displayMetrics.density
        val ink = ContextCompat.getColor(this, R.color.wyg_text_primary)
        val paper = ContextCompat.getColor(this, R.color.wyg_surface)
        for (kid in kids) {
            val selected = kid.id == active
            val tab = TextView(this)
            tab.text = shortChildName(kid.name)
            tab.textSize = 14f
            tab.setTypeface(tab.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
            tab.setTextColor(if (selected) paper else ink)
            tab.setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
            val bg = GradientDrawable()
            bg.cornerRadius = 20 * dp
            bg.setColor(if (selected) ink else paper)
            bg.setStroke((1 * dp).toInt(), ink)
            tab.background = bg
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.marginEnd = (8 * dp).toInt()
            tab.layoutParams = lp
            tab.setOnClickListener {
                if (kid.id != active) {
                    childStore.activeId = kid.id
                    recreate() // заново откроет экран с данными этого ребёнка и обновит их с портала
                }
            }
            row.addView(tab)
        }
    }

    /** "POPESCU ION" в портале это "ФАМИЛИЯ ИМЯ": показываем "Ion P." */
    private fun shortChildName(full: String): String {
        fun cap(w: String) = w.lowercase().replaceFirstChar { it.uppercase() }
        val parts = full.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> "?"
            parts.size == 1 -> cap(parts[0])
            else -> parts.drop(1).joinToString(" ") { cap(it) } + " " + parts[0].first().uppercase() + "."
        }
    }

    // ---- оболочка: нижняя панель, отступы, кнопка «назад» ----
    private fun setupWindowInsets() {
        // С targetSdk 35+ приложение рисуется под системными панелями. Сдвигаем содержимое на их высоту.
        val content = findViewById<View>(R.id.contentRoot)
        ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets // не «съедаем»: отступы нужны и остальным окнам приложения
        }
        // Значки в статус-баре и панели навигации: тёмные на светлой теме, светлые на тёмной
        SystemBars.matchTheme(this)
    }

    private fun setupNavigation(savedInstanceState: Bundle?) {
        // Значок аккаунта в углу: цвет задаём здесь, чтобы он читался и на светлой, и на тёмной теме
        toolbar.inflateMenu(R.menu.toolbar_menu)
        toolbar.menu.findItem(R.id.action_account)?.icon?.let {
            DrawableCompat.setTint(it.mutate(), ContextCompat.getColor(this, R.color.wyg_text_primary))
        }
        toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_account) {
                openSection(Section.ACCOUNT)
                true
            } else {
                false
            }
        }
        // Стрелка «назад» видна только в подразделах и ведёт туда же, куда кнопка «назад» телефона
        toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }

        bottomNav.setOnItemSelectedListener { item ->
            if (!syncingNav) tabForItem(item.itemId)?.let { showRoot(NavLogic.rootFor(it)) }
            true
        }
        // Повторное нажатие на вкладку возвращает на её корневой экран (например, из «Настроек» к списку «Ещё»)
        bottomNav.setOnItemReselectedListener { item ->
            if (!syncingNav) tabForItem(item.itemId)?.let { showRoot(NavLogic.rootFor(it)) }
        }
        supportFragmentManager.addOnBackStackChangedListener { syncChrome() }

        if (savedInstanceState == null) {
            // Виджет и уведомление кладут в Intent, какой раздел открыть (раньше это значение никто не читал,
            // и нажатие вело на «Оценки»)
            val start = NavLogic.fromOpenExtra(intent?.getStringExtra(LessonWidget.EXTRA_OPEN)) ?: NavLogic.START
            showRoot(start)
        } else {
            // Поворот экрана: FragmentManager сам вернул фрагменты, нам остаётся поправить заголовок и нижнюю панель
            syncChrome()
        }

        // «Назад»: сначала закрыть подраздел (вернёт туда, откуда его открыли), потом на «Главную», и только потом выйти
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (supportFragmentManager.backStackEntryCount > 0) {
                    supportFragmentManager.popBackStack()
                    return
                }
                val target = NavLogic.backTarget(currentSection)
                if (target == null) finish() else showRoot(target)
            }
        })
    }

    private fun fragmentFor(section: Section): Fragment = when (section) {
        Section.HOME -> HomeFragment()
        Section.GRADES -> GradesFragment()
        Section.ANALYTICS -> AnalyticsFragment()
        Section.SCHEDULE -> ScheduleFragment()
        Section.MORE -> MoreFragment()
        Section.RECENT -> RecentFragment()
        Section.DIARY -> DiaryFragment()
        Section.HOMEWORK -> HomeworkFragment()
        Section.ABSENCES -> AbsencesFragment()
        Section.TEACHERS -> TeachersFragment()
        Section.ACCOUNT -> AccountFragment()
        Section.SETTINGS -> SettingsFragment()
        Section.ABOUT -> AboutFragment()
    }

    private fun itemForTab(tab: Tab): Int = when (tab) {
        Tab.HOME -> R.id.nav_home
        Tab.GRADES -> R.id.nav_grades
        Tab.ANALYTICS -> R.id.nav_analytics
        Tab.SCHEDULE -> R.id.nav_schedule
        Tab.MORE -> R.id.nav_more
    }

    private fun tabForItem(itemId: Int): Tab? = Tab.values().firstOrNull { itemForTab(it) == itemId }

    /** Открыть корневой экран вкладки: подразделы закрываются, экран заменяется. Метка фрагмента = ключ раздела. */
    private fun showRoot(section: Section) {
        val fm = supportFragmentManager
        val shown = fm.findFragmentById(R.id.content)
        if (shown != null && shown.tag == section.key && fm.backStackEntryCount == 0) return

        fm.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        fm.beginTransaction()
            .replace(R.id.content, fragmentFor(section), section.key)
            .runOnCommit { syncChrome() }
            .commit()
    }

    /** Открыть подраздел поверх текущего экрана. В имени записи стека лежит ключ экрана, откуда пришли. */
    private fun showSub(section: Section) {
        val fm = supportFragmentManager
        if (fm.findFragmentById(R.id.content)?.tag == section.key) return

        // runOnCommit с addToBackStack нельзя (бросает исключение): заголовок и панель обновит слушатель стека
        // (addOnBackStackChangedListener), а post подстраховывает: выполнится уже после самой транзакции
        fm.beginTransaction()
            .replace(R.id.content, fragmentFor(section), section.key)
            .addToBackStack(currentSection.key)
            .commit()
        toolbar.post { syncChrome() }
    }

    /** Заголовок, стрелка «назад», значок аккаунта и отметка на нижней панели по тому, какой экран реально открыт. */
    private fun syncChrome() {
        val fm = supportFragmentManager
        val section = NavLogic.fromKey(fm.findFragmentById(R.id.content)?.tag) ?: return
        currentSection = section
        val depth = fm.backStackEntryCount
        val originKey = if (depth > 0) fm.getBackStackEntryAt(depth - 1).name else null

        toolbar.title = section.title
        toolbar.navigationIcon = if (section.isRoot) null else ContextCompat.getDrawable(this, R.drawable.ic_arrow_back)
        toolbar.menu.findItem(R.id.action_account)?.isVisible = section != Section.ACCOUNT

        val itemId = itemForTab(NavLogic.highlightedTab(section, originKey))
        if (bottomNav.selectedItemId != itemId) {
            syncingNav = true
            bottomNav.selectedItemId = itemId
            syncingNav = false
        }
    }

    private fun publishState() {
        stateListener?.invoke()
    }

    // ---- движок: WebView и вход на портал (логика из v9 без изменений) ----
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
                Log.d(TAG, "JS: ${consoleMessage?.message()}")
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            // Не пускаем во встроенный браузер YouTube, иконки и счётчики (см. HostPolicy)
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url ?: return null
                val host = url.host ?: return null
                if (request?.isForMainFrame == true) return null // саму страницу не режем никогда
                // Чужие адреса (YouTube, счётчики) и тяжёлое (картинки, шрифты, видео): страницам портала это не нужно
                if (HostPolicy.shouldBlock(host, url.path)) {
                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            // Сертификат портала не подошёл: никогда не продолжаем (handler.proceed() здесь не вызывается нигде).
            // Если сломалась сама страница портала, обновление закрываем с понятным статусом, а не оставляем на проценте.
            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                handler?.cancel()
                val host = try { Uri.parse(error?.url.orEmpty()).host } catch (e: Exception) { null }
                Log.w(TAG, "SSL-ошибка (${error?.primaryError}) для $host: соединение отклонено")
                if (HostPolicy.isPortalHost(host) && progressState != null) {
                    failRefresh("Не удалось установить защищённое соединение с порталом. Проверь сеть и дату на телефоне")
                }
            }

            // Нет сети или портал недоступен: без этого полоска зависла бы на «Загрузка…» навсегда.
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
                    val last = cache.lastSuccessAt
                    val suffix = if (last > 0) ". Показаны данные от ${formatTime(last)}" else ""
                    failRefresh("Не удалось открыть портал. Проверь интернет$suffix")
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                Log.d(TAG, "Страница загружена, URL: $url")

                if (url?.contains("agenda.sime.md") == true) {
                    advanceProgress(RefreshStage.PAGE_LOADED)
                    // Логин и пароль сюда НЕ попадают: когда на странице найдётся форма входа, скрипт попросит их у приложения
                    // (onLoginFormFound), и они уйдут одним вызовом прямо в форму.
                    // JSONObject.quote() безопасно экранирует кавычки и спецсимволы
                    // какую кнопку нажимать на стартовой странице: "Părinte" или "Elev"
                    val roleJs = JSONObject.quote(accountTypeValue.portalAlt)
                    // какого ребёнка открыть (id из меню портала); пусто = тот, кого портал откроет сам
                    val childJs = JSONObject.quote(childStore.targetId())
                    // сколько прошлых месяцев листать (0: только текущий, см. RefreshHistory)
                    val stepsJs = refreshSteps

                    val jsAutomationCode = """
                        (function() {
                            if (window._agendaBotStarted) return;
                            window._agendaBotStarted = true;
                            window._tableWait = 0;

                            // Сообщает приложению, на каком этапе вход. try/catch обязателен: сбой индикатора
                            // не должен ломать сам вход.
                            function prog(stage, sub) {
                                try { window.AndroidBridge.onProgress(stage, sub); } catch(e) {}
                            }

                            function diag() {
                                try {
                                    console.log("DIAG width=" + window.innerWidth + " ua=" + navigator.userAgent);
                                    console.log("DIAG tables=" + Array.from(document.querySelectorAll('table[id]')).map(function(t) { return t.id; }).join(','));
                                    var s1 = document.getElementById('sem1');
                                    console.log("DIAG sem1 exists=" + !!s1 + " text=" + (s1 ? s1.innerText.substring(0, 300).replace(/\s+/g, ' ') : ''));
                                    console.log("DIAG eleve=" + apex.item('P1_ELEVE_ID').getValue() + " semester=" + apex.item('P1_SEMESTER_ID').getValue());
                                    console.log("DIAG tabs=" + Array.from(document.querySelectorAll('.t-Tabs-link')).map(function(a) { return a.innerText.trim(); }).join('|'));
                                } catch(e) { console.log("DIAG error " + e); }
                            }

                            // Состояние календаря для лога: сколько карточек уроков, размер контейнера и окна.
                            function calDiag(tag) {
                                try {
                                    var c = document.getElementById('orar_calendar_calendar');
                                    console.log("CAL " + tag + ": карточек=" + document.querySelectorAll('.lesson-card').length
                                        + " событий=" + document.querySelectorAll('.fc-event').length
                                        + " дней=" + document.querySelectorAll('.fc-daygrid-day').length
                                        + " контейнер=" + (c ? c.offsetWidth + 'x' + c.offsetHeight : 'нет')
                                        + " окно=" + window.innerWidth + 'x' + window.innerHeight
                                        + " видимость=" + document.visibilityState);
                                } catch(e) { console.log("CAL diag error " + e); }
                            }

                            // Листает календарь назад до месяца начала семестра и отдаёт каждый месяц в Android (processMonth).
                            // На любой неожиданности просто заканчивает: основная страница всё равно будет отправлена.
                            function pageBack(done) {
                                var finished = false;
                                function finish() { if (!finished) { finished = true; done(); } }
                                try {
                                    var begin = (document.getElementById('P1_BEGIN_SEMESTER_DATE') || {}).value || '';
                                    var m = begin.match(/(\d{2})\.(\d{2})\.(\d{4})/);
                                    var stopKey = m ? (m[3] + '-' + m[2]) : null;
                                    var steps = 0;
                                    var pagingTicks = 0;
                                    var MAX_STEPS = $stepsJs;
                                    prog('PAGING_BACK', 0);
                                    function monthKey() {
                                        var c = document.querySelector('.fc-daygrid-day:not(.fc-day-other)');
                                        var d = c ? c.getAttribute('data-date') : '';
                                        return d ? d.substring(0, 7) : '';
                                    }
                                    function step() {
                                        var key = monthKey();
                                        var pb = document.querySelector('.fc-prev-button');
                                        if (!stopKey || !key || !pb || key <= stopKey || steps >= MAX_STEPS) { finish(); return; }
                                        steps++;
                                        pb.click();
                                        var waited = 0, stable = 0, last = -1;
                                        var t = setInterval(function() {
                                            waited++;
                                            prog('PAGING_BACK', ++pagingTicks); // полоска идёт, пока листаем, и сторож видит, что страница жива
                                            var k = monthKey();
                                            var n = document.querySelectorAll('.lesson-card').length;
                                            if (k !== key) { stable = (n === last) ? stable + 1 : 0; last = n; }
                                            var settled = (k !== key) && ((n > 0 && stable >= 2) || stable >= 4);
                                            if (settled || waited >= 16) {
                                                clearInterval(t);
                                                if (k === key) { console.log("CAL месяц не переключился"); finish(); return; }
                                                console.log("CAL месяц " + k + ": карточек=" + n);
                                                try { window.AndroidBridge.processMonth(document.getElementsByTagName('html')[0].innerHTML); } catch(e) { console.log("CAL processMonth error " + e); }
                                                step();
                                            }
                                        }, 500);
                                    }
                                    step();
                                } catch(e) {
                                    console.log("CAL pageBack error " + e);
                                    finish();
                                }
                            }

                            let attempts = 0;
                            let timer = setInterval(function() {
                                attempts++;

                                // Шаг 1: после успешного входа появляется блок с оценками
                                var evalList = document.getElementById('P1_LAST_3_EVAL_LIST');
                                if (evalList && evalList.value) {
                                    // Несколько детей в аккаунте: если открыт не тот, кого выбрали вкладкой, переходим по его ссылке из меню
                                    if (!window._childChecked) {
                                        window._childChecked = true;
                                        try {
                                            var kidLinks = document.querySelectorAll('#t_TreeNav a.a-TreeView-label');
                                            var kidCur = document.querySelector('#t_TreeNav a.a-TreeView-label.is-current');
                                            var kidId = function(a) {
                                                var mm = (a.getAttribute('href') || '').match(/user_eleve_id=([A-Za-z0-9]+)/);
                                                return mm ? mm[1] : '';
                                            };
                                            var wantKid = $childJs;
                                            var curKid = kidCur ? kidId(kidCur) : '';
                                            console.log("CHILDREN: ссылок=" + kidLinks.length + " текущий=" + curKid + " нужный=" + wantKid);
                                            if (wantKid && curKid && curKid !== wantKid) {
                                                var already = false;
                                                try { already = sessionStorage.getItem('wyg_switched') === wantKid; } catch(e) {}
                                                if (!already) {
                                                    for (var ki = 0; ki < kidLinks.length; ki++) {
                                                        if (kidId(kidLinks[ki]) === wantKid) {
                                                            try { sessionStorage.setItem('wyg_switched', wantKid); } catch(e) {}
                                                            console.log("CHILDREN: переключаемся на " + wantKid);
                                                            clearInterval(timer);
                                                            window.location.href = kidLinks[ki].href;
                                                            return;
                                                        }
                                                    }
                                                    console.log("CHILDREN: ссылка на нужного ребёнка не найдена");
                                                }
                                                window._childMismatch = true;
                                            } else {
                                                try { sessionStorage.removeItem('wyg_switched'); } catch(e) {}
                                            }
                                        } catch(e) { console.log("CHILDREN error " + e); }
                                    }
                                    var hasTable = !!document.getElementById('report_table_sem1');
                                    // Календарь «Agenda» рисуется отдельно от таблицы оценок и иногда позже неё. Ждём его до 10 секунд
                                    // (раньше было 3: дневник оставался пустым). Если не появляется, один раз «встряхиваем» его:
                                    // событие resize и пролистывание месяца вперёд-назад заставляют FullCalendar перерисоваться.
                                    var calReady = document.querySelectorAll('.lesson-card').length > 0;
                                    if (hasTable && !calReady) {
                                        window._calWait = (window._calWait || 0) + 1;
                                        if (window._calWait === 3) {
                                            calDiag('ждём');
                                            try { window.dispatchEvent(new Event('resize')); } catch(e) {}
                                        }
                                        if (window._calWait === 6) {
                                            try {
                                                var nb = document.querySelector('.fc-next-button');
                                                var pb = document.querySelector('.fc-prev-button');
                                                if (nb && pb) {
                                                    console.log("CAL встряхиваем: месяц вперёд и назад");
                                                    nb.click();
                                                    setTimeout(function() { pb.click(); }, 800);
                                                }
                                            } catch(e) { console.log("CAL nudge error " + e); }
                                        }
                                    }
                                    if ((hasTable && (calReady || window._calWait >= 10)) || window._tableWait >= 16) {
                                        if (!hasTable) diag();
                                        calDiag('итог');
                                        console.log("Передаем страницу в Android, таблица есть: " + hasTable);
                                        // Страница текущего месяца: её разбирает основной обработчик. Забираем HTML сейчас,
                                        // пока календарь стоит на текущем месяце, потом листаем назад за прошлыми месяцами.
                                        var mainHtml = document.getElementsByTagName('html')[0].innerHTML;
                                        clearInterval(timer);
                                        if (window._childMismatch) {
                                            // открыт не тот ребёнок: прошлые месяцы не листаем, Android сам решит, что с этим делать
                                            window.AndroidBridge.processHTML(mainHtml);
                                        } else {
                                            pageBack(function() {
                                                window.AndroidBridge.processHTML(mainHtml);
                                            });
                                        }
                                        return;
                                    }
                                    window._tableWait++;
                                    prog('WAITING_TABLE', window._tableWait);
                                    if (window._tableWait === 3 && !hasTable) {
                                        try {
                                            apex.region('sem1').refresh();
                                            console.log("Вызвали apex.region('sem1').refresh()");
                                        } catch(e) { console.log("refresh error: " + e); }
                                    }
                                    return;
                                }

                                // Шаг 2: ищем iframe, внутри которого реально есть форма логина
                                var loginFrame = null;
                                document.querySelectorAll('iframe').forEach(function(f) {
                                    try {
                                        if (f.contentDocument && f.contentDocument.getElementById('P101_USERNAME')) {
                                            loginFrame = f;
                                        }
                                    } catch(e) {}
                                });

                                if (loginFrame) {
                                    var d = loginFrame.contentDocument;
                                    var userField = d.getElementById('P101_USERNAME');
                                    var passField = d.getElementById('P101_PASSWORD');

                                    if (userField.value === '' && !window._loginSubmitted) {
                                        window._loginSubmitted = true;
                                        prog('LOGGING_IN', 0);
                                        console.log("Форма логина найдена, просим данные у приложения...");
                                        // Функция одноразовая: приложение вызывает её сразу с логином и паролем, после вызова
                                        // она стирается, так что данные не остаются ни в тексте скрипта, ни на странице.
                                        window._wygFillLogin = function(u, p) {
                                        window._wygFillLogin = null;
                                        userField.value = u;
                                        userField.dispatchEvent(new Event('input', { bubbles: true }));
                                        passField.value = p;
                                        passField.dispatchEvent(new Event('input', { bubbles: true }));

                                        setTimeout(function() {
                                            var btn = d.getElementById('P101_LOGIN')
                                                || d.querySelector('button.t-Button--hot, button[type=submit], input[type=submit]');

                                            if (!btn) {
                                                var all = d.querySelectorAll('button, input[type=button], a.t-Button, a[role=button]');
                                                for (var i = 0; i < all.length; i++) {
                                                    var t = (all[i].innerText || all[i].value || '').toLowerCase();
                                                    if (/autentific|intr|login|conect|sign/.test(t)) { btn = all[i]; break; }
                                                }
                                            }

                                            if (btn) {
                                                console.log("Кликаем кнопку входа: " + btn.outerHTML.substring(0, 200));
                                                btn.click();
                                            } else {
                                                console.log("Кнопка входа не найдена, дампим элементы iframe:");
                                                d.querySelectorAll('button, a.t-Button, input[type=button], input[type=submit], form').forEach(function(el) {
                                                    console.log("EL: " + el.outerHTML.substring(0, 400));
                                                });
                                                console.log("Пробуем Enter в поле пароля");
                                                ['keydown', 'keypress', 'keyup'].forEach(function(type) {
                                                    passField.dispatchEvent(new KeyboardEvent(type, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                                                });
                                            }
                                        }, 500);
                                        };
                                        try { window.AndroidBridge.onLoginFormFound(); } catch (e) { console.log("onLoginFormFound error " + e); }
                                    } else {
                                        prog('SUBMITTED', (window._submitWait = (window._submitWait || 0) + 1));
                                    }
                                } else if (!window._parentClicked) {
                                    // Шаг 3: открываем модалку входа для родителя (один раз)
                                    var roleImg = document.querySelector('img[alt=' + $roleJs + ']');
                                    var parentLink = roleImg && roleImg.closest('a');
                                    if (parentLink) {
                                        window._parentClicked = true;
                                        console.log("Кликаем по кнопке входа: " + $roleJs);
                                        parentLink.click();
                                        prog('CHOOSING_ROLE', 0);
                                    } else {
                                        prog('PAGE_LOADED', attempts);
                                        // Ни формы входа, ни кнопок входа, ни таблицы: возможно, портал показал «сеанс завершён».
                                        // Один раз присылаем начало текста страницы, решает приложение (SessionExpiry).
                                        window._noFormTicks = (window._noFormTicks || 0) + 1;
                                        if (window._noFormTicks === 4 && !window._noFormReported) {
                                            window._noFormReported = true;
                                            try {
                                                window.AndroidBridge.onNoLoginForm((document.body ? document.body.innerText : '').substring(0, 600));
                                            } catch (e) {}
                                        }
                                    }
                                } else {
                                    prog('CHOOSING_ROLE', (window._roleWait = (window._roleWait || 0) + 1));
                                }

                                if (attempts > 30) {
                                    console.log("Таймаут автоматизации истек.");
                                    window.AndroidBridge.onTimeout();
                                    clearInterval(timer);
                                }
                            }, 1000);
                        })();
                    """.trimIndent()

                    webView.evaluateJavascript(jsAutomationCode, null)
                }
            }
        }
    }

    private fun performLogout() {
        store.clear()                                       // логин и пароль
        cache.clear()                                       // сохранённый список оценок
        try { repo.clearAll() } catch (e: Exception) { Log.e(TAG, "Не удалось стереть историю: ${e.message}") }
        GoalStore(this).clearAll()                          // цели по предметам
        ThesisStore(this).clearAll()                        // введённые оценки за тезу
        HomeworkDoneStore(this).clearAll()                  // отметки «Сделано» у домашних заданий
        detailsStore.clear()                                // сохранённые «Detalii lecție»
        GradeNotifier.cancelAll(this)                       // показанные уведомления об оценках
        extrasStore.clear()                                 // уроки, ДЗ, учителя и пропуски
        wipeAllChildProfiles()                              // то же самое у остальных детей аккаунта
        CookieManager.getInstance().removeAllCookies(null)  // сессия портала
        WebStorage.getInstance().deleteAllData()            // данные страниц портала
        webView.clearCache(true)
        webView.clearHistory()
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    /** Стирает данные всех детей (у каждого свои файлы), потом и сам список детей. */
    private fun wipeAllChildProfiles() {
        val keys = (listOf("") + childStore.children().map { childStore.keyFor(it.id) }).distinct()
        for (key in keys) {
            try {
                PortalExtrasStore(this, key).clear()
                SnapshotCache(this, key).clear()
                GradesRepository(this, key).clearAll()
                GoalStore(this, key).clearAll()
                ThesisStore(this, key).clearAll()
                HomeworkDoneStore(this, key).clearAll()
                LessonDetailsStore(this, key).clear()
            } catch (e: Exception) {
                Log.e(TAG, "Не удалось стереть данные ребёнка '$key': ${e.message}")
            }
        }
        childStore.clearAll()
    }

    private fun showUpdateBanner() {
        val banner = findViewById<LinearLayout>(R.id.updateBanner)
        val info = updater.pendingUpdate()
        if (info == null) {
            banner.visibility = View.GONE
            return
        }
        banner.visibility = View.VISIBLE
        findViewById<TextView>(R.id.tvUpdate).text = "Доступна версия ${info.versionName}. Нажми, чтобы скачать"
        banner.setOnClickListener { installer.start(info) }
        findViewById<Button>(R.id.btnUpdateDismiss).setOnClickListener {
            updater.dismiss(info)
            banner.visibility = View.GONE
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Не нашлось приложения, чтобы открыть ссылку", Toast.LENGTH_LONG).show()
        }
    }

    // ---- «Detalii lecție»: доступ к уже открытой странице портала ----

    /**
     * Выполняет скрипт на странице портала и ждёт ответа (onDetailsReply или onDetailsFail). Если ответа нет
     * за DETAILS_TIMEOUT_MS (страница сменилась, сеанс истёк), колбэк получает null: загрузчик не зависает.
     */
    private fun callPortal(script: String, onDone: (String?, String?) -> Unit) {
        val token = ++detailsToken
        detailsCallbacks[token] = onDone
        detailsHandler.postDelayed({ detailsCallbacks.remove(token)?.invoke(null, null) }, DETAILS_TIMEOUT_MS)
        webView.evaluateJavascript(script.replace("%TOKEN%", token.toString()), null)
    }

    private val pageAccess = object : PortalPageAccess {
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

    private fun startRefresh(forceFull: Boolean = false) {
        val now = System.currentTimeMillis()
        cache.lastAttemptAt = now // фиксируем ПОПЫТКУ до запроса
        progressHiddenState = false // новое обновление снова показывает панель
        sessionResets = 0
        // Прошлые месяцы уже лежат на телефоне: обычное обновление берёт только текущий (см. RefreshHistory)
        refreshSteps = RefreshHistory.stepsFor(
            extrasState.lessons, DiaryLogic.todayIso(), extrasStore.historyFullAt(), now, forceFull
        )
        progressState = RefreshProgress.advance(null, RefreshStage.OPENING)
        statusState = loadingStatus(progressState!!)
        publishState()

        // После сна или фона WebView мог оставить зависший запрос и замершие таймеры: сбрасываем и будим его
        webView.stopLoading()
        webView.onResume()
        webView.resumeTimers()
        startWatchdog()

        Log.d(TAG, "Переход на стартовую страницу, прошлых месяцев листать: $refreshSteps")
        webView.loadUrl(PORTAL_ROOT)
    }

    // ---- сторож: обновление не должно висеть на одном проценте ----

    private fun startWatchdog() {
        refreshStartedAt = SystemClock.elapsedRealtime()
        lastSignalAt = refreshStartedAt
        watchdogHandler.removeCallbacks(watchdogTick)
        watchdogHandler.postDelayed(watchdogTick, RefreshWatchdog.CHECK_INTERVAL_MS)
    }

    private fun checkWatchdog() {
        if (progressState == null) {
            watchdogHandler.removeCallbacks(watchdogTick)
            return
        }
        val verdict = RefreshWatchdog.verdict(refreshStartedAt, lastSignalAt, SystemClock.elapsedRealtime())
        if (verdict == WatchdogVerdict.OK) return
        val last = cache.lastSuccessAt
        Log.w(TAG, "Обновление зависло: $verdict")
        // retryNow: после зависания можно сразу нажать «Обновить», а при следующем выходе на экран оно повторится само
        failRefresh(RefreshWatchdog.message(verdict, if (last > 0) formatTime(last) else null), retryNow = true)
    }

    /**
     * Закончить обновление ошибкой: убрать полоску, показать статус и остановить страницу (about:blank гасит скрипт
     * автомата, чтобы он не отозвался позже и не затёр статус).
     */
    private fun failRefresh(message: String, retryNow: Boolean = false) {
        watchdogHandler.removeCallbacks(watchdogTick)
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
        } catch (e: Exception) {
            Log.e(TAG, "Не удалось остановить страницу: ${e.message}")
        }
        progressState = null
        statusState = message
        if (retryNow) cache.lastAttemptAt = 0L
        publishState()
    }

    /** Форма входа найдена: отдаём ей логин и пароль, прочитанные из CredentialStore прямо сейчас. */
    private fun fillLoginForm() {
        if (progressState == null) return
        val host = try { Uri.parse(webView.url.orEmpty()).host } catch (e: Exception) { null }
        if (!HostPolicy.isPortalHost(host)) {
            Log.w(TAG, "Форма входа не на странице портала ($host): данные не отдаём")
            return
        }
        val creds = store.load()
        if (creds == null) {
            failRefresh("Логин и пароль не найдены. Войди заново в разделе «Аккаунт»")
            return
        }
        webView.evaluateJavascript(
            "if (window._wygFillLogin) { window._wygFillLogin(${JSONObject.quote(creds.first)}, ${JSONObject.quote(creds.second)}); }",
            null
        )
    }

    /** Портал показал страницу без формы входа и таблицы: если там «сеанс завершён», стираем куки и открываем вход заново. */
    private fun handleNoLoginForm(sample: String) {
        if (progressState == null) return
        if (!SessionExpiry.looksExpired(sample)) {
            // Не «сеанс завершён» по нашим словам. Начало текста пишем в лог: если портал говорит иначе, видно, какие слова добавить
            Log.d(TAG, "Страница без формы входа и таблицы, начало текста: ${sample.replace(Regex("\\s+"), " ").take(120)}")
            return
        }
        if (!SessionExpiry.shouldReset(sample, sessionResets)) {
            failRefresh("Сеанс портала не восстановился. Нажми «Обновить» ещё раз", retryNow = true)
            return
        }
        sessionResets++
        Log.w(TAG, "Сеанс портала истёк: стираем куки и открываем вход заново")
        progressState = RefreshProgress.advance(null, RefreshStage.OPENING)
        statusState = loadingStatus(progressState!!)
        lastSignalAt = SystemClock.elapsedRealtime()
        publishState()
        CookieManager.getInstance().removeAllCookies {
            runOnUiThread {
                CookieManager.getInstance().flush()
                if (progressState != null) webView.loadUrl(PORTAL_ROOT)
            }
        }
    }

    // Названия этапов («открываю портал» и т.п.) человеку не показываем; процент живёт в панели с полоской,
    // а в строку статуса его подставляет экран, только если панель скрыта (см. RefreshStatusText)
    @Suppress("UNUSED_PARAMETER")
    private fun loadingStatus(p: RefreshProgress): String = RefreshStatusText.LOADING

    private fun advanceProgress(stage: RefreshStage, sub: Int = 0) {
        val current = progressState ?: return
        lastSignalAt = SystemClock.elapsedRealtime() // любой сигнал страницы: она жива
        val next = RefreshProgress.advance(current, stage, sub)
        progressState = next
        statusState = loadingStatus(next)
        publishState()
    }

    private fun formatTime(millis: Long): String =
        SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(millis))

    @Keep // JavaScript страницы портала вызывает методы по имени: R8 не должен их ни убрать, ни переименовать
    inner class WebAppInterface {

        @JavascriptInterface
        fun onProgress(stage: String, sub: Int) {
            val parsed = RefreshStage.fromName(stage) ?: return
            runOnUiThread { advanceProgress(parsed, sub) }
        }

        /** Ответ страницы на запрос «Detalii lecție» (см. callPortal): месяц календаря и HTML либо текст окна урока. */
        @JavascriptInterface
        fun onDetailsReply(token: Int, month: String, payload: String) {
            runOnUiThread { detailsCallbacks.remove(token)?.invoke(month, payload) }
        }

        @JavascriptInterface
        fun onDetailsFail(token: Int) {
            runOnUiThread { detailsCallbacks.remove(token)?.invoke(null, null) }
        }

        /**
         * На странице найдена форма входа: именно сейчас, и только на странице портала, достаём логин и пароль из
         * CredentialStore и отдаём их форме одним вызовом. Раньше пароль лежал в поле Activity и попадал в каждый запуск скрипта.
         */
        @JavascriptInterface
        fun onLoginFormFound() {
            runOnUiThread { fillLoginForm() }
        }

        /** Страница не показала ни формы входа, ни кнопок, ни таблицы; sample = начало её текста (решает SessionExpiry). */
        @JavascriptInterface
        fun onNoLoginForm(sample: String) {
            runOnUiThread { handleNoLoginForm(sample) }
        }

        @JavascriptInterface
        fun onTimeout() {
            val last = cache.lastSuccessAt
            val suffix = if (last > 0) ". Показаны данные от ${formatTime(last)}" else ""
            runOnUiThread {
                failRefresh("Не удалось войти (${accountTypeValue.label.lowercase()}). Проверь логин, пароль и тип входа. Сменить их можно в разделе «Аккаунт»$suffix")
            }
        }

        /**
         * Прошлый месяц календаря (скрипт листает «назад» до начала семестра). Берём только уроки и осторожно
         * склеиваем их с сохранёнными: ДЗ, досье и пропуски не трогаем, их разберёт основная страница (processHTML).
         */
        @JavascriptInterface
        fun processMonth(html: String) {
            try {
                val lessons = AgendaParser.parseLessons(html)
                val old = extrasStore.load()
                val merged = old.copy(
                    lessons = PortalMerge.mergeLessons(old.lessons, lessons),
                    updatedAt = System.currentTimeMillis()
                )
                extrasStore.save(merged)
                Log.d(TAG, "Прошлый месяц: уроков ${lessons.size}, всего в памяти уроков ${merged.lessons.size}")
            } catch (e: Exception) {
                Log.e(TAG, "Прошлый месяц не разобрался: ${e.message}")
            }
        }

        @JavascriptInterface
        fun processHTML(html: String) {
            Log.d(TAG, "HTML успешно получен в Kotlin. Размер: ${html.length} символов")

            runOnUiThread { advanceProgress(RefreshStage.READING) }

            // Какой ребёнок открыт на странице. Данные пишем только если это тот, кого выбрали вкладкой
            val kids = try { ChildrenParser.parse(html) } catch (e: Exception) { null }
            if (kids != null && kids.currentId.isNotEmpty()) {
                childStore.saveChildren(kids.children)
                val want = childStore.targetId()
                if (want.isEmpty()) {
                    childStore.adoptFirstChild(kids.currentId) // первый вход: запоминаем, чьи это данные
                } else if (want != kids.currentId) {
                    Log.w(TAG, "Портал открыл другого ребёнка (${kids.currentId}), нужен $want: данные не сохраняем")
                    runOnUiThread {
                        setupChildTabs()
                        progressState = null
                        statusState = "Портал открыл другого ребёнка. Нажми «Обновить» ещё раз"
                        publishState()
                    }
                    return
                }
                Log.d(TAG, "Ребёнок ${kids.currentId}, всего в аккаунте: ${kids.children.size}")
                runOnUiThread { setupChildTabs() }
            }

            pendingAbsenceChange = null
            val extras = try {
                updateExtras(html)
            } catch (e: Exception) {
                Log.e(TAG, "Дополнительные данные страницы не разобрались: ${e.message}")
                null
            }
            if (extras != null) runOnUiThread { extrasState = extras }

            // 1. Чистая логика: HTML -> список предметов (без Android-зависимостей)
            val result = GradesParser.parse(html)
            result.forEach {
                Log.d(TAG, "[${it.semester}] '${it.subject}': ${it.scores}, media='${it.media}'")
            }

            if (result.isEmpty()) {
                Log.d(TAG, "Таблицы report_table_sem* не найдены или пусты.")
                runOnUiThread {
                    progressState = null
                    statusState = "Таблица оценок не найдена"
                    publishState()
                }
                return
            }


            runOnUiThread { advanceProgress(RefreshStage.SAVING) }
            // Даты оценок: теперь из календаря (все оценки с точными датами)
            val recent = LessonDates.mergeRecent(extras?.lessons.orEmpty(), RecentEvalParser.parse(html))
            Log.d(TAG, "Оценок с датами для привязки: ${recent.size}")
            val report = try {
                repo.sync(result, recent)
            } catch (e: Exception) {
                Log.e(TAG, "Ошибка записи истории: ${e.message}")
                null
            }

            // Уведомление о новых оценках и пропусках (если включено): первая загрузка «новой» не считается
            notifyAboutChanges(report, pendingAbsenceChange)
            pendingAbsenceChange = null

            // Показываем список вместе с датами из базы (если база не сработала, то без дат)
            val display = report?.display ?: result

            // Кэш: именно его увидим при следующем открытии и в разделе «Аналитика»
            cache.save(display, System.currentTimeMillis())

            // 4. Побочный эффект: интерфейс (только из главного потока)
            val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            val details = when {
                report == null -> "история не записана"
                report.isBaseline -> "история оценок начата"
                else -> describeChanges(report.changes)
            }
            val hasNew = report?.changes?.any { it.type == ChangeType.ADDED } == true

            runOnUiThread {
                gradesState = display
                progressState = null // обновление закончено: панель и процент пропадают, остаётся итоговая строка
                statusState = "Обновлено в $time · $details"
                publishState()
                if (hasNew) {
                    Toast.makeText(this@MainActivity, "Появились новые оценки!", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Собирает и показывает уведомление об оценках и пропусках выбранного ребёнка. Не должно ронять обновление. */
    private fun notifyAboutChanges(report: SyncReport?, absences: AbsenceChange?) {
        try {
            if (!GradeNotifier.isEnabled(this)) return
            val gradeChanges = if (report != null && !report.isBaseline) report.changes else emptyList()
            val alert = GradeAlertPlanner.plan(gradeChanges, absences) ?: return
            // Имя нужно, только если в аккаунте несколько детей: иначе понятно и так, чьи оценки
            val kids = childStore.children()
            val name = if (kids.size < 2) null else kids.firstOrNull { it.id == childStore.targetId() }?.name
            GradeNotifier.show(this, childStore.profileKey(), name, alert)
        } catch (e: Exception) {
            Log.e(TAG, "Уведомление об оценках не показано: ${e.message}")
        }
    }

    private fun updateExtras(html: String): PortalExtras {
        fun <T> safe(name: String, block: () -> T): T? = try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "Разбор «$name» не удался: ${e.message}")
            null
        }

        val parsed = ParsedPortal(
            lessons = safe("уроки") { AgendaParser.parseLessons(html) }.orEmpty(),
            homework = safe("ДЗ") { AgendaParser.parseHomework(html) }.orEmpty(),
            dosar = safe("досье") { DosarParser.parse(html) },
            absences = safe("пропуски") { AbsenceParser.parse(html) }
        )
        val previous = extrasStore.load()
        val merged = PortalMerge.merge(previous, parsed, System.currentTimeMillis())
        pendingAbsenceChange = GradeAlertPlanner.absenceChange(previous.absences, merged.absences)
        extrasStore.save(merged)
        if (refreshSteps >= RefreshHistory.FULL_STEPS) extrasStore.markHistoryFull(System.currentTimeMillis())
        Log.d(
            TAG,
            "Страница: уроков ${parsed.lessons.size}, ДЗ ${parsed.homework.size}, " +
                "учителей ${parsed.dosar?.teachers?.size ?: 0}, пропусков ${parsed.absences?.entries?.size ?: 0}; " +
                "всего в памяти уроков ${merged.lessons.size}"
        )
        return merged
    }


    private fun describeChanges(changes: List<GradeChange>): String {
        val added = changes.filter { it.type == ChangeType.ADDED }
        val modified = changes.count { it.type == ChangeType.MODIFIED }
        val removed = changes.count { it.type == ChangeType.REMOVED }

        val parts = mutableListOf<String>()
        if (added.isNotEmpty()) {
            val shown = added.take(3).joinToString(", ") { "${it.subject}: ${it.newScore}" }
            val rest = added.size - 3
            parts.add("новые оценки: $shown" + if (rest > 0) " и ещё $rest" else "")
        }
        if (modified > 0) parts.add("исправлено: $modified")
        if (removed > 0) parts.add("удалено: $removed")
        return if (parts.isEmpty()) "новых оценок нет" else parts.joinToString(" · ")
    }
}

private const val DETAILS_TIMEOUT_MS = 15_000L

/** Общая часть скриптов «Detalii lecție»: какой месяц сейчас показан в календаре (сетка или список «Agenda»). */
private const val DETAILS_JS_COMMON = """
function monthKey() {
    var c = document.querySelector('.fc-daygrid-day:not(.fc-day-other)');
    var d = c ? c.getAttribute('data-date') : '';
    if (!d) { var r = document.querySelector('tr.fc-list-day'); d = r ? r.getAttribute('data-date') : ''; }
    return d ? d.substring(0, 7) : '';
}
"""

private const val PORTAL_ROOT = "https://agenda.sime.md/"
