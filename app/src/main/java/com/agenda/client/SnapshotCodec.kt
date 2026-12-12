package com.agenda.client

import org.json.JSONArray
import org.json.JSONObject

/**
 * Запись списка предметов в JSON и чтение обратно (кэш SnapshotCache). Вынесено из класса с Context,
 * чтобы формат проверялся обычными тестами: старые кэши без новых полей (даты, текстовые оценки, теза) обязаны читаться.
 */
object SnapshotCodec {

    fun encode(items: List<SubjectGrades>): String {
        val array = JSONArray()
        for (item in items) {
            val obj = JSONObject()
                .put("subject", item.subject)
                .put("scores", JSONArray(item.scores))
                .put("semester", item.semester)
                .put("media", item.media)
                .put("dates", JSONArray(item.dates.map { it ?: "" })) // "" = дата неизвестна
                .put("textMarks", JSONArray(item.textMarks.map { it.code }))
            // Оценка за тезу пишется, только если портал её отдал: в остальных записях поля нет
            ThesisMath.normalize(item.thesis)?.let { obj.put("thesis", it) }
            array.put(obj)
        }
        return array.toString()
    }

    /** Повреждённая или пустая запись: пустой список (лучше пусто, чем падение приложения). */
    fun decode(raw: String?): List<SubjectGrades> {
        if (raw == null) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val obj = array.getJSONObject(i)
                val scoresJson = obj.getJSONArray("scores")
                val datesJson = obj.optJSONArray("dates") // в старых кэшах поля нет
                val marksJson = obj.optJSONArray("textMarks") // и этого поля в старых кэшах нет
                SubjectGrades(
                    subject = obj.getString("subject"),
                    scores = (0 until scoresJson.length()).map { scoresJson.getInt(it) },
                    semester = obj.optString("semester", ""),
                    media = obj.optString("media", ""),
                    dates = if (datesJson == null) emptyList()
                    else (0 until datesJson.length()).map { datesJson.optString(it, "").ifEmpty { null } },
                    textMarks = if (marksJson == null) emptyList()
                    else (0 until marksJson.length()).mapNotNull { TextMark.fromCode(marksJson.optString(it, "")) },
                    thesis = if (obj.has("thesis")) ThesisMath.normalize(obj.optInt("thesis", 0)) else null // и теза: в старых кэшах её нет
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
