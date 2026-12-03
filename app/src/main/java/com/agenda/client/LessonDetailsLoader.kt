package com.agenda.client

/** Снимок календаря на странице портала: показанный месяц («yyyy-MM», пусто если не определили) и HTML календаря. */
data class CalendarSnapshot(val month: String, val html: String)

/**
 * Что нужно от страницы портала. Реализует MainActivity поверх скрытого WebView, в тестах это подделка.
 * Все колбэки вызываются в главном потоке; null значит «не получилось» (нет страницы, таймаут, ошибка сети).
 */
interface PortalPageAccess {
    fun snapshot(onDone: (CalendarSnapshot?) -> Unit)
    fun turnMonth(forward: Boolean, onDone: (CalendarSnapshot?) -> Unit)
    fun fetchPage(path: String, onDone: (String?) -> Unit)
}

enum class DetailsError(val message: String) {
    REFRESHING("Идёт обновление. Попробуй через несколько секунд"),
    BUSY("Уже загружаю другой урок"),
    TOO_FAST("Слишком частые запросы к порталу. Подожди секунду"),
    NO_SESSION("Страница портала сейчас не открыта. Нажми «Обновить» и попробуй снова"),
    NOT_FOUND("Портал не показывает окно этого урока"),
    NETWORK("Не удалось загрузить. Проверь интернет и попробуй ещё раз"),
    BAD_PAGE("Портал вернул не окно урока. Возможно, сеанс истёк: нажми «Обновить»")
}

sealed class DetailsResult {
    /**
     * @property fromCache данные взяты из сохранённых, а не только что с портала
     * @property savedAt когда они были загружены с портала (epoch мс; 0, если неизвестно)
     * @property refreshError почему не удалось обновить с портала, когда показаны сохранённые данные (null: всё хорошо
     *   либо обновлять не требовалось, потому что данные совсем свежие)
     */
    data class Ok(
        val details: LessonDetails,
        val fromCache: Boolean,
        val savedAt: Long = 0L,
        val refreshError: DetailsError? = null
    ) : DetailsResult()

    data class Failed(val error: DetailsError) : DetailsResult()
}

/**
 * Загрузка «Detalii lecție» по нажатию на урок. Окно открывается по ссылке с контрольной суммой сеанса,
 * поэтому ссылку берём из свежего календаря на странице портала и тут же по ней идём.
 *
 * Загруженное сохраняется в [storage] (на телефоне: файл ребёнка) вместе со временем. Дальше:
 *  - совсем свежее (моложе [cacheTtlMs]) отдаём сразу, портал не трогаем;
 *  - иначе идём на портал; если не вышло (нет сети, страница не открыта, идёт обновление), отдаём сохранённое
 *    и говорим, почему не обновилось: человек видит данные со временем загрузки, а не пустую ошибку.
 *
 * Бережём портал: один запрос за раз, пауза между обращениями.
 */
class LessonDetailsLoader(
    private val page: PortalPageAccess,
    private val parser: (String) -> LessonDetails? = LessonDetailsParser::parse,
    private val now: () -> Long = System::currentTimeMillis,
    private val cacheTtlMs: Long = CACHE_TTL_MS,
    private val minGapMs: Long = MIN_GAP_MS,
    private val storage: LessonDetailsStorage = MemoryDetailsStorage()
) {
    private var busy = false
    private var lastPortalCallAt = 0L

    private fun keyOf(lesson: Lesson) = "${lesson.date}|${lesson.order}|${lesson.subject}"

    /** Сохранённые детали урока (для мгновенного показа, пока идёт обновление); null, если урок ещё не открывали. */
    fun cached(lesson: Lesson): CachedDetails? = storage.get(keyOf(lesson))

    /**
     * @param portalReady false: портал сейчас занят (идёт обновление), на него не ходим; сохранённое всё равно отдадим
     */
    fun load(lesson: Lesson, portalReady: Boolean = true, onResult: (DetailsResult) -> Unit) {
        val key = keyOf(lesson)
        val stored = storage.get(key)
        val age = stored?.let { now() - it.savedAt }
        if (stored != null && age != null && age in 0 until cacheTtlMs) {
            onResult(DetailsResult.Ok(stored.details, fromCache = true, savedAt = stored.savedAt))
            return
        }

        // Не вышло обновить: сохранённое лучше пустой ошибки
        fun fail(error: DetailsError): DetailsResult =
            if (stored != null) DetailsResult.Ok(stored.details, fromCache = true, savedAt = stored.savedAt, refreshError = error)
            else DetailsResult.Failed(error)

        if (!portalReady) return onResult(fail(DetailsError.REFRESHING))
        if (busy) return onResult(fail(DetailsError.BUSY))
        // Часы ушли назад (разница отрицательная): паузу не держим, иначе запросы были бы закрыты, пока время не догонит
        if (lastPortalCallAt != 0L && now() - lastPortalCallAt in 0 until minGapMs) {
            return onResult(fail(DetailsError.TOO_FAST))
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
                if (text == null) return@fetchPage finish(fail(DetailsError.NETWORK))
                val details = try { parser(text) } catch (e: Exception) { null }
                if (details == null) return@fetchPage finish(fail(DetailsError.BAD_PAGE))
                val savedAt = now()
                storage.put(key, CachedDetails(details, savedAt))
                finish(DetailsResult.Ok(details, fromCache = false, savedAt = savedAt))
            }
        }

        // Ищем ссылку в календаре; если показан другой месяц, листаем к нужному (не больше MAX_STEPS раз)
        fun search(snap: CalendarSnapshot, stepsLeft: Int) {
            val link = LessonLinks.find(LessonLinks.parse(snap.html), lesson.date, lesson.order, lesson.subject, lesson.teacher)
            if (link != null) return fetch(link)
            val delta = CalendarMonths.stepsBetween(snap.month, lesson.date.take(7))
            if (delta == null || delta == 0 || stepsLeft <= 0) return finish(fail(DetailsError.NOT_FOUND))
            page.turnMonth(forward = delta > 0) { next ->
                if (next == null) finish(fail(DetailsError.NO_SESSION)) else search(next, stepsLeft - 1)
            }
        }

        page.snapshot { snap ->
            if (snap == null) finish(fail(DetailsError.NO_SESSION)) else search(snap, CalendarMonths.MAX_STEPS)
        }
    }

    /** Забыть всё загруженное (выход из аккаунта). */
    fun clear() {
        storage.clear()
    }

    companion object {
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        const val MIN_GAP_MS = 1000L
    }
}
