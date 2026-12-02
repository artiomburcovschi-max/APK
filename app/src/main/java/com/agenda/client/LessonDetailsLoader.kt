package com.agenda.client


data class CalendarSnapshot(val month: String, val html: String)


interface PortalPageAccess {
    fun snapshot(onDone: (CalendarSnapshot?) -> Unit)
    fun turnMonth(forward: Boolean, onDone: (CalendarSnapshot?) -> Unit)
    fun fetchPage(path: String, onDone: (String?) -> Unit)
}

enum class DetailsError(val message: String) {
    REFRESHING("Идёт обновление. Попробуй через несколько секунд"),
    BUSY("Уже загружаю другой урок"),
    TOO_FAST("Слишком частые запросы к порталу. Подожди немного"),
    NO_SESSION("Страница портала сейчас не открыта. Нажми «Обновить» и попробуй снова"),
    NOT_FOUND("Портал не показывает окно этого урока"),
    NETWORK("Не удалось загрузить. Проверь интернет и попробуй ещё раз"),
    BAD_PAGE("Портал вернул не окно урока. Возможно, сеанс истёк: нажми «Обновить»")
}

sealed class DetailsResult {
    data class Ok(val details: LessonDetails, val fromCache: Boolean) : DetailsResult()
    data class Failed(val error: DetailsError) : DetailsResult()
}


class LessonDetailsLoader(
    private val page: PortalPageAccess,
    private val parser: (String) -> LessonDetails? = LessonDetailsParser::parse,
    private val now: () -> Long = System::currentTimeMillis,
    private val cacheTtlMs: Long = CACHE_TTL_MS,
    private val minGapMs: Long = MIN_GAP_MS
) {
    private val cache = HashMap<String, Pair<Long, LessonDetails>>()
    private var busy = false
    private var lastPortalCallAt = 0L

    fun load(lesson: Lesson, onResult: (DetailsResult) -> Unit) {
        val key = "${lesson.date}|${lesson.order}|${lesson.subject}"
        val hit = cache[key]
        if (hit != null && now() - hit.first < cacheTtlMs) {
            onResult(DetailsResult.Ok(hit.second, fromCache = true))
            return
        }
        if (busy) return onResult(DetailsResult.Failed(DetailsError.BUSY))
        if (lastPortalCallAt != 0L && now() - lastPortalCallAt < minGapMs) {
            return onResult(DetailsResult.Failed(DetailsError.TOO_FAST))
        }
        busy = true
        lastPortalCallAt = now()

        fun finish(result: DetailsResult) {
            busy = false
            lastPortalCallAt = now()
            onResult(result)
        }

        fun fetch(link: LessonLink) {
            page.fetchPage(link.path) { text ->
                if (text == null) return@fetchPage finish(DetailsResult.Failed(DetailsError.NETWORK))
                val details = try { parser(text) } catch (e: Exception) { null }
                if (details == null) return@fetchPage finish(DetailsResult.Failed(DetailsError.BAD_PAGE))
                cache[key] = now() to details
                finish(DetailsResult.Ok(details, fromCache = false))
            }
        }

        // Ищем ссылку в календаре; если показан другой месяц, листаем к нужному (не больше MAX_STEPS раз)
        fun search(snap: CalendarSnapshot, stepsLeft: Int) {
            val link = LessonLinks.find(LessonLinks.parse(snap.html), lesson.date, lesson.order, lesson.subject, lesson.teacher)
            if (link != null) return fetch(link)
            val delta = CalendarMonths.stepsBetween(snap.month, lesson.date.take(7))
            if (delta == null || delta == 0 || stepsLeft <= 0) return finish(DetailsResult.Failed(DetailsError.NOT_FOUND))
            page.turnMonth(forward = delta > 0) { next ->
                if (next == null) finish(DetailsResult.Failed(DetailsError.NO_SESSION)) else search(next, stepsLeft - 1)
            }
        }

        page.snapshot { snap ->
            if (snap == null) finish(DetailsResult.Failed(DetailsError.NO_SESSION)) else search(snap, CalendarMonths.MAX_STEPS)
        }
    }


    fun clear() {
        cache.clear()
    }

    companion object {
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        const val MIN_GAP_MS = 1000L
    }
}
