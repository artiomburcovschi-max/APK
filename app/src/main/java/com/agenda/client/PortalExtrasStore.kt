package com.agenda.client

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Хранит PortalExtras (уроки, ДЗ, учителей, пропуски) одним файлом extras.json в личной папке приложения.
 * Файл не попадает в облачную копию Android (см. backup_rules) и стирается при смене аккаунта.
 * Запись через временный файл: если телефон выключится посреди записи, прежний файл останется целым.
 */
class PortalExtrasStore(context: Context, profile: String = "") {

    private val appContext = context.applicationContext

    // Когда последний раз загружали полную историю (все месяцы семестра): от этого зависит, листать ли прошлые месяцы
    private val meta = appContext.getSharedPreferences(
        if (profile.isEmpty()) "extras_meta" else "extras_meta_$profile", Context.MODE_PRIVATE
    )

    // у ребёнка без суффикса прежнее имя файла: старые данные не теряются
    private val file = File(context.filesDir, if (profile.isEmpty()) "extras.json" else "extras_$profile.json")

    @Synchronized
    fun load(): PortalExtras {
        if (!file.exists()) return PortalExtras()
        return try {
            PortalJson.fromJson(file.readText(Charsets.UTF_8)) ?: PortalExtras()
        } catch (e: Exception) {
            Log.e("AGENDA_DEBUG", "Не удалось прочитать extras.json: ${e.message}")
            PortalExtras()
        }
    }

    @Synchronized
    fun save(extras: PortalExtras) {
        try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(PortalJson.toJson(extras), Charsets.UTF_8)
            if (!tmp.renameTo(file)) { // на редких файловых системах rename поверх существующего не проходит
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            Log.e("AGENDA_DEBUG", "Не удалось сохранить extras.json: ${e.message}")
            return
        }
        LessonWidget.refreshAll(appContext) // свежие уроки: виджет перерисовывается сразу, а не по таймеру
        LessonNotifier.refresh(appContext)  // и уведомление «Урок сейчас»
    }

    /** Время (epoch мс) последней полной загрузки истории; 0, если её ещё не было (см. RefreshHistory). */
    fun historyFullAt(): Long = meta.getLong("history_full_at", 0L)

    fun markHistoryFull(at: Long) {
        meta.edit().putLong("history_full_at", at).apply()
    }

    @Synchronized
    fun clear() {
        meta.edit().clear().apply()
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
        LessonWidget.refreshAll(appContext) // после выхода из аккаунта уроки не должны висеть на рабочем столе
        LessonNotifier.refresh(appContext)  // и в уведомлении
    }
}
