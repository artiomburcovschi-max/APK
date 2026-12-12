package com.agenda.client

import java.net.URI


object SessionFastPath {

    /** Сколько после последнего удачного чтения сеанс считаем вероятно живым. Ошибка стоит одной загрузки страницы, поэтому запас умеренный. */
    const val WINDOW_MS = 25 * 60 * 1000L

    /** Адрес безопасен для повторного открытия: https и сам портал (не пусто, не about:blank, не чужой сайт). */
    fun isSafeUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return try {
            val uri = URI(url.trim())
            uri.scheme.equals("https", ignoreCase = true) && HostPolicy.isPortalHost(uri.host)
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Какой адрес открыть вместо стартовой страницы, либо null: идти обычным путём.
     * Времена в одной шкале (elapsedRealtime): монотонная, перевод часов её не двигает.
     */
    fun urlToTry(lastGoodUrl: String?, lastGoodAt: Long, now: Long, windowMs: Long = WINDOW_MS): String? {
        if (lastGoodUrl == null || lastGoodAt <= 0L) return null
        val age = now - lastGoodAt
        if (age < 0 || age > windowMs) return null
        return if (isSafeUrl(lastGoodUrl)) lastGoodUrl.trim() else null
    }
}
