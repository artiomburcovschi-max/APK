package com.agenda.client

/**
 * Сколько прошлых месяцев календаря листать при обновлении (чистый Kotlin). Раньше скрипт каждый раз листал до 4 месяцев
 * назад, и обновление затягивалось на десятки секунд. Прошлые месяцы почти не меняются, поэтому полную историю
 * грузим при первом входе и раз в несколько дней (или по кнопке «Полное обновление»), а обычное обновление берёт
 * только текущий месяц. Первые дни месяца дополнительно берём прошлый месяц: там ещё правят задания и пропуски.
 */
object RefreshHistory {
    /** Сколько месяцев назад листаем при полном обновлении (столько и было раньше). */
    const val FULL_STEPS = 4

    /** Как часто повторять полное обновление истории. */
    const val FULL_EVERY_MS = 3L * 24 * 3600_000

    /** До какого числа месяца включительно подтягиваем и прошлый месяц. */
    const val EARLY_MONTH_DAYS = 7

    /**
     * @param lessons уроки, уже сохранённые на телефоне
     * @param todayIso сегодня, «yyyy-MM-dd»
     * @param lastFullAt когда последний раз успешно загружали полную историю (epoch мс; 0, если ещё не загружали)
     * @param forceFull человек сам попросил полное обновление
     * @return 0 только текущий месяц, 1 ещё и прошлый, FULL_STEPS вся история семестра
     */
    fun stepsFor(lessons: List<Lesson>, todayIso: String, lastFullAt: Long, nowMs: Long, forceFull: Boolean = false): Int {
        if (forceFull) return FULL_STEPS
        if (todayIso.length != 10) return FULL_STEPS // не поняли дату: безопаснее взять всё

        val monthStart = todayIso.take(7) + "-01"
        val hasPastMonths = lessons.any { it.date < monthStart }
        if (!hasPastMonths) return FULL_STEPS // первый вход или прошлые месяцы ещё не загружались

        // Время последней полной загрузки неизвестно (обновились с прошлой версии), в будущем (часы) или давно
        if (lastFullAt <= 0L || nowMs < lastFullAt || nowMs - lastFullAt >= FULL_EVERY_MS) return FULL_STEPS

        val day = todayIso.takeLast(2).toIntOrNull() ?: return FULL_STEPS
        return if (day <= EARLY_MONTH_DAYS) 1 else 0
    }
}
