package com.agenda.client

/**
 * average: средний балл предмета; если есть теза, то уже ИТОГ с ней (ThesisMath.finalGrade), а rawAverage это средний без неё.
 * thesis: оценка за тезу, учтённая в average, или null.
 */
data class SubjectAverage(val subject: String, val average: Double, val count: Int, val thesis: Int? = null, val rawAverage: Double = average)
data class DatedGrade(val date: String, val subject: String, val score: Int)
data class TrendPoint(val date: String, val value: Double)

/** Чистая логика аналитики (без Android): средние и динамика. */
object Stats {

    /**
     * Среднее по каждому предмету (предметы без оценок пропускаем).
     * thesisOf: оценка за тезу предмета (с портала или введённая вручную) или null. С тезой в average идёт итог
     * по ThesisMath.finalGrade, а средний без неё остаётся в rawAverage.
     */
    fun subjectAverages(items: List<SubjectGrades>, thesisOf: (SubjectGrades) -> Int? = { null }): List<SubjectAverage> =
        items.filter { it.scores.isNotEmpty() }.map {
            val raw = it.scores.average()
            val thesis = ThesisMath.normalize(thesisOf(it))
            SubjectAverage(it.subject, ThesisMath.finalGrade(raw, thesis), it.scores.size, thesis, raw)
        }

    /**
     * Общий средний балл = среднее из средних по предметам: каждый предмет весит одинаково,
     * независимо от того, сколько по нему оценок.
     */
    fun overall(subjects: List<SubjectAverage>): Double? =
        if (subjects.isEmpty()) null else subjects.map { it.average }.average()

    /** Оценки с известной датой, от старых к новым. */
    fun datedGrades(items: List<SubjectGrades>): List<DatedGrade> {
        val result = mutableListOf<DatedGrade>()
        for (item in items) {
            item.scores.forEachIndexed { i, score ->
                val date = item.dates.getOrNull(i)
                if (date != null) result.add(DatedGrade(date, item.subject, score))
            }
        }
        return result.sortedBy { it.date } // сортировка стабильная: порядок в один день сохраняется
    }

    /** Общий средний после каждой оценки (считаем только по оценкам с датой). */
    fun runningOverall(dated: List<DatedGrade>): List<TrendPoint> {
        val totals = LinkedHashMap<String, Pair<Int, Int>>() // предмет -> (сумма, количество)
        val points = mutableListOf<TrendPoint>()
        for (g in dated) {
            val (sum, count) = totals[g.subject] ?: (0 to 0)
            totals[g.subject] = (sum + g.score) to (count + 1)
            val means = totals.values.map { it.first.toDouble() / it.second }
            points.add(TrendPoint(g.date, means.average()))
        }
        return points
    }
}
