package com.agenda.client

/** Почему фоновая проверка в этот раз не нужна. Порядок значений = порядок проверок в BackgroundSyncPolicy.skipReason. */
enum class SyncSkip {
    /** Нет сохранённого входа (не входили или вышли из аккаунта). */
    NO_CREDENTIALS,

    /** Портал уже отклонил этот логин и пароль: повторять нельзя, иначе заблокируют учётную запись. Снимается новым входом. */
    CREDENTIALS_REJECTED,

    /** Переключатель «Сообщать о новых оценках и пропусках» выключен. */
    ALERTS_OFF,

    /** Система не разрешает показывать уведомления: сообщать всё равно нечем. */
    NO_PERMISSION,

    /** Приложение ещё ни разу не загрузило данные (неизвестно, чей ребёнок): первую загрузку делает открытое приложение. */
    NO_PROFILE,

    /** Ночь: батарею и портал не трогаем. */
    NIGHT,

    /** Данные обновлялись совсем недавно (в фоне или при открытом приложении). */
    TOO_SOON,

    /** Быстрый HTTP-путь выключен в сборке (PortalHttpConfig.ENABLED). В фоне WebView не запускаем. */
    HTTP_OFF,

    /** HTTP-путь временно отключён после сбоев структуры портала (HttpModePolicy): ждём, пока приложение само проверит его заново. */
    HTTP_PAUSED
}

/** Всё, от чего зависит решение. Собирает вызывающий (воркер), логика ниже без Android. */
data class BackgroundSyncInput(
    val hasCredentials: Boolean,
    val credentialsRejected: Boolean,
    val alertsEnabled: Boolean,
    val canPostNotifications: Boolean,
    val hasProfile: Boolean,
    val httpConfigEnabled: Boolean,
    val httpState: HttpModeState,
    /** Час суток по часам телефона, 0..23. */
    val hourOfDay: Int,
    /** Когда последний раз пытались обновить данные (фоном) или обновили успешно (приложением): позднее из двух. 0 = не было. */
    val lastDataSyncAt: Long,
    val nowMs: Long
)

/**
 * Правила фоновой проверки оценок (WorkManager, см. BackgroundSyncWorker). Чистая логика под тестами.
 *  - Раз в ~2 часа и только с интернетом (ограничение NetworkType.CONNECTED ставит BackgroundSync, здесь же защита от частых запусков).
 *  - Ночью (23:00–07:00) не ходим.
 *  - Не запускаемся без входа, при выключенных уведомлениях или выключенном HTTP-пути.
 * Раз в сутки заодно спрашиваем, нет ли новой версии приложения.
 */
object BackgroundSyncPolicy {
    /** Период WorkManager. Минимум системы 15 минут, нам хватает двух часов. */
    const val INTERVAL_MINUTES = 120L

    /**
     * Окно разброса: система запускает задачу в последние 30 минут периода, поэтому два запуска подряд отстоят друг от друга
     * на 90–150 минут, а не на «когда придётся».
     */
    const val FLEX_MINUTES = 30L

    /**
     * Не чаще этого интервала. Чуть меньше теоретического минимума между запусками (90 минут), чтобы нормальный запуск
     * с небольшим дрожанием времени не отбрасывался: лишним он считается, только если приложение само только что обновило данные.
     */
    const val MIN_GAP_MS = 80 * 60 * 1000L

    /** Ночь: с 23:00 (включительно) до 07:00 (не включая). */
    const val NIGHT_START_HOUR = 23
    const val NIGHT_END_HOUR = 7

    /** Сколько прошлых месяцев календаря берём в фоне: прошлый, текущий и следующий одним запросом. Хвост прошлого месяца важен в первые дни нового. */
    const val CALENDAR_MONTHS_BACK = 1

    /** Новую версию приложения проверяем не чаще раза в сутки. */
    const val UPDATE_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L

    fun isNight(hourOfDay: Int): Boolean = hourOfDay >= NIGHT_START_HOUR || hourOfDay < NIGHT_END_HOUR

    /** null: можно проверять. Иначе первая подходящая причина пропуска. */
    fun skipReason(i: BackgroundSyncInput): SyncSkip? = when {
        !i.hasCredentials -> SyncSkip.NO_CREDENTIALS
        i.credentialsRejected -> SyncSkip.CREDENTIALS_REJECTED
        !i.alertsEnabled -> SyncSkip.ALERTS_OFF
        !i.canPostNotifications -> SyncSkip.NO_PERMISSION
        !i.hasProfile -> SyncSkip.NO_PROFILE
        isNight(i.hourOfDay) -> SyncSkip.NIGHT
        isTooSoon(i.lastDataSyncAt, i.nowMs) -> SyncSkip.TOO_SOON
        !i.httpConfigEnabled -> SyncSkip.HTTP_OFF
        !HttpModePolicy.canTry(i.httpState, i.nowMs) -> SyncSkip.HTTP_PAUSED
        else -> null
    }

    /** Часы перевели назад (последняя проверка «в будущем»): считаем, что пора. */
    fun isTooSoon(lastDataSyncAt: Long, nowMs: Long): Boolean =
        lastDataSyncAt in 1..nowMs && nowMs - lastDataSyncAt < MIN_GAP_MS

    /**
     * Спрашивать ли сервер про новую версию, когда оценки проверять нельзя. Когда HTTP-путь выключен, это даже важнее всего:
     * исправление протокола приходит именно новой версией. Ночью, без входа, без разрешения и т.п. не спрашиваем.
     */
    fun allowsUpdateCheck(reason: SyncSkip?): Boolean =
        reason == null || reason == SyncSkip.HTTP_OFF || reason == SyncSkip.HTTP_PAUSED

    fun shouldCheckUpdate(lastCheckAt: Long, nowMs: Long): Boolean =
        lastCheckAt <= 0 || lastCheckAt > nowMs || nowMs - lastCheckAt >= UPDATE_CHECK_INTERVAL_MS

    /** Про каждую версию сообщаем один раз: показывали уведомление про эту или более новую, повторять не надо. */
    fun shouldNotifyUpdate(availableVersionCode: Int, lastNotifiedVersionCode: Int): Boolean =
        availableVersionCode > lastNotifiedVersionCode
}
