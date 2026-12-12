package com.agenda.client


/** Ключ тезы «семестр|предмет»: одинаков в ThesisStore и в картах, которые собирает экран (чистый Kotlin, чтобы его видели тесты). */
object ThesisKeys {
    fun of(semester: String, subject: String): String = "$semester|$subject"
}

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


    fun requiredAverage100(target100: Long, thesis: Int): Long {
        val w = WEIGHT_PERCENT.toLong()
        val numerator = target100 * 100 - thesis * 100L * w // в десятитысячных долях
        return ceilDiv(numerator, 100 - w)
    }

    /** Деление с округлением вверх для любых знаков (у числителя бывает минус). */
    private fun ceilDiv(a: Long, b: Long): Long = -Math.floorDiv(-a, b)
}
