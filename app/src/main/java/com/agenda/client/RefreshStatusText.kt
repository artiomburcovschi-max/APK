package com.agenda.client

/**
 * Строка статуса над списком во время обновления. Процент показывает панель с полоской; строка статуса его дублирует
 * только тогда, когда человек панель скрыл («Скрыть»): иначе процент был бы на экране дважды.
 */
object RefreshStatusText {

    /** То, что пишет MainActivity в статус, пока идёт обновление. */
    const val LOADING = "Обновление…"

    /** percent: null, если обновления нет. panelHidden: человек скрыл панель с полоской. */
    fun line(status: String, percent: Int?, panelHidden: Boolean): String =
        if (percent != null && panelHidden) "$status $percent%" else status
}
