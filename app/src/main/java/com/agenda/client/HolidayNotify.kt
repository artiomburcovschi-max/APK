package com.agenda.client

/** Что и когда напомнить про каникулы: какие каникулы, за сколько дней и через сколько дней наступает день уведомления (0 = сегодня). */
data class HolidayNotifyPlan(val holiday: Holiday, val daysBefore: Int, val daysUntilFire: Int) {
    /** Что уже показано, чтобы про одни каникулы не напомнить дважды. Смена «за сколько дней» это новое напоминание. */
    val key: String get() = "${holiday.start}|$daysBefore"
}

/**
 * Уведомления о каникулах (чистая логика под тестами; показывает их HolidayNotifier, ставит HolidayNotifyScheduler).
 * Напоминание приходит в [NOTIFY_HOUR]:00 в день начала каникул или за 1–3 дня до него. Про каждые каникулы один раз.
 */
object HolidayNotifyPlanner {
    /** Во сколько приходит напоминание. */
    const val NOTIFY_HOUR = 9

    /** Если нужный день уже наступил, а час не меньше этого, напоминание не показываем: вечером «каникулы начинаются сегодня» ни к чему. */
    const val LAST_HOUR = 20

    const val DEFAULT_DAYS_BEFORE = 1

    /** За сколько дней предупреждать: 0 = в день начала. */
    val DAYS_BEFORE_CHOICES = listOf(0, 1, 2, 3)

    fun normalizeDaysBefore(n: Int): Int = if (n in DAYS_BEFORE_CHOICES) n else DEFAULT_DAYS_BEFORE

    /**
     * Ближайшее напоминание, которое ещё впереди (или приходится на сегодня и не слишком поздно), кроме уже показанного (lastKey).
     * Все годы плана смотрятся вместе: после летних каникул одного года следующий год подхватится, когда его добавят в SchoolYears.
     * null: напоминать больше не о чем.
     */
    fun next(
        plans: List<SchoolYearPlan>,
        todayIso: String,
        hour: Int,
        daysBefore: Int,
        lastKey: String?
    ): HolidayNotifyPlan? {
        val today = SchoolYearLogic.dayNumber(todayIso) ?: return null
        val before = normalizeDaysBefore(daysBefore)
        return plans.flatMap { it.holidays }
            .sortedBy { it.start }
            .mapNotNull { h ->
                val start = SchoolYearLogic.dayNumber(h.start) ?: return@mapNotNull null
                val until = start - before - today
                when {
                    until < 0 -> null                      // день напоминания уже прошёл
                    until == 0 && hour >= LAST_HOUR -> null // сегодня, но поздно
                    else -> HolidayNotifyPlan(h, before, until)
                }
            }
            .firstOrNull { it.key != lastKey }
    }


    fun delayMinutes(daysUntilFire: Int, hour: Int, minute: Int): Long {
        val now = hour * 60 + minute
        val fire = NOTIFY_HOUR * 60
        if (daysUntilFire <= 0) return if (now >= fire) 1L else (fire - now).toLong()
        return daysUntilFire * 1440L + (fire - now)
    }

    /** «Осенние каникулы начинаются завтра». */
    fun title(h: Holiday, daysBefore: Int): String = h.kind.title + " начинаются " + when (daysBefore) {
        0 -> "сегодня"
        1 -> "завтра"
        else -> "через " + SchoolYearLogic.days(daysBefore)
    }

    /** «24.10 – 01.11 · 9 дней». */
    fun text(h: Holiday): String {
        val length = SchoolYearLogic.lengthDays(h)
        return SchoolYearLogic.range(h) + (if (length != null) " · " + SchoolYearLogic.days(length) else "")
    }
}
