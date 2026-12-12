package com.agenda.client

/** Превращает поле notes из latest.json в список строк для окна «Что нового» (чистый Kotlin). */
object WhatsNewText {

    private val bullet = Regex("""^\s*(?:[-*•·–—]+|\d+[.)])\s*""")

    /**
     * Одна строка = один пункт (так notes собирает tools/make_latest_json.py из коммитов). Маркеры списка
     * («- », «• », «1.») убираем, пустое и повторы выбрасываем. Ничего не обрезаем: ни длинные строки, ни длинный
     * список: окно прокручивается (см. WhatsNewDialog), так что читается всё. Одна фраза без переносов тоже годится:
     * получится один пункт.
     */
    fun items(notes: String?): List<String> {
        if (notes.isNullOrBlank()) return emptyList()
        val seen = HashSet<String>()
        val result = mutableListOf<String>()
        for (raw in notes.lines()) {
            val line = raw.replace(bullet, "").trim()
            if (line.isEmpty() || !seen.add(line.lowercase())) continue
            result.add(line)
        }
        return result
    }
}

/** Размеры окна «Что нового» (чистый Kotlin): сколько экрана может занять прокручиваемый текст. */
object WhatsNewLayout {

    /** Сколько процентов высоты экрана максимум занимает текст; остальное это заголовок и кнопка. */
    const val MAX_HEIGHT_PERCENT = 55

    /** Предельная высота текстовой части окна в пикселях для экрана такой высоты (не меньше одного пикселя). */
    fun maxBodyHeightPx(screenHeightPx: Int): Int = maxOf(1, screenHeightPx * MAX_HEIGHT_PERCENT / 100)
}

/**
 * Отсчёт перед кнопкой «Понятно» в окне «Что нового» (чистый Kotlin): первые секунды окно нельзя закрыть,
 * чтобы его не закрывали не читая.
 */
object WhatsNewCountdown {
    const val DELAY_SECONDS = 3
    const val BUTTON_TEXT = "Понятно"

    /** Подпись кнопки, когда осталось secondsLeft секунд: «Понятно (3)»; на нуле и меньше обычная «Понятно». */
    fun buttonLabel(secondsLeft: Int): String = if (secondsLeft > 0) "$BUTTON_TEXT ($secondsLeft)" else BUTTON_TEXT

    /** Сколько целых секунд показывать при остатке в миллисекундах (округление вверх: 2999 мс это ещё «3»). */
    fun secondsLeft(millisLeft: Long): Int = if (millisLeft <= 0) 0 else ((millisLeft + 999) / 1000).toInt()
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
