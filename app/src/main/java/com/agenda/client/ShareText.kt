package com.agenda.client

/** Текст, которым делятся приложением: коротко, с ссылкой на сайт (под тестами). */
object ShareText {
    const val APP_NAME = "WatchYourGrade"
    const val SITE_URL = "https://artiomburcovschi-max.github.io/grades-site/index.html"

    fun message(): String = "Смотрю оценки, расписание и домашку в приложении $APP_NAME. Скачать: $SITE_URL"

    /**
     * Оценки текстом для буфера обмена и «Поделиться»: по семестрам, у каждого предмета оценки и среднее,
     * в конце семестра общий средний. Дескрипторные предметы показываем, но в средний не считаем (как в приложении);
     * текстовые оценки входят в средние только при includeTextMarks (настройка, по умолчанию выключена).
     */
    fun grades(items: List<SubjectGrades>, includeTextMarks: Boolean = false): String {
        val withData = items.filter { it.scores.isNotEmpty() || it.textMarks.isNotEmpty() }
        if (withData.isEmpty()) return "Оценок пока нет"
        val lines = mutableListOf("Оценки · $APP_NAME")
        for ((semester, list) in withData.groupBy { it.semester }) {
            lines.add("")
            lines.add(semester.ifEmpty { "Семестр" })
            for (item in list) lines.add("• " + subjectLine(item, includeTextMarks))
            val averages = Stats.subjectAverages(TextMarks.withMarks(Descriptors.marksOnly(list), includeTextMarks))
            Stats.overall(averages)?.let { lines.add(String.format(java.util.Locale.US, "Общий средний: %.2f", it)) }
        }
        return lines.joinToString("\n")
    }

    private fun subjectLine(item: SubjectGrades, includeTextMarks: Boolean): String {
        if (Descriptors.isDescriptorSubject(item)) {
            return item.subject + ": " + item.scores.joinToString(", ") + " (дескрипторы, не входят в средний)"
        }
        val shown = item.scores.map { it.toString() } + item.textMarks.map { it.label }
        val base = item.subject + ": " + shown.joinToString(", ")
        // среднее только по тому, что реально считается: числа, а слова лишь при включённой настройке
        val counted = TextMarks.effectiveScores(item, includeTextMarks)
        return if (counted.isEmpty()) base else base + String.format(java.util.Locale.US, " — среднее %.2f", counted.average())
    }
}
