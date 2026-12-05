package com.agenda.client

import java.text.Normalizer
import java.util.Locale


object SessionExpiry {

    const val MAX_RESETS = 1

    private val patterns = listOf(
        // английский (стандартное сообщение Oracle APEX): "Your session has ended", "session expired"
        Regex("""session\s+(has\s+|was\s+)?(ended|expired|timed\s*out|terminated|closed)"""),
        Regex("""session\s+(is\s+)?(no\s+longer\s+valid|invalid)"""),
        // румынский (без диакритики после нормализации): "Sesiunea a expirat", "Sesiunea dvs. s-a incheiat"
        Regex("""sesiun\p{L}*\s+(dvs\.?\s+)?(a\s+|s-a\s+)?(expirat\p{L}*|incheiat\p{L}*|terminat\p{L}*|invalid\p{L}*)"""),
        // русский: "Сессия завершена", "Время сеанса истекло", "Сеанс недействителен"
        // \w в Java по умолчанию не видит кириллицу, поэтому \p{L}. Текст перед сравнением теряет диакритику, в том числе
        // «й» становится «и»: поэтому «недеиствител» (от «недействителен») написано через «и»
        Regex("""(сесси|сеанс)\p{L}*\s+(\p{L}+\s+)?(завершен\p{L}*|истек\p{L}*|закончил\p{L}*|недеиствител\p{L}*)""")
    )

    fun looksExpired(pageText: String?): Boolean {
        if (pageText.isNullOrBlank()) return false
        val folded = fold(pageText)
        return patterns.any { it.containsMatchIn(folded) }
    }

    fun shouldReset(pageText: String?, resetsDone: Int): Boolean =
        resetsDone < MAX_RESETS && looksExpired(pageText)

    private fun fold(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[\\s\u00A0]+"), " ")
}
