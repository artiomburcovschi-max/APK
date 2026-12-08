package com.agenda.client

import java.text.Normalizer
import java.util.Locale

/**
 * В каком семестре лежит дата. Нужно, когда оценки собираются из календаря «Agendă» и «Note recente»: у них есть точные даты,
 * но нет названия семестра. Источники границ по убыванию надёжности:
 *  1. известный учебный год (SchoolYears: даты семестров по плану министерства);
 *  2. P1_BEGIN_SEMESTER_DATE со страницы: с какой даты идёт ТЕКУЩИЙ семестр (какой он по номеру, определяем по месяцу: с августа это 1-й);
 *  3. календарное правило: сентябрь–декабрь 1-й семестр, январь–август 2-й.
 * Даты вне текущего учебного года (старые уроки, которые остались в памяти) дают null: они в этот год не попадают.
 * Чистый Kotlin, без java.time (на Android 7 его нет без десугаринга).
 */
class SemesterBounds private constructor(private val spans: List<Span>) {

    private class Span(val no: Int, val from: Int, val to: Int)

    /** Номер семестра (1 или 2) для «yyyy-MM-dd»; дата вне года или неразборчивая: null. */
    fun semesterOf(iso: String): Int? {
        val d = SchoolYearLogic.dayNumber(iso) ?: return null
        return spans.firstOrNull { d in it.from..it.to }?.no
    }

    companion object {
        private const val FAR = Int.MAX_VALUE / 2

        fun build(
            todayIso: String,
            beginSemesterIso: String?,
            plans: List<SchoolYearPlan> = SchoolYears.ALL
        ): SemesterBounds {
            // 1. Известный год: границы по плану. Каникулы между семестрами относим к закончившемуся, лето ко 2-му
            val plan = SchoolYearLogic.planFor(todayIso, plans)
            if (plan != null) {
                val sems = plan.semesters.sortedBy { it.start }
                val endDay = SchoolYearLogic.dayNumber(plan.end)
                val spans = sems.mapIndexedNotNull { i, s ->
                    val from = SchoolYearLogic.dayNumber(s.start) ?: return@mapIndexedNotNull null
                    val to = sems.getOrNull(i + 1)?.let { SchoolYearLogic.dayNumber(it.start) }?.minus(1) ?: endDay ?: return@mapIndexedNotNull null
                    Span(s.number, from, to)
                }
                if (spans.isNotEmpty()) return SemesterBounds(spans)
            }

            // 2. Дата начала текущего семестра со страницы
            val begin = beginSemesterIso?.let { SchoolYearLogic.dayNumber(it) }
            if (beginSemesterIso != null && begin != null && beginSemesterIso.length >= 7) {
                val month = beginSemesterIso.substring(5, 7).toIntOrNull() ?: 0
                val year = beginSemesterIso.substring(0, 4).toIntOrNull() ?: 0
                return if (month >= 8) {
                    SemesterBounds(listOf(Span(1, begin, FAR)))
                } else {
                    // начался 2-й семестр: 1-й шёл с 1 сентября прошлого года до дня перед началом 2-го
                    val sep = SchoolYearLogic.dayNumber(String.format(Locale.US, "%04d-09-01", year - 1)) ?: (begin - 130)
                    SemesterBounds(listOf(Span(1, sep, begin - 1), Span(2, begin, FAR)))
                }
            }

            // 3. Календарное правило от сегодняшней даты
            val today = SchoolYearLogic.dayNumber(todayIso)
            val year = todayIso.take(4).toIntOrNull()
            val month = todayIso.drop(5).take(2).toIntOrNull()
            if (today == null || year == null || month == null) return SemesterBounds(emptyList())
            val schoolYear = if (month >= 9) year else year - 1
            fun day(iso: String) = SchoolYearLogic.dayNumber(iso) ?: 0
            return SemesterBounds(
                listOf(
                    Span(1, day(String.format(Locale.US, "%04d-09-01", schoolYear)), day(String.format(Locale.US, "%04d-12-31", schoolYear))),
                    Span(2, day(String.format(Locale.US, "%04d-01-01", schoolYear + 1)), day(String.format(Locale.US, "%04d-08-31", schoolYear + 1)))
                )
            )
        }
    }
}

/** Названия семестров в таблицах Reușită («Semestrul I», «Semestrul II»): номер по названию и название по номеру. */
object SemesterLabels {

    private val token = Regex("(?i)(?<![\\p{L}\\d])(II|I|2|1)(?![\\p{L}\\d])")

    fun defaultLabel(no: Int): String = if (no == 1) "Semestrul I" else "Semestrul II"

    /** «Semestrul II» -> 2, «Semestrul 1» -> 1; не похоже на номер: null. */
    fun number(label: String): Int? {
        val last = token.findAll(label).lastOrNull()?.value?.uppercase(Locale.ROOT) ?: return null
        return when (last) {
            "1", "I" -> 1
            "2", "II" -> 2
            else -> null
        }
    }

    /** Название семестра no в том же стиле, что и известное название known («Semestrul 1» -> «Semestrul 2»). */
    fun sibling(known: String, no: Int): String {
        val m = token.findAll(known).lastOrNull() ?: return defaultLabel(no)
        val arabic = m.value.all { it.isDigit() }
        val replacement = if (arabic) no.toString() else if (no == 1) "I" else "II"
        return known.substring(0, m.range.first) + replacement + known.substring(m.range.last + 1)
    }
}

/** Что получилось после слияния источников. notes: пояснения для лога (что пропущено и почему). */
class MergeResult(val grades: List<SubjectGrades>, val addedGrades: Int, val addedSubjects: Int, val notes: List<String>)

/**
 * Слияние оценок из трёх источников (чистый Kotlin):
 *  - Reușită (таблица): основной источник, его порядок и названия главные;
 *  - Agendă: оценки в уроках календаря (extras.lessons вместе со всеми пролистанными месяцами), у каждой точная дата;
 *  - Note recente: пять последних оценок с датами.
 *
 * Правила.
 *  - Таблицы нет или она пустая: список строится из Agendă и Note recente (сразу с датами и по семестрам).
 *  - Таблица есть: по каждому предмету сравниваем, сколько оценок каждого достоинства в Reușită и во внешних источниках.
 *    Чего внешние источники содержат больше, то дописывается в конец списка предмета (самые свежие по дате), остальное не трогаем.
 *    Так нет дублей, и оценку, которую портал ещё не внёс в Reușită, видно сразу.
 *  - Предметы сопоставляются по названию без регистра, диакритики и лишних пробелов; если названия чуть различаются
 *    («Limba română» и «Limba și literatura română»), по вхождению слов, но только когда вариант единственный.
 *  - Текстовые оценки (Foarte bine и др.) из Agendă сливаются так же.
 *  - Предметы с баллами-дескрипторами (больше 10) не дополняем.
 */
object GradesMerge {

    /** Оценка из «Note recente» считается той же, что оценка урока, если балл совпал и даты отличаются не больше чем на столько дней. */
    private const val SAME_GRADE_DAYS = 14

    private class Dated(val date: String, val order: Int, val score: Int)

    private class Ext(val name: String) {
        val dated = mutableListOf<Dated>()
        val marks = mutableListOf<TextMark>()
    }

    private val stopWords = setOf("si", "de", "al", "a", "la", "in", "cu", "pentru", "и")

    /** Ключ предмета: без диакритики, регистра и знаков препинания, слова через один пробел. */
    fun key(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    private fun words(key: String): Set<String> = key.split(" ").filter { it.isNotEmpty() && it !in stopWords }.toSet()

    /** Названия «одного предмета»: ключи равны или слова одного целиком входят в слова другого (и общее есть). */
    private fun similar(a: String, b: String): Boolean {
        if (a == b) return true
        val wa = words(a)
        val wb = words(b)
        if (wa.isEmpty() || wb.isEmpty()) return false
        return wa.containsAll(wb) || wb.containsAll(wa)
    }

    private fun daysApart(a: String, b: String): Int? {
        val x = SchoolYearLogic.dayNumber(a) ?: return null
        val y = SchoolYearLogic.dayNumber(b) ?: return null
        return Math.abs(x - y)
    }

    fun merge(
        reusita: List<SubjectGrades>,
        lessons: List<Lesson>,
        recent: List<RecentEval>,
        bounds: SemesterBounds,
        semesterNumbers: Map<String, Int> = emptyMap()
    ): MergeResult {
        val notes = mutableListOf<String>()

        // ---------- внешние оценки по (семестр, предмет) ----------
        val ext = LinkedHashMap<Pair<Int, String>, Ext>()
        fun slot(sem: Int, subject: String): Ext = ext.getOrPut(sem to key(subject)) { Ext(subject.trim()) }

        for (lesson in lessons.sortedWith(compareBy({ it.date }, { it.order }))) {
            val sem = bounds.semesterOf(lesson.date) ?: continue
            if (lesson.grades.isEmpty() && lesson.textMarks.isEmpty()) continue
            val e = slot(sem, lesson.subject)
            lesson.grades.forEach { e.dated.add(Dated(lesson.date, lesson.order, it)) }
            e.marks.addAll(lesson.textMarks)
        }
        // «Note recente»: добавляем только то, чего нет среди оценок уроков. Нет в календаре урока этого предмета в этот день
        // (месяц не загружен) и нет такой же оценки на соседних днях (дата оценки могла отличаться от даты урока).
        val lessonDays = lessons.groupBy { key(it.subject) }.mapValues { (_, v) -> v.map { it.date }.toSet() }
        val used = HashSet<Dated>()
        for (r in recent.sortedBy { it.date }) {
            val sem = bounds.semesterOf(r.date) ?: continue
            if (r.date in lessonDays[key(r.subject)].orEmpty()) continue
            val e = ext[sem to key(r.subject)]
            val twin = e?.dated?.firstOrNull { it.order != 99 && it !in used && it.score == r.score && (daysApart(it.date, r.date) ?: Int.MAX_VALUE) <= SAME_GRADE_DAYS }
            if (twin != null) {
                used.add(twin)
                continue
            }
            slot(sem, r.subject).dated.add(Dated(r.date, 99, r.score))
        }

        // ---------- номера семестров у строк Reușită ----------
        val labelsInOrder = reusita.map { it.semester }.distinct()
        fun semNo(label: String): Int =
            semesterNumbers[label] ?: SemesterLabels.number(label) ?: (labelsInOrder.indexOf(label) + 1).coerceIn(1, 2)
        val labelByNo = LinkedHashMap<Int, String>()
        for (label in labelsInOrder) labelByNo.putIfAbsent(semNo(label), label)
        fun labelFor(no: Int): String =
            labelByNo[no] ?: labelByNo.values.firstOrNull()?.let { SemesterLabels.sibling(it, no) } ?: SemesterLabels.defaultLabel(no)

        // ---------- слияние ----------
        class Row(val sem: Int, var item: SubjectGrades, val fromTable: Boolean)

        val rows = reusita.map { Row(semNo(it.semester), it, true) }.toMutableList()
        var addedGrades = 0
        var addedSubjects = 0
        val matchedExt = HashSet<Pair<Int, String>>()

        for ((extKey, e) in ext) {
            val (sem, k) = extKey
            val candidates = rows.filter { it.fromTable && it.sem == sem }
            val exact = candidates.filter { key(it.item.subject) == k }
            val match: Row? = when {
                exact.isNotEmpty() -> exact.first()
                else -> {
                    val fuzzy = candidates.filter { similar(key(it.item.subject), k) }
                    when {
                        fuzzy.size == 1 -> fuzzy.first()
                        fuzzy.size > 1 -> {
                            notes.add("«${e.name}»: подходит несколько предметов Reușită, оценки Agendă пропущены")
                            continue
                        }
                        else -> null
                    }
                }
            }

            if (match == null) {
                // Такого предмета в Reușită нет вовсе: добавляем строкой в конец его семестра
                val sorted = e.dated.sortedWith(compareBy({ it.date }, { it.order }))
                if (sorted.isEmpty() && e.marks.isEmpty()) continue
                rows.add(
                    Row(
                        sem,
                        SubjectGrades(
                            subject = e.name,
                            scores = sorted.map { it.score },
                            semester = labelFor(sem),
                            dates = sorted.map { it.date },
                            textMarks = e.marks.toList()
                        ),
                        fromTable = false
                    )
                )
                addedSubjects++
                addedGrades += sorted.size + e.marks.size
                continue
            }

            matchedExt.add(extKey)
            val item = match.item
            if (Descriptors.isDescriptorSubject(item)) continue // баллы-дескрипторы: чужие оценки не подмешиваем

            // чего во внешних источниках больше, чем в Reușită, берём самые свежие
            val countR = item.scores.groupingBy { it }.eachCount()
            val extras = mutableListOf<Dated>()
            for ((score, list) in e.dated.groupBy { it.score }) {
                val need = list.size - (countR[score] ?: 0)
                if (need > 0) extras.addAll(list.sortedWith(compareBy({ it.date }, { it.order })).takeLast(need))
            }
            extras.sortWith(compareBy({ it.date }, { it.order }))

            val marksR = item.textMarks.groupingBy { it }.eachCount()
            val extraMarks = mutableListOf<TextMark>()
            for ((mark, list) in e.marks.groupBy { it }) {
                val need = list.size - (marksR[mark] ?: 0)
                if (need > 0) repeat(need) { extraMarks.add(mark) }
            }

            if (extras.isEmpty() && extraMarks.isEmpty()) continue
            val baseDates = if (item.dates.size == item.scores.size) item.dates else List(item.scores.size) { null }
            match.item = item.copy(
                scores = item.scores + extras.map { it.score },
                dates = baseDates + extras.map { it.date },
                textMarks = item.textMarks + extraMarks
            )
            addedGrades += extras.size + extraMarks.size
        }

        // ---------- порядок: блоки семестров по номеру, внутри строки Reușită как были, новые предметы по алфавиту в конце ----------
        val ordered = mutableListOf<SubjectGrades>()
        for (sem in rows.map { it.sem }.distinct().sorted()) {
            val inSem = rows.filter { it.sem == sem }
            ordered.addAll(inSem.filter { it.fromTable }.map { it.item })
            ordered.addAll(inSem.filter { !it.fromTable }.sortedBy { key(it.item.subject) }.map { it.item })
        }
        return MergeResult(ordered, addedGrades, addedSubjects, notes)
    }
}
