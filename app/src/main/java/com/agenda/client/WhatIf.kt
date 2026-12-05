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
 * «А что если»: как изменятся итог по предмету и общий средний, если получить такие текущие оценки и такую оценку
 * за тезу (чистый Kotlin). Оценки и теза считаются ВМЕСТЕ одним сценарием: «если получу 10 и 9 за тезу».
 *
 * «Сейчас» это то, что есть до сценария: текущие оценки выбранного предмета БЕЗ его тезы (её ещё нет, мы её
 * моделируем). У остальных предметов в «сейчас» и в «потом» одинаково учитываются их тезы, если они введены.
 * Общий = среднее из итогов по предметам, как в «Обзоре» и в целях. В данные ничего не записывается.
 */
object WhatIf {

    /** Столько гипотетических оценок за раз хватит с запасом, больше только захламит экран. */
    const val MAX_ADDED = 12

    /**
     * @param added гипотетические текущие оценки выбранного предмета (может быть пусто)
     * @param thesis гипотетическая оценка за тезу выбранного предмета; null: «без тезы»
     * @param theses тезы ДРУГИХ предметов по названию (запись самого предмета игнорируется: его тезу задаёт thesis)
     * @return строки «до → после» или null, если предмета нет среди предметов с оценками
     *
     * Строки:
     *  - без тезы: «Предмет» (средний);
     *  - с тезой: «Итог с тезой N» (было: средний, стало: итог сценария) и, если ещё и добавлены оценки,
     *    «Средний без тезы», чтобы было видно вклад самих оценок отдельно от тезы;
     *  - «Общий средний» (если у какого-то предмета есть теза, то «Общий средний с тезами»).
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
        val th = ThesisMath.normalize(thesis)

        fun thesisOf(s: SubjectScores): Int? = ThesisMath.normalize(theses[s.name])
        val others = data.filter { it !== target }

        val averageNow = target.scores.average()
        val averageThen = (target.scores + added).average()
        val finalThen = ThesisMath.finalGrade(averageThen, th)

        val othersValues = others.map { ThesisMath.finalGrade(it.scores.average(), thesisOf(it)) }
        val overallBefore = (othersValues + averageNow).average()
        val overallAfter = (othersValues + finalThen).average()

        val lines = mutableListOf<WhatIfLine>()
        if (th == null) {
            lines.add(WhatIfLine("Предмет", averageNow, averageThen))
        } else {
            lines.add(WhatIfLine("Итог с тезой $th", averageNow, finalThen))
            if (added.isNotEmpty()) lines.add(WhatIfLine("Средний без тезы", averageNow, averageThen))
        }
        val anyThesis = th != null || others.any { thesisOf(it) != null }
        lines.add(WhatIfLine(if (anyThesis) "Общий средний с тезами" else "Общий средний", overallBefore, overallAfter))
        return lines
    }

    /** «Если получить: 10, 9» (только оценки; пусто, если их нет). */
    fun addedText(added: List<Int>): String =
        if (added.isEmpty()) "" else "Если получить: " + added.joinToString(", ")

    /**
     * Фраза сценария над результатом: «Если получить: 10, 9», «Если по тезе 9»,
     * «Если получить: 10, 9 и по тезе 9». Пусто, когда ни оценок, ни тезы нет.
     */
    fun scenarioText(added: List<Int>, thesis: Int?): String {
        val th = ThesisMath.normalize(thesis) ?: return addedText(added)
        return if (added.isEmpty()) "Если по тезе $th"
        else "Если получить: ${added.joinToString(", ")} и по тезе $th"
    }
}
