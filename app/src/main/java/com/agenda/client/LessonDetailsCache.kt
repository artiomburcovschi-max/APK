package com.agenda.client

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Загруженное «Detalii lecție» и когда оно было получено с портала (epoch мс). */
data class CachedDetails(val details: LessonDetails, val savedAt: Long)

/**
 * Куда складывать загруженные детали уроков. В приложении это файл на телефоне (LessonDetailsStore, свой у каждого
 * ребёнка), в тестах память. Ключ: «дата|номер урока|предмет».
 */
interface LessonDetailsStorage {
    fun get(key: String): CachedDetails?
    fun put(key: String, entry: CachedDetails)
    fun clear()
}

/** Хранилище в памяти: для тестов и как запасной вариант. */
class MemoryDetailsStorage : LessonDetailsStorage {
    private val map = HashMap<String, CachedDetails>()
    override fun get(key: String): CachedDetails? = map[key]
    override fun put(key: String, entry: CachedDetails) { map[key] = entry }
    override fun clear() = map.clear()
}

/** Сколько и как долго хранить, чтобы файл не рос бесконечно (чистый Kotlin). */
object DetailsCachePolicy {
    const val MAX_ENTRIES = 300
    const val MAX_AGE_MS = 120L * 24 * 3600_000

    /** Выбрасывает записи старше MAX_AGE_MS, а из оставшихся берёт MAX_ENTRIES самых свежих. */
    fun trim(
        entries: Map<String, CachedDetails>,
        now: Long,
        maxEntries: Int = MAX_ENTRIES,
        maxAgeMs: Long = MAX_AGE_MS
    ): Map<String, CachedDetails> {
        val alive = entries.filter { now - it.value.savedAt <= maxAgeMs } // записи «из будущего» оставляем: часы могли уйти
        if (alive.size <= maxEntries) return alive
        return alive.entries.sortedByDescending { it.value.savedAt }.take(maxEntries).associate { it.key to it.value }
    }
}

/** Подпись «когда это было загружено» для шторки урока. */
object DetailsAge {

    fun label(savedAt: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val age = now - savedAt
        if (age in 0 until 60_000) return "только что"
        if (age in 60_000 until 3600_000) return "${age / 60_000} мин назад"

        val time = format("HH:mm", savedAt, zone)
        val day = dayNumber(savedAt, zone)
        val today = dayNumber(now, zone)
        return when {
            age >= 0 && day == today -> "сегодня в $time"
            age >= 0 && day == today - 1 -> "вчера в $time"
            else -> format("dd.MM", savedAt, zone) + " в " + time
        }
    }

    private fun format(pattern: String, ms: Long, zone: TimeZone): String =
        SimpleDateFormat(pattern, Locale.US).also { it.timeZone = zone }.format(Date(ms))

    /** Номер календарного дня в нужном поясе: сравнение «сегодня / вчера» без путаницы с летним временем. */
    private fun dayNumber(ms: Long, zone: TimeZone): Long {
        val c = Calendar.getInstance(zone, Locale.US)
        c.timeInMillis = ms
        val y = c.get(Calendar.YEAR); val d = c.get(Calendar.DAY_OF_YEAR)
        return y * 400L + d
    }
}

/**
 * Файл с загруженными деталями в JSON (org.json есть и в Android, и в тестах). Чтение терпимое: битый файл или
 * неизвестная версия дают «пусто», а не вылет, плохая запись пропускается, остальные читаются.
 */
object LessonDetailsJson {
    const val VERSION = 1

    fun toJson(entries: Map<String, CachedDetails>): String {
        val items = JSONArray()
        for ((key, e) in entries) {
            val d = e.details
            items.put(
                JSONObject()
                    .put("k", key).put("at", e.savedAt)
                    .put("d", d.date).put("o", d.order).put("n", d.discipline)
                    .put("t", d.topic).put("m", d.teacherMessage).put("g", d.gradeText)
                    .put("h", d.homeworkText).put("hf", d.homeworkFor).put("hp", d.homeworkPostedRaw)
                    .put("ho", d.homeworkPostedOn).put("s", d.isSummative).put("th", d.isThesis)
                    .put("l", d.meetingLink)
            )
        }
        return JSONObject().put("v", VERSION).put("items", items).toString()
    }

    fun fromJson(text: String): Map<String, CachedDetails> {
        val result = LinkedHashMap<String, CachedDetails>()
        try {
            val root = JSONObject(text)
            if (root.optInt("v", 0) != VERSION) return emptyMap()
            val items = root.getJSONArray("items")
            for (i in 0 until items.length()) {
                try {
                    val o = items.getJSONObject(i)
                    val details = LessonDetails(
                        date = o.getString("d"), order = o.getInt("o"), discipline = o.getString("n"),
                        topic = o.getString("t"), teacherMessage = o.getString("m"), gradeText = o.getString("g"),
                        homeworkText = o.getString("h"), homeworkFor = nullable(o, "hf"),
                        homeworkPostedRaw = o.getString("hp"), homeworkPostedOn = nullable(o, "ho"),
                        isSummative = o.getBoolean("s"), isThesis = o.getBoolean("th"), meetingLink = nullable(o, "l")
                    )
                    result[o.getString("k")] = CachedDetails(details, o.getLong("at"))
                } catch (e: Exception) {
                    // одна испорченная запись не должна съедать остальные
                }
            }
        } catch (e: Exception) {
            return emptyMap()
        }
        return result
    }

    /** У org.json отсутствующее поле и null одно и то же; optString для них вернул бы строку «null», поэтому через isNull. */
    private fun nullable(o: JSONObject, name: String): String? = if (o.isNull(name)) null else o.getString(name)
}
