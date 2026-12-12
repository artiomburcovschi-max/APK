package com.agenda.client

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Один замок на весь процесс для записи данных страницы портала (PortalDataSync.processMain / processMonth).
 * Обновление при открытом приложении и фоновая проверка (BackgroundSyncWorker) пишут в одни и те же файлы и базу:
 * без замка они могли бы перемешать запись, а различие «что нового» посчитать дважды и показать два уведомления.
 * Замок держится только на разбор и запись (доли секунды), сеть под ним не ходит.
 */
object SyncGate {
    private val lock = ReentrantLock()

    fun <T> exclusive(block: () -> T): T = lock.withLock(block)
}
