package com.agenda.client

import android.content.Context

/**
 * Кэш последнего удачного результата: список предметов (вместе с датами оценок) для мгновенного
 * показа при открытии приложения, плюс время последней успешной загрузки и последней попытки.
 */
class SnapshotCache(context: Context, profile: String = "") {

    private val prefs = context.applicationContext
        .getSharedPreferences(if (profile.isEmpty()) PREFS_NAME else PREFS_NAME + "_" + profile, Context.MODE_PRIVATE)

    /** Время последней ПОПЫТКИ зайти на портал (для RefreshPolicy). */
    var lastAttemptAt: Long
        get() = prefs.getLong("attempt_at", 0L)
        set(value) { prefs.edit().putLong("attempt_at", value).apply() }

    /** Время последней УСПЕШНОЙ загрузки (для подписи "Данные от ..."). */
    val lastSuccessAt: Long
        get() = prefs.getLong("success_at", 0L)

    /** Стирает кэш и отметки времени (при смене аккаунта). */
    fun clear() {
        prefs.edit().clear().apply()
    }

    fun save(items: List<SubjectGrades>, now: Long) {
        // одной записью: время и данные не рассинхронизируются
        prefs.edit().putString("data", SnapshotCodec.encode(items)).putLong("success_at", now).apply()
    }

    fun load(): List<SubjectGrades> = SnapshotCodec.decode(prefs.getString("data", null))

    companion object {
        const val PREFS_NAME = "snapshot"   // файл snapshot.xml (его же исключаем из бэкапа)
    }
}
