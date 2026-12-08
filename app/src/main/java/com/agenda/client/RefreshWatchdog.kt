package com.agenda.client

enum class WatchdogVerdict { OK, STALLED, TOO_LONG }

/**
 * Страховка на стороне Kotlin: если скрытый WebView молча завис (после фона, сна, обрыва сети) и страница больше
 * ничего не сообщает, обновление не должно стоять на одном проценте вечно. Время передаётся числами (в приложении это
 * SystemClock.elapsedRealtime: оно идёт и пока телефон спит, и не зависит от перевода часов). Чистый Kotlin.
 *
 * Страница шлёт сигнал каждую секунду на любом этапе (в том числе при листании месяцев), поэтому долгая тишина
 * значит, что скрипт на странице не работает.
 */
object RefreshWatchdog {
    /** Как часто сторож смотрит на часы. */
    const val CHECK_INTERVAL_MS = 5_000L

    /** Сколько можно молчать (ни одного сигнала от страницы и ни одного шага прогресса). */
    const val STALL_MS = 30_000L

    /** Сколько может идти всё обновление целиком: вход, таблица, листание месяцев, разбор. */
    const val OVERALL_MS = 150_000L

    fun verdict(startedAt: Long, lastSignalAt: Long, now: Long): WatchdogVerdict {
        if (now < startedAt || now < lastSignalAt) return WatchdogVerdict.OK // часы шагнули назад: не судим по ним
        if (now - startedAt > OVERALL_MS) return WatchdogVerdict.TOO_LONG
        if (now - lastSignalAt > STALL_MS) return WatchdogVerdict.STALLED
        return WatchdogVerdict.OK
    }

    /** Текст статуса после срабатывания; lastSuccessLabel: «12.11 09:30» или пусто, если данных ещё не было. */
    fun message(verdict: WatchdogVerdict, lastSuccessLabel: String?): String {
        val tail = if (lastSuccessLabel.isNullOrEmpty()) "" else ". Показаны данные от $lastSuccessLabel"
        return when (verdict) {
            WatchdogVerdict.STALLED -> "Портал не отвечает. Нажми «Обновить» ещё раз$tail"
            WatchdogVerdict.TOO_LONG -> "Обновление заняло слишком много времени. Нажми «Обновить» ещё раз$tail"
            WatchdogVerdict.OK -> ""
        }
    }
}
