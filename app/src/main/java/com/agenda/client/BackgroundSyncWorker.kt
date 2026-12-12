package com.agenda.client

import android.content.Context
import android.util.Log
import androidx.work.Worker
import androidx.work.WorkerParameters
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Фоновая проверка оценок и пропусков (раз в ~2 часа, см. BackgroundSync и BackgroundSyncPolicy).
 * Идёт только быстрым HTTP-путём (PortalHttpFlow поверх OkHttpTransport): WebView в фоне не запускаем, при сбое структуры портала
 * откатываться некуда, поэтому сбой записывается в HttpModeStore и воркер ждёт следующего запуска (Result всегда success, без retry).
 *
 * Страница идёт в тот же PortalDataSync, что и при открытом приложении: слияние оценок, запись истории и кэша, а уведомление
 * показывает его notifyAboutChanges (GradeAlertPlanner -> GradeNotifier.show), так что тексты и правила («первая загрузка не новая»)
 * ровно те же. Чтобы не мешать основной синхронизации, запись идёт под SyncGate.
 */
class BackgroundSyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        try {
            runCheck()
        } catch (e: Exception) {
            // Непредвиденное тоже не повод для retry: следующий плановый запуск попробует снова
            Log.e(TAG, "Фоновая проверка: непредвиденная ошибка ${e.javaClass.simpleName}")
        }
        return Result.success()
    }

    private fun runCheck() {
        val app = applicationContext
        val now = System.currentTimeMillis()
        val creds = CredentialStore(app)
        val children = ChildStore(app)
        val bg = BackgroundSyncStore(app)
        val modeStore = HttpModeStore(app)

        val hasCreds = creds.hasCredentials()
        val input = BackgroundSyncInput(
            hasCredentials = hasCreds,
            credentialsRejected = hasCreds && bg.isRejected(creds.savedAt()),
            alertsEnabled = GradeNotifier.isEnabled(app),
            canPostNotifications = LessonNotifier.canPost(app),
            hasProfile = children.targetId().isNotEmpty(),
            httpConfigEnabled = PortalHttpConfig.ENABLED,
            httpState = modeStore.load(),
            hourOfDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
            lastDataSyncAt = maxOf(bg.lastAttemptAt, SnapshotCache(app, children.profileKey()).lastSuccessAt),
            nowMs = now
        )
        val reason = BackgroundSyncPolicy.skipReason(input)
        Log.d(TAG, "Фоновая проверка: " + (reason?.let { "пропуск ($it)" } ?: "запуск"))

        // Задача стала бесполезной (вышли из аккаунта или выключили уведомления, а снять её не успели): снимаем сами
        if (reason == SyncSkip.NO_CREDENTIALS || reason == SyncSkip.ALERTS_OFF) {
            BackgroundSync.cancel(app)
            return
        }

        if (reason == null) syncGrades(app, creds, children, bg, modeStore, now)
        if (!isStopped && BackgroundSyncPolicy.allowsUpdateCheck(reason)) checkForUpdate(app, bg, System.currentTimeMillis())
    }

    private fun syncGrades(app: Context, creds: CredentialStore, children: ChildStore, bg: BackgroundSyncStore, modeStore: HttpModeStore, now: Long) {
        bg.lastAttemptAt = now // время ПОПЫТКИ фиксируем до запроса, как у UpdateChecker
        val login = creds.load() ?: return
        val req = HttpRefreshRequest(
            role = ApexProtocol.roleType(creds.loadType()),
            username = login.first,
            password = login.second,
            targetChildId = children.targetId(),
            todayIso = DiaryLogic.todayIso(),
            previousMainUrl = null, // сеанс HTTP в приложении живёт только в памяти открытого экрана: в фоне входим заново
            tableOptional = modeStore.load().tableOptional,
            // Главная и календарь за прошлый, текущий и следующий месяцы одним запросом: история семестра уже лежит на телефоне
            calendarMonthsBack = BackgroundSyncPolicy.CALENDAR_MONTHS_BACK
        )

        val result = try {
            PortalHttpFlow(OkHttpTransport(HTTP)).run(req) { _, _ -> }
        } catch (e: ApexLoginException) {
            // Портал не принял пароль: больше не пробуем, пока его не введут заново (иначе недолго и до блокировки учётной записи)
            bg.markRejected(creds.savedAt())
            Log.w(TAG, "Фоновая проверка: портал не принял сохранённый вход, в фоне больше не пробуем")
            return
        } catch (e: ApexStructureException) {
            if (e.missingTable) {
                // Вывод о таблице делает приложение через WebView (HttpModePolicy.afterMissingTableCheck): в фоне только ждём
                Log.w(TAG, "Фоновая проверка: на главной нет таблицы Reușită, ждём открытия приложения")
            } else {
                modeStore.save(HttpModePolicy.afterStructureFailure(modeStore.load(), System.currentTimeMillis()))
                Log.w(TAG, "Фоновая проверка: HTTP-путь не сработал: ${e.message}")
            }
            return
        } catch (e: IOException) {
            Log.d(TAG, "Фоновая проверка: нет связи с порталом (${e.shortReason()})")
            return
        }
        if (isStopped) return
        modeStore.save(HttpModePolicy.afterSuccess(modeStore.load()))

        SyncGate.exclusive<Unit> {
            // Пока шла сеть, могли выйти из аккаунта: после выхода ничего не пишем, иначе стёртые данные воскреснут
            if (isStopped || !creds.hasCredentials()) return@exclusive
            // Профиль берём сейчас, а не до запроса: если ребёнка переключили, processMain увидит несовпадение и ничего не запишет
            val key = children.profileKey()
            val sync = PortalDataSync(app, GradesRepository(app, key), SnapshotCache(app, key), PortalExtrasStore(app, key), children)
            val r = sync.processMain(result.mainHtml, 0, { }, result.lessons, result.historyFull)
            Log.d(TAG, "Фоновая проверка: страница обработана (${r.kind})")
        }
    }

    /** Раз в сутки: есть ли новая версия приложения. Про каждую версию уведомляем один раз. */
    private fun checkForUpdate(app: Context, bg: BackgroundSyncStore, now: Long) {
        if (!BackgroundSyncPolicy.shouldCheckUpdate(bg.lastUpdateCheckAt, now)) return
        bg.lastUpdateCheckAt = now
        val updater = UpdateChecker(app, HTTP)
        val done = CountDownLatch(1)
        updater.checkNow { done.countDown() } // колбэк приходит из потока OkHttp, ждём его здесь
        if (!done.await(CHECK_WAIT_SECONDS, TimeUnit.SECONDS)) return
        // Версия новее установленной, ссылка из доверенного репозитория и человек не нажал «не сейчас»
        val info = updater.pendingUpdate() ?: return
        if (!BackgroundSyncPolicy.shouldNotifyUpdate(info.versionCode, bg.lastNotifiedUpdate)) return
        if (UpdateNotifier.show(app, info)) bg.lastNotifiedUpdate = info.versionCode
    }

    private companion object {
        const val TAG = "AGENDA_DEBUG"
        const val CHECK_WAIT_SECONDS = 45L
        val HTTP: OkHttpClient by lazy { OkHttpClient() }
    }
}
