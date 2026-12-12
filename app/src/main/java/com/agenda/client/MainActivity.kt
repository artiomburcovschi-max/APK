package com.agenda.client

import android.content.Intent
import android.os.Bundle
import androidx.core.content.ContextCompat
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.util.Log
import android.view.View
import android.webkit.WebView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import okhttp3.OkHttpClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Хозяин приложения: нижняя панель, состояние экранов и связка с движком портала (PortalWebEngine: скрытый WebView, вход, чтение страницы).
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
    private var progressHiddenState = false

    // Движок портала (скрытый WebView, скрипт входа, мост, сторож) и разбор прочитанной страницы
    private lateinit var engine: PortalWebEngine
    private lateinit var refresher: PortalRefresher // быстрый HTTP-путь, а при его сбое WebView (engine)
    private lateinit var sync: PortalDataSync

    // Сколько прошлых месяцев листает текущее обновление (читает и поток моста, поэтому @Volatile)
    @Volatile private var refreshSteps = 0

    // Подписчики на изменение состояния: экраны подписываются через observeState и отписываются сами
    private val stateListeners = StateListeners()

    private val detailsLoader by lazy { LessonDetailsLoader(refresher.pageAccess, storage = detailsStore) }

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
        if (::refresher.isInitialized) refresher.destroy() // HTTP-поток и его запросы
        if (::engine.isInitialized) engine.destroy()       // отложенные задачи движка не должны сработать позже
        super.onDestroy()
    }

    override fun loadLessonDetails(lesson: Lesson, onResult: (DetailsResult) -> Unit) {
        // Пока идёт обновление, WebView занят входом и листанием месяцев: на портал не ходим, но сохранённое покажем
        detailsLoader.load(lesson, portalReady = engine.progress == null, onResult = onResult)
    }

    override fun cachedLessonDetails(lesson: Lesson): CachedDetails? = detailsLoader.cached(lesson)

    override fun openSection(section: Section) {
        if (section.isRoot) showRoot(section) else showSub(section)
    }

    override val progress: RefreshProgress? get() = engine.progress
    override val progressHidden: Boolean get() = progressHiddenState

    override fun hideProgress() {
        progressHiddenState = true
        publishState()
    }

    override fun observeState(owner: LifecycleOwner, listener: () -> Unit) {
        if (owner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        val unsubscribe = stateListeners.add(listener)
        // Экран ушёл: подписка снимается сама, поэтому один экран не может перетереть подписку другого
        owner.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) unsubscribe()
        })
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
        if (engine.progress != null) {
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
        // Вход есть: если уведомления включены, фоновая проверка должна стоять (после выхода из аккаунта её снимает performLogout)
        BackgroundSync.ensure(this)
        HolidayNotifyScheduler.ensure(this) // напоминание о каникулах (если включено) пересчитывается при каждом запуске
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

        sync = PortalDataSync(this, repo, cache, extrasStore, childStore)
        engine = PortalWebEngine(webView, engineHost)
        refresher = PortalRefresher(this, engine, client, engineHost)

        setupWindowInsets()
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
        if (!::engine.isInitialized) return // onCreate мог завершиться раньше (нет логина)

        // Вернулись из фона: будим скрытый WebView (в фоне его таймеры замирают), а зависшее за это время обновление
        // закрываем сразу, не дожидаясь очередной проверки сторожа
        engine.onHostStart()
        installer.onHostResumed() // вернулись из настроек с разрешением на установку: обновление продолжается само

        // Автообновление оценок при КАЖДОМ выходе на экран, не только при создании: приложение может днями
        // жить в списке недавних, и тогда оценки так и оставались бы вчерашними. Частоту ограничивает
        // RefreshPolicy (не чаще раза в 30 минут), а идущее обновление повторно не запускаем.
        if (engine.progress == null &&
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
        Section.HOLIDAYS -> HolidaysFragment()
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
        stateListeners.publish()
    }

    private fun performLogout() {
        BackgroundSync.cancel(this)                         // фоновая проверка оценок
        HolidayNotifyScheduler.cancel(this)                 // напоминание о каникулах (настройка остаётся, после входа оно встанет снова)
        HolidayNotifier.cancel(this)
        store.clear()                                       // логин и пароль (после этого уже идущий фоновый запуск ничего не запишет)
        BackgroundSyncStore(this).forgetAccount()           // отметки фоновой проверки, привязанные к этому входу
        // Под замком записи: идущая фоновая проверка не должна дописать данные в уже стёртые файлы
        SyncGate.exclusive {
            cache.clear()                                       // сохранённый список оценок
            try { repo.clearAll() } catch (e: Exception) { Log.e(TAG, "Не удалось стереть историю: ${e.message}") }
            GoalStore(this).clearAll()                          // цели по предметам
            ThesisStore(this).clearAll()                        // введённые оценки за тезу
            HomeworkDoneStore(this).clearAll()                  // отметки «Сделано» у домашних заданий
            detailsStore.clear()                                // сохранённые «Detalii lecție»
            GradeNotifier.cancelAll(this)                       // показанные уведомления об оценках
            extrasStore.clear()                                 // уроки, ДЗ, учителя и пропуски
            wipeAllChildProfiles()                              // то же самое у остальных детей аккаунта
        }
        refresher.wipeSession()                             // сеанс портала (HTTP и WebView), данные страниц и кэш WebView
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
            UpdateNotifier.cancel(this) // версию поставили (или отложили): уведомление «Доступна новая версия» устарело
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

    // ---- обновление: Activity только запускает движок и показывает итог ----

    private fun startRefresh(forceFull: Boolean = false) {
        val now = System.currentTimeMillis()
        cache.lastAttemptAt = now // фиксируем ПОПЫТКУ до запроса
        progressHiddenState = false // новое обновление снова показывает панель
        // Прошлые месяцы уже лежат на телефоне: обычное обновление берёт только текущий (см. RefreshHistory)
        refreshSteps = RefreshHistory.stepsFor(
            extrasState.lessons, DiaryLogic.todayIso(), extrasStore.historyFullAt(), now, forceFull
        )
        // «Полное обновление» заодно снимает паузу HTTP (после сбоев или из-за таблицы): после фикса его можно проверить сразу
        if (forceFull) HttpModeStore(this).resetPause("полное обновление")
        refresher.start(refreshSteps)
    }

    /** То, что движку нужно от приложения (см. PortalEngineHost). */
    private val engineHost = object : PortalRefreshHost {
        override val accountType: AccountType get() = accountTypeValue

        override fun targetChildId(): String = childStore.targetId()

        override fun loadCredentials(): Pair<String, String>? = store.load()

        override fun lastSuccessText(): String? = cache.lastSuccessAt.takeIf { it > 0 }?.let { formatTime(it) }

        override fun onEngineStatus(status: String) {
            statusState = status
            publishState()
        }

        override fun onEngineFailed(message: String, retryNow: Boolean) {
            statusState = message
            if (retryNow) cache.lastAttemptAt = 0L
            if (::refresher.isInitialized) refresher.onEngineFailed() // запоздавший ответ HTTP-попытки больше не нужен
            publishState()
        }

        override fun onMainPage(html: String) = handleMainPage(html)

        override fun onHttpPage(html: String, lessons: List<Lesson>, historyFull: Boolean) = handleMainPage(html, lessons, historyFull)

        override fun onMonthPage(html: String) = SyncGate.exclusive { sync.processMonth(html) }
    }

    /** Страница прочитана (поток моста): разбираем и пишем в фоне, итог показываем в главном потоке. */
    private fun handleMainPage(html: String, calendarLessons: List<Lesson>? = null, historyFull: Boolean = false) {
        val result = try {
            // Под замком записи: фоновая проверка (BackgroundSyncWorker) пишет в те же файлы и базу
            SyncGate.exclusive {
                sync.processMain(html, refreshSteps, { stage -> runOnUiThread { engine.advance(stage) } }, calendarLessons, historyFull)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Страница портала не разобралась: ${e.message}")
            runOnUiThread { engine.fail("Не удалось разобрать страницу портала. Нажми «Обновить» ещё раз", retryNow = true) }
            return
        }
        runOnUiThread { applySyncResult(result) }
    }

    private fun applySyncResult(r: SyncResult) {
        if (r.childrenUpdated) setupChildTabs()
        r.extras?.let { extrasState = it }
        when (r.kind) {
            SyncKind.OTHER_CHILD -> {
                refresher.finish(sessionOk = false)
                statusState = "Портал открыл другого ребёнка. Нажми «Обновить» ещё раз"
            }
            SyncKind.NO_TABLE -> {
                refresher.onPageProcessed(r.tableFound)
                refresher.finish(sessionOk = false)
                statusState = "Оценки не найдены: ни в Reușită, ни в Agendă, ни в «Note recente»"
            }
            SyncKind.DONE -> {
                gradesState = r.grades
                refresher.onPageProcessed(r.tableFound)
                refresher.finish(sessionOk = true) // обновление закончено: панель и процент пропадают, остаётся итоговая строка
                statusState = r.status
            }
        }
        publishState()
        if (r.kind == SyncKind.DONE && r.hasNew) {
            Toast.makeText(this, "Появились новые оценки!", Toast.LENGTH_LONG).show()
        }
    }

    private fun formatTime(millis: Long): String =
        SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(millis))
}
