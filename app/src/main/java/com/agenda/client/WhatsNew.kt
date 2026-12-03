package com.agenda.client

/** Превращает поле notes из latest.json в короткий список строк для окна «Что нового» (чистый Kotlin). */
object WhatsNewText {

    const val MAX_ITEMS = 8
    const val MAX_LENGTH = 160

    private val bullet = Regex("""^\s*(?:[-*•·–—]+|\d+[.)])\s*""")

    /**
     * Одна строка = один пункт (так notes собирает tools/make_latest_json.py из коммитов). Маркеры списка
     * («- », «• », «1.») убираем, пустое и повторы выбрасываем, длинное обрезаем, лишние пункты отбрасываем.
     * Одна фраза без переносов тоже годится: получится один пункт.
     */
    fun items(notes: String?): List<String> {
        if (notes.isNullOrBlank()) return emptyList()
        val seen = HashSet<String>()
        val result = mutableListOf<String>()
        for (raw in notes.lines()) {
            val line = raw.replace(bullet, "").trim()
            if (line.isEmpty() || !seen.add(line.lowercase())) continue
            result.add(if (line.length > MAX_LENGTH) line.take(MAX_LENGTH - 1).trimEnd() + "…" else line)
            if (result.size == MAX_ITEMS) break
        }
        return result
    }
}

/** Когда показывать «Что нового» после обновления приложения (чистый Kotlin). */
object WhatsNewPolicy {

    /**
     * Пункты для установленной версии. Описание из latest.json относится к версии с этого же versionCode:
     * если на сервере уже более новая, её описание про другие изменения, и его не показываем.
     */
    fun itemsFor(currentCode: Int, stored: UpdateInfo?): List<String> =
        if (stored != null && stored.versionCode == currentCode) WhatsNewText.items(stored.notes) else emptyList()

    /**
     * @param lastSeenCode какую версию окно уже «видело» (0: не записано)
     * @param installedAsUpdate приложение поставлено поверх старого, а не с нуля (время установки не равно времени
     *   обновления). Нужно для первого запуска после появления этой функции: записи ещё нет, но человек обновился
     *   и новинки ему интересны, а у только что поставившего приложение их показывать незачем.
     */
    fun shouldShow(currentCode: Int, lastSeenCode: Int, installedAsUpdate: Boolean, items: List<String>): Boolean {
        if (items.isEmpty()) return false
        return if (lastSeenCode > 0) currentCode > lastSeenCode else installedAsUpdate
    }

    /** Что записать как «уже видели»: версия не уменьшается (откат на старую сборку не заставит показывать всё заново). */
    fun nextSeen(currentCode: Int, lastSeenCode: Int): Int = maxOf(currentCode, lastSeenCode)
}
