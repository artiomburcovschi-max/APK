package com.agenda.client


object RefreshHistory {
    const val FULL_STEPS = 4

    const val FULL_EVERY_MS = 3L * 24 * 3600_000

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
