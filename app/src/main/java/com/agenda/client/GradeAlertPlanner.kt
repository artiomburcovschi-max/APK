package com.agenda.client

/** Что изменилось в пропусках между двумя загрузками портала. */
data class AbsenceChange(
    /** Пропуски из подробного списка, которых раньше не было (список мог ещё не дорисоваться, поэтому может быть пустым). */
    val newEntries: List<AbsenceEntry>,
    /** На сколько изменилось общее число пропусков по сводке (может быть 0 или меньше, если поменялся только статус). */
    val totalDelta: Int?
)

/** Готовое уведомление: заголовок и текст. Чьё это уведомление (имя ребёнка), добавляет GradeNotifier. */
data class GradeAlert(val title: String, val text: String)

/**
 * Что показать в уведомлении после обновления данных: новые оценки и пропуски (чистый Kotlin, без Android).
 * Первая загрузка (пустая история) уведомлений не даёт: всё, что уже было на портале, не «новое».
 */
object GradeAlertPlanner {

    /** Сколько оценок или пропусков перечислять в тексте, остальные «и ещё N». */
    const val MAX_LISTED = 3

    /**
     * Сравнивает пропуски до и после. null: ничего не изменилось или сравнивать не с чем (первая загрузка).
     *
     * Если есть сводка по семестрам, судим по ней: она надёжна всегда, а подробный список рисуется позже
     * и мог просто «доехать» (тогда его записи не новые пропуски, а ранее не загруженные).
     * Подробный список используем только для описания и как запасной вариант, когда сводки нет.
     */
    fun absenceChange(old: AbsenceData?, new: AbsenceData?): AbsenceChange? {
        if (old == null || new == null) return null
        val oldKeys = old.entries.map { entryKey(it) }.toSet()
        val fresh = new.entries.filter { entryKey(it) !in oldKeys }

        val haveSummaries = (old.semester1 != null || old.semester2 != null) &&
            (new.semester1 != null || new.semester2 != null)
        if (!haveSummaries) {
            return if (fresh.isEmpty()) null else AbsenceChange(fresh, null)
        }
        if (old.semester1 == new.semester1 && old.semester2 == new.semester2) return null
        return AbsenceChange(fresh, totalOf(new) - totalOf(old))
    }

    /** Собирает уведомление из изменений оценок и пропусков; null, если сообщать не о чем. */
    fun plan(changes: List<GradeChange>, absences: AbsenceChange?): GradeAlert? {
        val grades = gradePart(changes)
        val abs = absences?.let { absencePart(it) }
        return when {
            grades != null && abs != null ->
                GradeAlert("Новые оценки и пропуски", grades.title + ". " + abs.title)
            grades != null -> grades
            abs != null -> abs
            else -> null
        }
    }

    // ---------- оценки ----------

    private fun gradePart(changes: List<GradeChange>): GradeAlert? {
        val added = changes.filter { it.type == ChangeType.ADDED && it.newScore != null }
        if (added.isNotEmpty()) return addedAlert(added)

        val modified = changes.filter { it.type == ChangeType.MODIFIED && it.oldScore != null && it.newScore != null }
        if (modified.isEmpty()) return null // удаление оценки уведомления не заслуживает
        val first = modified.first()
        return if (modified.size == 1) {
            GradeAlert(
                "${first.subject}: оценка исправлена",
                "${first.oldScore} → ${first.newScore}"
            )
        } else {
            GradeAlert("Исправлены оценки: ${modified.size}", listed(modified.map { "${it.subject}: ${it.oldScore} → ${it.newScore}" }))
        }
    }

    private fun addedAlert(added: List<GradeChange>): GradeAlert {
        val bySubject = LinkedHashMap<String, MutableList<Int>>()
        for (c in added) bySubject.getOrPut(c.subject) { mutableListOf() }.add(c.newScore!!)

        if (bySubject.size == 1) {
            val (subject, scores) = bySubject.entries.first()
            return if (scores.size == 1) {
                GradeAlert("$subject: новая оценка ${scores[0]}", "Нажми, чтобы открыть оценки")
            } else {
                GradeAlert("$subject: новые оценки ${scores.joinToString(", ")}", "Нажми, чтобы открыть оценки")
            }
        }
        return GradeAlert(
            "Новые оценки: ${added.size}",
            listed(bySubject.map { (subject, scores) -> "$subject: ${scores.joinToString(", ")}" })
        )
    }

    // ---------- пропуски ----------

    private fun absencePart(change: AbsenceChange): GradeAlert {
        val fresh = change.newEntries
        if (fresh.isNotEmpty()) {
            val title = if (fresh.size == 1) "Новый пропуск" else "Новые пропуски: ${fresh.size}"
            return GradeAlert(title, listed(fresh.map { "${it.subject}, ${it.lessonNo} урок, ${shortDate(it.date)}" }))
        }
        val delta = change.totalDelta
        val text = when {
            delta != null && delta > 0 -> "Пропусков стало больше на $delta"
            delta != null && delta < 0 -> "Пропусков стало меньше на ${-delta}"
            else -> "Изменилась сводка пропусков"
        }
        return GradeAlert("Обновление пропусков", text)
    }

    // ---------- мелочи ----------

    private fun entryKey(e: AbsenceEntry) = Triple(e.date, e.lessonNo, e.subject)

    private fun totalOf(a: AbsenceData): Int = (a.semester1?.total ?: 0) + (a.semester2?.total ?: 0)

    /** «Математика: 9; Физика: 8; Химия: 10 и ещё 2». */
    private fun listed(items: List<String>): String {
        val shown = items.take(MAX_LISTED).joinToString("; ")
        val rest = items.size - MAX_LISTED
        return if (rest > 0) "$shown и ещё $rest" else shown
    }

    /** «2026-11-04» -> «04.11»; что-то непонятное возвращаем как есть. */
    internal fun shortDate(iso: String): String {
        val p = iso.split("-")
        return if (p.size == 3 && p[1].length == 2 && p[2].length == 2) "${p[2]}.${p[1]}" else iso
    }
}
