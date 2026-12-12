package com.agenda.client

/**
 * Состояние «стоит ли пробовать быстрый HTTP-путь». failures: подряд структурных сбоев; disabledUntil: до какого момента HTTP отключён
 * (epoch мс); tableOptional: у этого пользователя таблицы Reușită в HTML главной может не быть, и это нормально (она пуста и в WebView).
 */
data class HttpModeState(val failures: Int = 0, val disabledUntil: Long = 0L, val tableOptional: Boolean = false)

/** Почему быстрый HTTP-путь в этот раз не используется (для одной строки в логе AGENDA_DEBUG). */
enum class HttpSkip { CONFIG_OFF, PAUSED, NO_CREDENTIALS }

/**
 * Правила, чтобы быстрый путь не тормозил обновление, если портал его не поддерживает: после двух структурных сбоев подряд
 * HTTP отключается на сутки (обновление идёт сразу через WebView), потом пробуем снова. Чистая логика под тестами.
 */
object HttpModePolicy {
    const val MAX_FAILURES = 2
    const val DISABLE_MS = 24 * 60 * 60 * 1000L
    const val TABLE_DISABLE_MS = 7 * 24 * 60 * 60 * 1000L

    fun canTry(state: HttpModeState, nowMs: Long): Boolean = nowMs >= state.disabledUntil

    /** Причина, по которой HTTP пропускается ещё до чтения пароля: выключен в конфиге или действует пауза. null: можно пробовать. */
    fun blockReason(configEnabled: Boolean, state: HttpModeState, nowMs: Long): HttpSkip? = when {
        !configEnabled -> HttpSkip.CONFIG_OFF
        !canTry(state, nowMs) -> HttpSkip.PAUSED
        else -> null
    }

    /** Одна строка для лога: что пропущено и почему (для паузы ещё и сколько осталось и как её снять раньше). */
    fun skipText(reason: HttpSkip, state: HttpModeState, nowMs: Long): String = when (reason) {
        HttpSkip.CONFIG_OFF -> "HTTP пропущен: отключён в конфиге (PortalHttpConfig.ENABLED = false), обновление идёт через WebView"
        HttpSkip.PAUSED -> "HTTP пропущен: пауза после сбоев, ещё ${pauseLeftText(state.disabledUntil - nowMs)} " +
            "(снимается «Полным обновлением» и обновлением приложения), обновление идёт через WebView"
        HttpSkip.NO_CREDENTIALS -> "HTTP пропущен: нет сохранённого входа, обновление идёт через WebView"
    }

    /** «23 ч 10 мин», «45 мин», «меньше минуты». */
    fun pauseLeftText(leftMs: Long): String {
        val minutes = (leftMs.coerceAtLeast(0L) + 59_999L) / 60_000L // вверх: 1 секунда это уже «1 мин»
        if (minutes <= 0) return "меньше минуты"
        val h = minutes / 60
        val m = minutes % 60
        return if (h == 0L) "$m мин" else if (m == 0L) "$h ч" else "$h ч $m мин"
    }

    /** Снять паузу и счётчик сбоев, чтобы HTTP можно было проверить сразу (после «Полного обновления» и обновления приложения). tableOptional остаётся: это знание о пользователе, а не штраф. */
    fun clearPause(state: HttpModeState): HttpModeState = state.copy(failures = 0, disabledUntil = 0L)

    /** Приложение обновили (код версии изменился): прежние сбои относились к старому коду, паузу снимаем. currentVersionCode 0 = версия неизвестна, ничего не трогаем. */
    fun shouldResetOnAppUpdate(storedVersionCode: Int, currentVersionCode: Int): Boolean =
        currentVersionCode > 0 && storedVersionCode != currentVersionCode

    fun afterSuccess(state: HttpModeState): HttpModeState = state.copy(failures = 0, disabledUntil = 0L)

    /** Структурный сбой: считаем; на втором подряд отключаем HTTP на сутки. */
    fun afterStructureFailure(state: HttpModeState, nowMs: Long): HttpModeState {
        val n = state.failures + 1
        return if (n >= MAX_FAILURES) state.copy(failures = 0, disabledUntil = nowMs + DISABLE_MS) else state.copy(failures = n)
    }

    /**
     * Что выяснилось после отката из-за отсутствия таблицы в HTML. WebView таблицу нашёл: значит, HTTP её не получает (портал рисует её
     * скриптом) и HTTP отключается на неделю. WebView таблицы тоже не нашёл: Reușită у этого пользователя пуста, HTTP годится и без таблицы.
     */
    fun afterMissingTableCheck(state: HttpModeState, webViewHadTable: Boolean, nowMs: Long): HttpModeState =
        if (webViewHadTable) state.copy(tableOptional = false, disabledUntil = nowMs + TABLE_DISABLE_MS)
        else state.copy(tableOptional = true, failures = 0, disabledUntil = 0L)
}
