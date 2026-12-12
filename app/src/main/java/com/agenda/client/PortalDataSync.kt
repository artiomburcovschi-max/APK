package com.agenda.client

import android.content.Context
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Чем кончилось чтение страницы портала. */
enum class SyncKind {
    /** Портал открыл другого ребёнка, не того, чьи данные ждём: ничего не сохранено. */
    OTHER_CHILD,

    /** На странице нет таблиц оценок. */
    NO_TABLE,

    /** Оценки разобраны и записаны. */
    DONE
}

/**
 * Итог чтения для экрана. childrenUpdated: список детей в аккаунте обновился (перерисовать вкладки детей).
 * extras: новые уроки, ДЗ, учителя и пропуски (null: разобрать не удалось). grades, status, hasNew заполнены при DONE.
 */
class SyncResult(
    val kind: SyncKind,
    val childrenUpdated: Boolean,
    val extras: PortalExtras?,
    val grades: List<SubjectGrades> = emptyList(),
    val status: String = "",
    val hasNew: Boolean = false,
    /** В HTML нашлась таблица Reușită (нужно оркестратору, чтобы понять, отдаёт ли портал её по HTTP). */
    val tableFound: Boolean = false
)

/**
 * Что делается со страницей, когда движок отдал её HTML: какой ребёнок открыт, разбор уроков/ДЗ/досье/пропусков, разбор оценок,
 * запись истории и кэша, уведомления. Вынесено из MainActivity без изменений в поведении. Экрана не касается:
 * итог возвращает как SyncResult, а показывает его Activity в главном потоке. Вызывается из потока моста WebView.
 */
class PortalDataSync(
    private val context: Context,
    private val repo: GradesRepository,
    private val cache: SnapshotCache,
    private val extrasStore: PortalExtrasStore,
    private val childStore: ChildStore
) {

    private val tag = "AGENDA_DEBUG"

    // Что изменилось в пропусках при последнем разборе страницы: нужно для уведомления после записи оценок
    private var pendingAbsenceChange: AbsenceChange? = null

    // Сколько уроков с календаря разобрала именно эта страница (а не склеенная история): по нему видно, дозагрузилась ли страница
    private var parsedLessonCount = 0

    /**
     * Прошлый месяц календаря (скрипт листает «назад» до начала семестра). Берём только уроки и осторожно
     * склеиваем их с сохранёнными: ДЗ, досье и пропуски не трогаем, их разберёт основная страница (processMain).
     */
    fun processMonth(html: String) {
        try {
            val lessons = AgendaParser.parseLessons(html)
            val old = extrasStore.load()
            val merged = old.copy(
                lessons = PortalMerge.mergeLessons(old.lessons, lessons),
                updatedAt = System.currentTimeMillis()
            )
            extrasStore.save(merged)
            Log.d(tag, "Прошлый месяц: уроков ${lessons.size}, всего в памяти уроков ${merged.lessons.size}")
        } catch (e: Exception) {
            Log.e(tag, "Прошлый месяц не разобрался: ${e.message}")
        }
    }

    /** Основная страница (текущий месяц, оценки, ДЗ, досье, пропуски). onStage сообщает этапы READING и SAVING для полоски. */
    fun processMain(
        html: String,
        refreshSteps: Int,
        onStage: (RefreshStage) -> Unit,
        calendarLessons: List<Lesson>? = null,
        historyFull: Boolean = false
    ): SyncResult {
        Log.d(tag, "HTML успешно получен в Kotlin. Размер: ${html.length} символов")
        onStage(RefreshStage.READING)

        // Какой ребёнок открыт на странице. Данные пишем только если это тот, кого выбрали вкладкой
        var childrenUpdated = false
        val kids = try { ChildrenParser.parse(html) } catch (e: Exception) { null }
        if (kids != null && kids.currentId.isNotEmpty()) {
            childStore.saveChildren(kids.children)
            childrenUpdated = true
            val want = childStore.targetId()
            if (want.isEmpty()) {
                childStore.adoptFirstChild(kids.currentId) // первый вход: запоминаем, чьи это данные
            } else if (want != kids.currentId) {
                Log.w(tag, "Портал открыл другого ребёнка (${kids.currentId}), нужен $want: данные не сохраняем")
                return SyncResult(SyncKind.OTHER_CHILD, childrenUpdated, null)
            }
            Log.d(tag, "Ребёнок ${kids.currentId}, всего в аккаунте: ${kids.children.size}")
        }

        pendingAbsenceChange = null
        parsedLessonCount = 0
        val extras = try {
            updateExtras(html, refreshSteps, calendarLessons, historyFull)
        } catch (e: Exception) {
            Log.e(tag, "Дополнительные данные страницы не разобрались: ${e.message}")
            null
        }

        // 1. Чистая логика: HTML -> список предметов (без Android-зависимостей)
        val table = GradesParser.parse(html)
        // Журнал колонок таблицы: когда портал начнёт отдавать тезу, её точное имя сразу видно в логе (один раз на набор)
        headerLog.messageFor(GradesParser.unknownHeaders(html), table.any { it.thesis != null })?.let { Log.d(tag, it) }
        val pageRecent = RecentEvalParser.parse(html)
        val lessons = extras?.lessons ?: extrasStore.load().lessons

        // Reușită: основной источник. Её дополняют оценки из Agendă (уроки календаря, включая пролистанные месяцы) и
        // «Note recente»; а если таблицы нет или она пустая, список строится из них (см. GradesMerge)
        val result: List<SubjectGrades>
        if (table.isEmpty() && parsedLessonCount == 0 && pageRecent.isEmpty()) {
            // Страница ничего не отдала (не догрузилась): стёртую историю уроков за «свежие данные» не выдаём
            Log.d(tag, "Таблицы report_table_sem* не найдены, календарь и «Note recente» пусты.")
            return SyncResult(SyncKind.NO_TABLE, childrenUpdated, extras, tableFound = false)
        } else {
            val bounds = SemesterBounds.build(DiaryLogic.todayIso(), GradesParser.beginSemesterIso(html))
            val merged = GradesMerge.merge(table, lessons, pageRecent, bounds, GradesParser.semesterNumbers(html))
            merged.notes.forEach { Log.d(tag, "Слияние оценок: $it") }
            Log.d(
                tag,
                "Оценки: таблица ${table.size} предм., после слияния ${merged.grades.size} (добавлено оценок ${merged.addedGrades}, " +
                    "предметов ${merged.addedSubjects})"
            )
            result = merged.grades
        }
        result.forEach {
            Log.d(tag, "[${it.semester}] '${it.subject}': ${it.scores}, текстовых: ${it.textMarks.size}, media='${it.media}'")
        }

        if (result.isEmpty()) {
            Log.d(tag, "Оценок нет ни в Reușită, ни в Agendă, ни в «Note recente».")
            return SyncResult(SyncKind.NO_TABLE, childrenUpdated, extras, tableFound = table.isNotEmpty())
        }

        onStage(RefreshStage.SAVING)
        // Даты оценок: из календаря (все оценки с точными датами)
        val recent = LessonDates.mergeRecent(extras?.lessons.orEmpty(), pageRecent)
        Log.d(tag, "Оценок с датами для привязки: ${recent.size}")
        val report = try {
            repo.sync(result, recent)
        } catch (e: Exception) {
            Log.e(tag, "Ошибка записи истории: ${e.message}")
            null
        }

        // Уведомление о новых оценках и пропусках (если включено): первая загрузка «новой» не считается
        notifyAboutChanges(report, pendingAbsenceChange)
        pendingAbsenceChange = null

        // Показываем список вместе с датами из базы (если база не сработала, то без дат)
        val display = report?.display ?: result

        // Кэш: именно его увидим при следующем открытии и в разделе «Аналитика»
        cache.save(display, System.currentTimeMillis())

        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val details = when {
            report == null -> "история не записана"
            report.isBaseline -> "история оценок начата"
            else -> describeChanges(report.changes)
        }
        val hasNew = report?.changes?.any { it.type == ChangeType.ADDED } == true
        return SyncResult(SyncKind.DONE, childrenUpdated, extras, display, "Обновлено в $time · $details", hasNew, tableFound = table.isNotEmpty())
    }

    /** Собирает и показывает уведомление об оценках и пропусках выбранного ребёнка. Не должно ронять обновление. */
    private fun notifyAboutChanges(report: SyncReport?, absences: AbsenceChange?) {
        try {
            if (!GradeNotifier.isEnabled(context)) return
            val gradeChanges = if (report != null && !report.isBaseline) report.changes else emptyList()
            val alert = GradeAlertPlanner.plan(gradeChanges, absences) ?: return
            // Имя нужно, только если в аккаунте несколько детей: иначе понятно и так, чьи оценки
            val kids = childStore.children()
            val name = if (kids.size < 2) null else kids.firstOrNull { it.id == childStore.targetId() }?.name
            GradeNotifier.show(context, childStore.profileKey(), name, alert)
        } catch (e: Exception) {
            Log.e(tag, "Уведомление об оценках не показано: ${e.message}")
        }
    }

    private fun updateExtras(html: String, refreshSteps: Int, calendarLessons: List<Lesson>?, historyFull: Boolean): PortalExtras {
        fun <T> safe(name: String, block: () -> T): T? = try {
            block()
        } catch (e: Exception) {
            Log.e(tag, "Разбор «$name» не удался: ${e.message}")
            null
        }

        val parsed = ParsedPortal(
            // Быстрый HTTP-путь присылает уроки из календаря готовыми (в HTML главной календаря ещё нет, его рисует скрипт)
            lessons = ApexProtocol.combineLessons(calendarLessons, safe("уроки") { AgendaParser.parseLessons(html) }.orEmpty()),
            homework = safe("ДЗ") { AgendaParser.parseHomework(html) }.orEmpty(),
            dosar = safe("досье") { DosarParser.parse(html) },
            absences = safe("пропуски") { AbsenceParser.parse(html) }
        )
        parsedLessonCount = parsed.lessons.size
        val previous = extrasStore.load()
        val merged = PortalMerge.merge(previous, parsed, System.currentTimeMillis())
        pendingAbsenceChange = GradeAlertPlanner.absenceChange(previous.absences, merged.absences)
        extrasStore.save(merged)
        if (refreshSteps >= RefreshHistory.FULL_STEPS || historyFull) extrasStore.markHistoryFull(System.currentTimeMillis())
        Log.d(
            tag,
            "Страница: уроков ${parsed.lessons.size}, ДЗ ${parsed.homework.size}, " +
                "учителей ${parsed.dosar?.teachers?.size ?: 0}, пропусков ${parsed.absences?.entries?.size ?: 0}; " +
                "всего в памяти уроков ${merged.lessons.size}"
        )
        return merged
    }

    private fun describeChanges(changes: List<GradeChange>): String {
        val added = changes.filter { it.type == ChangeType.ADDED }
        val modified = changes.count { it.type == ChangeType.MODIFIED }
        val removed = changes.count { it.type == ChangeType.REMOVED }

        val parts = mutableListOf<String>()
        if (added.isNotEmpty()) {
            val shown = added.take(3).joinToString(", ") { "${it.subject}: ${it.newScore}" }
            val rest = added.size - 3
            parts.add("новые оценки: $shown" + if (rest > 0) " и ещё $rest" else "")
        }
        if (modified > 0) parts.add("исправлено: $modified")
        if (removed > 0) parts.add("удалено: $removed")
        return if (parts.isEmpty()) "новых оценок нет" else parts.joinToString(" · ")
    }
}

/** Журнал неизвестных колонок таблицы Reușită: один на процесс, чтобы сообщение не повторялось на каждом обновлении. */
private val headerLog = UnknownHeaderLog()
