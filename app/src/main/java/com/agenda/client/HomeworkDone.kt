package com.agenda.client

import java.util.Locale

/** Сколько заданий в блоке «Скоро» всего и сколько ещё не сделано. */
data class HwProgress(val total: Int, val left: Int)

/**
 * Локальные отметки «Сделано» у домашних заданий (чистый Kotlin, без Android). Портал про них ничего не знает:
 * отметки живут только на телефоне (см. HomeworkDoneStore), у каждого ребёнка свои.
 *
 * Задание узнаём по ключу «дата|предмет|хэш текста». Хэш берётся от текста без учёта регистра и лишних пробелов,
 * поэтому отметка переживает перезагрузку данных, а если учитель изменил текст задания, это уже новое задание
 * без отметки (выполненное по старому тексту нельзя считать выполненным по новому).
 */
object HomeworkDoneLogic {

    /** Отметки старше этого срока (по дате задания) забываем: «Последние 14 дней» они уже не нужны. */
    const val KEEP_DAYS = 60

    private const val FNV_OFFSET = -3750763034362895579L // 0xcbf29ce484222325
    private const val FNV_PRIME = 1099511628211L

    fun key(date: String, subject: String, text: String): String =
        date.trim() + "|" + normalize(subject) + "|" + textHash(text)

    fun isDone(done: Set<String>, key: String): Boolean = key in done

    /** Новый набор с отметкой или без неё; исходный не меняется. */
    fun with(done: Set<String>, key: String, isDone: Boolean): Set<String> =
        if (isDone) done + key else done - key

    /** Выбрасывает отметки к заданиям старше [keepDays] дней и с непонятной датой. */
    fun prune(done: Set<String>, todayIso: String, keepDays: Int = KEEP_DAYS): Set<String> {
        val cutoff = PortalMerge.shiftIso(todayIso, -keepDays) ?: return done
        return done.filter { key ->
            val date = key.substringBefore('|')
            date.length == 10 && date >= cutoff
        }.toSet()
    }

    /** Сколько заданий в блоке «Скоро» (сегодня и позже) и сколько из них ещё не сделано. */
    fun progress(rows: List<HwRow>, done: Set<String>): HwProgress {
        var inSoon = false
        var total = 0
        var left = 0
        for (row in rows) {
            when (row) {
                is HwRow.Section -> inSoon = row.title == HomeworkLogic.SECTION_SOON
                is HwRow.Item -> if (inSoon) {
                    total++
                    if (!isDone(done, key(row.date, row.subject, row.text))) left++
                }
                is HwRow.DateHeader -> Unit
            }
        }
        return HwProgress(total, left)
    }

    /** «Осталось сделать: 3 из 8», «Всё сделано» или null, если ближайших заданий нет. */
    fun progressLine(p: HwProgress): String? = when {
        p.total == 0 -> null
        p.left == 0 -> "Всё сделано"
        else -> "Осталось сделать: ${p.left} из ${p.total}"
    }

    private fun normalize(s: String): String = s.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    /** FNV-1a, 64 бита, по UTF-8 нормализованного текста; 16 шестнадцатеричных знаков. Стабилен между запусками и версиями Java. */
    private fun textHash(text: String): String {
        var h = FNV_OFFSET
        for (b in normalize(text).toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toLong() and 0xff)
            h *= FNV_PRIME
        }
        return java.lang.Long.toHexString(h).padStart(16, '0')
    }
}
