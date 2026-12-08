package com.agenda.client

/**
 * Подписчики на изменение состояния (прогресс, статус, данные). Раньше слушатель в MainActivity был один, и экран
 * или шторка, подписавшиеся позже, молча перетирали подписку другого. Теперь их сколько угодно, у каждого своя отписка.
 * Чистый Kotlin, вызывается только из главного потока (поэтому без блокировок).
 */
class StateListeners {

    private class Entry(val listener: () -> Unit)

    private val entries = ArrayList<Entry>()

    val size: Int get() = entries.size

    /** Подписывает слушателя и возвращает функцию отписки (повторный вызов безвреден). */
    fun add(listener: () -> Unit): () -> Unit {
        val entry = Entry(listener)
        entries.add(entry)
        return { entries.remove(entry) }
    }

    /**
     * Уведомляет всех. Идём по копии списка: слушатель может отписаться (или подписать другого) прямо в обработчике,
     * и обход живого списка падал бы. Сбой одного слушателя не мешает остальным.
     */
    fun publish() {
        for (entry in entries.toList()) {
            if (entry !in entries) continue // отписался, пока шёл обход
            try {
                entry.listener()
            } catch (e: Exception) {
                lastError = e
            }
        }
    }

    /** Последнее исключение слушателя (для лога и тестов): publish его не пробрасывает. */
    var lastError: Exception? = null
        private set
}
