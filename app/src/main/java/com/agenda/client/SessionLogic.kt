package com.agenda.client

import java.util.Locale

data class ThesisValue(val value: Int, val fromPortal: Boolean)

/** Одна строка вкладки «Сессия»: предмет, средний без тезы, теза и итог (без тезы итог равен среднему). */
data class SessionRow(
    val subject: String,
    val semester: String,
    val average: Double,
    val count: Int,
    val thesis: ThesisValue?,
    val finalGrade: Double
)

/** Итоги вкладки «Сессия»: сколько предметов, у скольких есть теза и общий средний без тез и с ними. */
data class SessionSummary(val subjects: Int, val withThesis: Int, val overallWithout: Double?, val overallFinal: Double?)


object SessionLogic {

    fun resolve(portal: Int?, manual: Int?): ThesisValue? {
        ThesisMath.normalize(portal)?.let { return ThesisValue(it, true) }
        return ThesisMath.normalize(manual)?.let { ThesisValue(it, false) }
    }

    fun thesisOf(item: SubjectGrades, manual: Map<String, Int>): ThesisValue? =
        resolve(item.thesis, manual[ThesisKeys.of(item.semester, item.subject)])

    fun rows(items: List<SubjectGrades>, manual: Map<String, Int>): List<SessionRow> =
        items.filter { it.scores.isNotEmpty() }.map {
            val average = it.scores.average()
            val thesis = thesisOf(it, manual)
            SessionRow(it.subject, it.semester, average, it.scores.size, thesis, ThesisMath.finalGrade(average, thesis?.value))
        }

    fun summary(rows: List<SessionRow>): SessionSummary = SessionSummary(
        subjects = rows.size,
        withThesis = rows.count { it.thesis != null },
        overallWithout = if (rows.isEmpty()) null else rows.map { it.average }.average(),
        overallFinal = if (rows.isEmpty()) null else rows.map { it.finalGrade }.average()
    )

    private fun f(x: Double) = String.format(Locale.US, "%.2f", x)

    fun numbersLine(row: SessionRow): String {
        val t = row.thesis ?: return "Средний ${f(row.average)} · Сессии нет"
        return "Средний ${f(row.average)} · Сессия ${t.value}${if (t.fromPortal) " (портал)" else ""} · Итог ${f(row.finalGrade)}"
    }

    fun pillText(thesis: ThesisValue?): String = if (thesis == null) "Сессия +" else "Сессия: ${thesis.value}"

    fun summaryText(s: SessionSummary): String {
        if (s.subjects == 0) return "Пока нет оценок по предметам."
        val head = "Сессия выставлена по ${s.withThesis} из ${s.subjects} предметов"
        val overall = s.overallFinal ?: return head
        return if (s.withThesis == 0) head + "\nОбщий средний: ${f(overall)}"
        else head + "\nОбщий средний с сесиями: ${f(overall)} (без них ${f(s.overallWithout ?: overall)})"
    }

    // ----- выбор тезы в окне: «Без тезы», 1..10 -----

    /** Подписи пунктов выбора: первая «Без тезы», дальше оценки по возрастанию. */
    fun choiceLabels(): List<String> =
        listOf("Без Сессии") + (ThesisMath.MIN_THESIS..ThesisMath.MAX_THESIS).map { it.toString() }

    /** Какой пункт отмечен для текущей тезы (нет тезы: 0). */
    fun checkedIndex(thesis: Int?): Int {
        val t = ThesisMath.normalize(thesis) ?: return 0
        return t - ThesisMath.MIN_THESIS + 1
    }

    /** Оценка за тезу по номеру выбранного пункта; 0 это «Без тезы», вне диапазона тоже null. */
    fun thesisFromChoice(index: Int): Int? =
        if (index <= 0) null else ThesisMath.normalize(index - 1 + ThesisMath.MIN_THESIS)
}
