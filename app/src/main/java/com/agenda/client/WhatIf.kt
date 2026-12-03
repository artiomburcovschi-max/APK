package com.agenda.client

import java.util.Locale

/** До и после для одного показателя: среднего предмета или общего среднего. */
data class WhatIfLine(val label: String, val before: Double, val after: Double) {
    val delta: Double get() = after - before

    val tone: Tone
        get() = when {
            delta >= 0.005 -> Tone.GOOD
            delta <= -0.005 -> Tone.BAD
            else -> Tone.NEUTRAL
        }

    /** «+0.25», «-0.06» или «без изменений» (если разница меньше сотой). */
    val deltaText: String
        get() = if (tone == Tone.NEUTRAL) "без изменений" else String.format(Locale.US, "%+.2f", delta)

    val text: String
        get() = String.format(Locale.US, "%s: %.2f → %.2f", label, before, after)
}

/**
 * «А что если»: как изменятся средний предмета и общий средний, если получить такие оценки (чистый Kotlin).
 * Общий = среднее из средних по предметам, как в «Обзоре» и в целях; если у предметов введена теза, то из итогов
 * с тезой. Тезу можно подставить и до выставления: так видно, что она сделает с итогом. В данные ничего не записывается.
 */
object WhatIf {

    /** Столько гипотетических оценок за раз хватит с запасом, больше только захламит экран. */
    const val MAX_ADDED = 12

    /**
     * @param thesis оценка за тезу выбранного предмета (выставленная или предполагаемая) или null
     * @param theses оценки за тезу других предметов по названию: общий средний считается по итогам с тезой
     * subject не нашли среди предметов: null.
     *
     * Строки: средний предмета; если есть теза, итог предмета с тезой; общий средний (среднее из итогов
     * по предметам, у предметов с тезой с её учётом).
     */
    fun compute(
        subjects: List<SubjectScores>,
        subject: String,
        added: List<Int>,
        thesis: Int? = null,
        theses: Map<String, Int> = emptyMap()
    ): List<WhatIfLine>? {
        val data = subjects.filter { it.scores.isNotEmpty() }
        val target = data.firstOrNull { it.name == subject } ?: return null
        val targetThesis = ThesisMath.normalize(thesis) ?: ThesisMath.normalize(theses[subject])

        fun thesisOf(s: SubjectScores): Int? = if (s === target) targetThesis else ThesisMath.normalize(theses[s.name])
        fun value(s: SubjectScores, scores: List<Int>) = ThesisMath.finalGrade(scores.average(), thesisOf(s))

        val subjectBefore = target.scores.average()
        val subjectAfter = (target.scores + added).average()
        val overallBefore = data.map { value(it, it.scores) }.average()
        val overallAfter = data.map { if (it === target) value(it, it.scores + added) else value(it, it.scores) }.average()

        val lines = mutableListOf(WhatIfLine("Предмет", subjectBefore, subjectAfter))
        if (targetThesis != null) {
            lines.add(
                WhatIfLine(
                    "Итог с тезой $targetThesis",
                    ThesisMath.finalGrade(subjectBefore, targetThesis),
                    ThesisMath.finalGrade(subjectAfter, targetThesis)
                )
            )
        }
        val anyThesis = targetThesis != null || data.any { thesisOf(it) != null }
        lines.add(WhatIfLine(if (anyThesis) "Общий средний с тезами" else "Общий средний", overallBefore, overallAfter))
        return lines
    }

    /** «Добавлено: 10, 9». */
    fun addedText(added: List<Int>): String =
        if (added.isEmpty()) "" else "Если получить: " + added.joinToString(", ")
}
