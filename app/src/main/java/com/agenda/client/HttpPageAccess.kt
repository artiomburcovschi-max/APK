package com.agenda.client

/**
 * Доступ к «Detalii lecție» через два источника: HTTP-сеанс (OkHttp) и страницу в WebView. Какой из них главный, решает вызывающий
 * (последний способ обновления). Если главный не смог, пробуем второй. Один раз получив снимок календаря от какого-то источника,
 * дальше держимся его же: листать месяцы и открывать окно урока на другой странице, чем снимок, нельзя.
 * Все колбэки приходят в главном потоке (как у PortalPageAccess).
 */
class FallbackPageAccess(
    private val primary: () -> PortalPageAccess,
    private val secondary: () -> PortalPageAccess
) : PortalPageAccess {

    private var active: PortalPageAccess? = null

    private fun order(): List<PortalPageAccess> {
        val first = active
        val all = listOf(primary(), secondary())
        return if (first == null) all else listOf(first) + all.filter { it !== first }
    }

    private fun <T> chain(sources: List<PortalPageAccess>, call: (PortalPageAccess, (T?) -> Unit) -> Unit, onDone: (T?) -> Unit, onOk: (PortalPageAccess) -> Unit) {
        if (sources.isEmpty()) return onDone(null)
        call(sources.first()) { result ->
            if (result != null) {
                onOk(sources.first())
                onDone(result)
            } else {
                chain(sources.drop(1), call, onDone, onOk)
            }
        }
    }

    override fun snapshot(onDone: (CalendarSnapshot?) -> Unit) {
        active = null // новая загрузка: выбираем источник заново
        chain(order(), { src, cb -> src.snapshot(cb) }, onDone) { active = it }
    }

    override fun turnMonth(forward: Boolean, onDone: (CalendarSnapshot?) -> Unit) =
        chain(order(), { src, cb -> src.turnMonth(forward, cb) }, onDone) { active = it }

    override fun fetchPage(path: String, onDone: (String?) -> Unit) =
        chain(order(), { src, cb -> src.fetchPage(path, cb) }, onDone) { active = it }
}
