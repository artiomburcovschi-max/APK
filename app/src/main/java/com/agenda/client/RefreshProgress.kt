package com.agenda.client

/**
 * Этапы обновления оценок. base = процент, с которого начинается этап; step = на сколько процентов
 * продвигает каждая секунда ожидания внутри этапа (JS-автомат опрашивает страницу раз в секунду);
 * процент никогда не выходит за границу этапа (cap), чтобы «ожидание» не перепрыгнуло следующие шаги.
 * Проценты примерные: портал не говорит, сколько ему ещё осталось. Человеку показываем только процент,
 * названия этапов в интерфейсе не выводятся.
 * Имена этапов (name) используются в JS-автомате, переименовывать нельзя без правки скрипта.
 */
enum class RefreshStage(val base: Int, val step: Int) {
    OPENING(5, 0),
    PAGE_LOADED(15, 1),
    CHOOSING_ROLE(25, 1),
    LOGGING_IN(40, 1),
    SUBMITTED(55, 1),
    WAITING_TABLE(70, 1),

    /** Листание прошлых месяцев календаря: свой участок полоски, чтобы она не стояла на месте, пока скрипт листает. */
    PAGING_BACK(80, 1),
    READING(90, 0),
    SAVING(96, 0);

    /** Максимум процентов внутри этапа: на единицу меньше начала следующего (у последнего 99). */
    val cap: Int get() = (entries.getOrNull(ordinal + 1)?.base ?: 100) - 1

    /** Процент на этапе после sub секунд ожидания. */
    fun percent(sub: Int): Int = minOf(base + maxOf(0, sub) * step, cap)

    companion object {
        /** Неизвестное имя (например, от будущей версии скрипта) -> null, такой сигнал игнорируем. */
        fun fromName(name: String?): RefreshStage? = entries.firstOrNull { it.name == name }
    }
}

data class RefreshProgress(val stage: RefreshStage, val percent: Int) {
    companion object {
        /**
         * Новое состояние после сигнала «этап stage, прошло sub секунд». Прогресс только растёт:
         * запоздавший сигнал более раннего этапа и меньший процент игнорируются, иначе полоска дёргалась бы назад.
         */
        fun advance(current: RefreshProgress?, stage: RefreshStage, sub: Int = 0): RefreshProgress {
            if (current != null && stage.ordinal < current.stage.ordinal) return current
            val percent = stage.percent(sub)
            return RefreshProgress(stage, if (current == null) percent else maxOf(current.percent, percent))
        }
    }
}

/** Как плавно двигать полоску: чем дальше прыжок, тем дольше едем (чистая логика, без Android). */
object ProgressAnimation {
    const val MIN_MS = 250L
    const val MAX_MS = 1200L
    const val MS_PER_PERCENT = 45L

    fun clamp(percent: Int): Int = percent.coerceIn(0, 100)

    /**
     * Сколько миллисекунд ехать от from до to. 0: не анимировать (процент не вырос: новое обновление началось
     * сначала или значение то же; назад плавно ехать незачем).
     */
    fun durationMs(from: Int, to: Int): Long {
        val a = clamp(from)
        val b = clamp(to)
        if (b <= a) return 0L
        return ((b - a) * MS_PER_PERCENT).coerceIn(MIN_MS, MAX_MS)
    }
}
