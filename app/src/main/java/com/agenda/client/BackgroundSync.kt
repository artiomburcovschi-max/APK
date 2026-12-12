package com.agenda.client

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Постановка и отмена фоновой проверки (WorkManager). Что и когда проверять, решает BackgroundSyncPolicy,
 * саму проверку делает BackgroundSyncWorker. Задача одна на приложение (уникальное имя), поэтому повторные
 * постановки не плодят копии.
 */
object BackgroundSync {
    const val WORK_NAME = "grade_background_sync"
    private const val TAG = "AGENDA_DEBUG"

    /**
     * Поставить периодическую задачу: раз в ~2 часа, только при подключённом интернете.
     * replace = true (человек сам включил переключатель): UPDATE, то есть новые параметры подменяют старые, расписание не сбрасывается.
     * replace = false (при запуске приложения): KEEP, уже стоящая задача остаётся как есть и её отсчёт не сбивается.
     */
    fun schedule(context: Context, replace: Boolean) {
        try {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val request = PeriodicWorkRequest.Builder(
                BackgroundSyncWorker::class.java,
                BackgroundSyncPolicy.INTERVAL_MINUTES, TimeUnit.MINUTES,
                BackgroundSyncPolicy.FLEX_MINUTES, TimeUnit.MINUTES
            ).setConstraints(constraints).build()
            val policy = if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(WORK_NAME, policy, request)
        } catch (e: Exception) {
            // Фоновая проверка необязательна: сбой планировщика не должен ронять экран настроек
            Log.e(TAG, "Не удалось поставить фоновую проверку: ${e.javaClass.simpleName}")
        }
    }

    /** Снять задачу (уведомления выключили или вышли из аккаунта). Уже идущий запуск завершится сам и ничего не запишет (см. воркер). */
    fun cancel(context: Context) {
        try {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
        } catch (e: Exception) {
            Log.e(TAG, "Не удалось снять фоновую проверку: ${e.javaClass.simpleName}")
        }
    }

    /** При запуске приложения с сохранённым входом: если уведомления включены, задача должна стоять (после обновления, очистки данных WorkManager и т.п.). */
    fun ensure(context: Context) {
        if (GradeNotifier.isEnabled(context)) schedule(context, replace = false)
    }
}

/**
 * Служебные отметки фоновой проверки (SharedPreferences "bg_sync"). Данных ребёнка здесь нет:
 * только время запусков, версия приложения, про которую уже сообщали, и признак «портал отклонил пароль».
 */
class BackgroundSyncStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("bg_sync", Context.MODE_PRIVATE)

    /** Когда фоновая проверка последний раз пыталась зайти на портал (время ставится до запроса). */
    var lastAttemptAt: Long
        get() = prefs.getLong("attempt_at", 0L)
        set(value) { prefs.edit().putLong("attempt_at", value).apply() }

    var lastUpdateCheckAt: Long
        get() = prefs.getLong("update_check_at", 0L)
        set(value) { prefs.edit().putLong("update_check_at", value).apply() }

    /** Код версии, про которую уже показали уведомление «Доступна новая версия». */
    var lastNotifiedUpdate: Int
        get() = prefs.getInt("notified_update", 0)
        set(value) { prefs.edit().putInt("notified_update", value).apply() }

    /**
     * Портал отклонил пароль, сохранённый в момент savedAt (CredentialStore.savedAt). Пока пароль не пересохранён
     * (savedAt другой), в фоне на портал не заходим: повторные неверные входы могут заблокировать учётную запись.
     */
    fun markRejected(savedAt: Long) {
        prefs.edit().putLong("rejected_for", savedAt).apply()
    }

    fun isRejected(savedAt: Long): Boolean = prefs.contains("rejected_for") && prefs.getLong("rejected_for", 0L) == savedAt

    /** Смена аккаунта: отметки, привязанные к прежнему входу, больше не нужны. */
    fun forgetAccount() {
        prefs.edit().remove("rejected_for").remove("attempt_at").apply()
    }
}
