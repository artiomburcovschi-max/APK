package com.agenda.client

/** Одно задание для блока «Домашка» на главной. dayTitle: «Понедельник, 05.10.2026», date: «2026-10-05». */
data class HomeHw(val dayTitle: String, val subject: String, val text: String, val date: String = "") {
    /** Ключ для отметки «Сделано» (см. HomeworkDoneLogic). */
    val doneKey: String get() = HomeworkDoneLogic.key(date, subject, text)
}

/** Что показывает экран «Главная» (чистая логика, проверяется JUnit). */
object HomeLogic {

    const val MAX_RECENT = 5
    const val MAX_HOMEWORK = 4

    /** Последние оценки для главной: лента уже отсортирована от новых к старым, берём начало. */
    fun recentToShow(feed: List<FeedItem>, max: Int = MAX_RECENT): List<FeedItem> = feed.take(max)

    /**
     * Ближайшие задания: сегодняшние и будущие, по дням от ближайшего. Берём те же задания, что и экран «Домашка»
     * (без повторов, из календаря и из списка заданий), только без блока «Последние дни»: на главной нужно то, что ещё предстоит.
     *
     * Невыполненные идут первыми (по порядку дней), выполненные в конце: так в ограниченном блоке видно, что ещё осталось
     * сделать, а отмеченное не вытесняет несделанное. Отмеченные при этом остаются на виду, если есть место.
     */
    fun homeworkSoon(
        extras: PortalExtras,
        todayIso: String,
        max: Int = MAX_HOMEWORK,
        done: Set<String> = emptySet()
    ): List<HomeHw> {
        val rows = HomeworkLogic.rows(extras, todayIso, pastDays = 0)
        var day = ""
        val all = mutableListOf<HomeHw>()
        for (row in rows) {
            when (row) {
                is HwRow.DateHeader -> day = row.title
                is HwRow.Item -> all.add(HomeHw(day, row.subject, row.text, row.date))
                is HwRow.Section -> Unit
            }
        }
        val (finished, open) = all.partition { HomeworkDoneLogic.isDone(done, it.doneKey) }
        return (open + finished).take(max)
    }
}
