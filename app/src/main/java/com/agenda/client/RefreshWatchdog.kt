package com.agenda.client

enum class WatchdogVerdict { OK, STALLED, TOO_LONG }


object RefreshWatchdog {

    const val CHECK_INTERVAL_MS = 5_000L

    const val STALL_MS = 30_000L

    const val OVERALL_MS = 150_000L

    fun verdict(startedAt: Long, lastSignalAt: Long, now: Long): WatchdogVerdict {
        if (now < startedAt || now < lastSignalAt) return WatchdogVerdict.OK // часы шагнули назад: не судим по ним
        if (now - startedAt > OVERALL_MS) return WatchdogVerdict.TOO_LONG
        if (now - lastSignalAt > STALL_MS) return WatchdogVerdict.STALLED
        return WatchdogVerdict.OK
    }

    fun message(verdict: WatchdogVerdict, lastSuccessLabel: String?): String {
        val tail = if (lastSuccessLabel.isNullOrEmpty()) "" else ". Показаны данные от $lastSuccessLabel"
        return when (verdict) {
            WatchdogVerdict.STALLED -> "Сайт не отвечает.Нажми «Обновить» ещё раз$tail"
            WatchdogVerdict.TOO_LONG -> "Обновление заняло слишком много времени. Нажми «Обновить» ещё раз$tail"
            WatchdogVerdict.OK -> ""
        }
    }
}
