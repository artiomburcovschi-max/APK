package com.agenda.client

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Оффлайн-кэш «Detalii lecție»: загруженные детали уроков одного ребёнка лежат в личной папке приложения
 * (lesson_details/details[_ребёнок].json) вместе со временем загрузки. Папка не попадает в облачную копию
 * (см. backup_rules) и стирается при выходе из аккаунта. Запись через временный файл, как у PortalExtrasStore.
 * Хранится не больше DetailsCachePolicy.MAX_ENTRIES самых свежих записей, старше 120 дней выбрасываем.
 */
class LessonDetailsStore(context: Context, profile: String = "") : LessonDetailsStorage {

    private val dir = File(context.applicationContext.filesDir, DIR_NAME)
    private val file = File(dir, if (profile.isEmpty()) "details.json" else "details_$profile.json")
    private var entries: Map<String, CachedDetails>? = null // читаем файл один раз, дальше держим в памяти

    @Synchronized
    private fun loaded(): Map<String, CachedDetails> {
        entries?.let { return it }
        val read = try {
            if (file.exists()) LessonDetailsJson.fromJson(file.readText(Charsets.UTF_8)) else emptyMap()
        } catch (e: Exception) {
            Log.e(TAG, "Не удалось прочитать кэш деталей уроков: ${e.message}")
            emptyMap()
        }
        entries = read
        return read
    }

    @Synchronized
    override fun get(key: String): CachedDetails? = loaded()[key]

    @Synchronized
    override fun put(key: String, entry: CachedDetails) {
        val next = DetailsCachePolicy.trim(loaded() + (key to entry), System.currentTimeMillis())
        entries = next
        try {
            dir.mkdirs()
            val tmp = File(dir, file.name + ".tmp")
            tmp.writeText(LessonDetailsJson.toJson(next), Charsets.UTF_8)
            if (!tmp.renameTo(file)) { // на редких файловых системах rename поверх существующего не проходит
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Не удалось сохранить кэш деталей уроков: ${e.message}") // в памяти запись осталась
        }
    }

    @Synchronized
    override fun clear() {
        entries = emptyMap()
        file.delete()
        File(dir, file.name + ".tmp").delete()
    }

    companion object {
        const val DIR_NAME = "lesson_details"
        private const val TAG = "LessonDetailsStore"
    }
}
