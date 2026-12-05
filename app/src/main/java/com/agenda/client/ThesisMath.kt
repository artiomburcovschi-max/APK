package com.agenda.client

/**
 * Оценка за сессию (теза) и итоговая оценка по предмету. Чистый Kotlin, без Android.
 *
 * Итог с тезой = среднее между текущим средним баллом и оценкой за тезу: (средний + теза) / 2.
 * Вес тезы лежит в одной константе [WEIGHT_PERCENT]: если правила школы другие, меняется только она.
 * Портал оценку за тезу в разобранных страницах не отдаёт, поэтому её вводит человек (см. ThesisStore):
 * либо уже выставленную, либо предполагаемую, чтобы посмотреть, что получится.
 */
object ThesisMath {

    /** Вес тезы в итоговой оценке, в процентах. 50 = «среднее между средним и тезой». */
    const val WEIGHT_PERCENT = 50

    /** Допустимые оценки за тезу (те же, что и у остальных оценок). */
    const val MIN_THESIS = GoalPlanner.MIN_GRADE
    const val MAX_THESIS = GoalPlanner.MAX_GRADE

    /** Теза должна быть целой оценкой от 1 до 10; всё остальное считаем «тезы нет». */
    fun normalize(thesis: Int?): Int? =
        thesis?.takeIf { it in GoalPlanner.MIN_GRADE..GoalPlanner.MAX_GRADE }

    /** «9» -> 9; пусто, дробь и мусор -> null (теза выставляется целой оценкой). */
    fun parse(text: CharSequence?): Int? = normalize(text?.toString()?.trim()?.toIntOrNull())

    /** Итог по предмету: без тезы это сам средний, с тезой взвешенное среднее. */
    fun finalGrade(average: Double, thesis: Int?): Double {
        val t = normalize(thesis) ?: return average
        return (average * (100 - WEIGHT_PERCENT) + t * WEIGHT_PERCENT.toDouble()) / 100.0
    }

    /**
     * Какой средний балл нужен (в сотых долях), чтобы итог с тезой оказался не ниже цели (тоже в сотых).
     * Из (1-w)*средний + w*теза >= цель следует средний >= (цель - w*теза)/(1-w); при w = 1/2 это 2*цель - теза.
     * Считаем в целых числах и округляем вверх, чтобы не терять цель на двоичной дроби. Результат может быть
     * ниже 100 (теза так велика, что хватит любого среднего) или выше 1000 (даже одни десятки не помогут).
     */
    fun requiredAverage100(target100: Long, thesis: Int): Long {
        val w = WEIGHT_PERCENT.toLong()
        val numerator = target100 * 100 - thesis * 100L * w // в десятитысячных долях
        return ceilDiv(numerator, 100 - w)
    }

    /** Деление с округлением вверх для любых знаков (у числителя бывает минус). */
    private fun ceilDiv(a: Long, b: Long): Long = -Math.floorDiv(-a, b)
}
