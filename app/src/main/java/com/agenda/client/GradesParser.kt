package com.agenda.client

import org.jsoup.Jsoup

/**
 * Чистая логика: HTML страницы -> список предметов с оценками.
 * Здесь нет Android-классов (Log, Context, Toast), поэтому парсер
 * проверяется обычными unit-тестами на компьютере.
 */
object GradesParser {

    /**
     * Номер семестра по каждой таблице: название (aria-label) -> N из id «report_table_semN».
     * Нужен слиянию оценок (GradesMerge), чтобы не гадать по тексту названия, какой это семестр.
     */
    fun semesterNumbers(html: String): Map<String, Int> {
        val result = LinkedHashMap<String, Int>()
        for (table in Jsoup.parse(html).select("table[id^=report_table_sem]")) {
            val no = Regex("report_table_sem(\\d+)").find(table.id())?.groupValues?.get(1)?.toIntOrNull() ?: continue
            result.putIfAbsent(table.attr("aria-label"), no)
        }
        return result
    }

    /** С какой даты идёт текущий семестр (P1_BEGIN_SEMESTER_DATE, «01.09.2026») в виде «yyyy-MM-dd»; нет или неразборчиво: null. */
    fun beginSemesterIso(html: String): String? =
        GradeDates.toIso(Jsoup.parse(html).select("#P1_BEGIN_SEMESTER_DATE").attr("value"))

    /**
     * Колонка оценки за тезу/сессию: по ПРЕФИКСУ headers. На живом портале ячейка называется TEZA1 (первый семестр), во втором TEZA2:
     * номер семестра в конце, как у LISTA_EVALUATION1 и MED_SEM1. EXAMEN запасной вариант на случай другого имени.
     */
    private val thesisPrefixes = listOf("TEZA", "EXAMEN")

    /** Известные начала значений headers у ячеек таблицы: предмет, оценки, семестровая оценка и теза. Остальное «неизвестное» (см. unknownHeaders). */
    private val knownHeaderPrefixes = listOf("DISCIPLINA", "LISTA_EVALUATION", "MED_SEM") + thesisPrefixes

    /** Селектор ячейки тезы: td[headers^=TEZA], td[headers^=EXAMEN] (^= это «начинается с», регистр не важен). */
    private val THESIS_CELL = thesisPrefixes.joinToString(", ") { "td[headers^=$it]" }

    /** «9» -> 9, «9,00» -> 9; пусто, слова, несколько чисел или не 1..10: null. */
    fun parseThesis(text: String?): Int? {
        val m = Regex("^\\s*(\\d{1,2})(?:[.,]0+)?\\s*$").find(text.orEmpty()) ?: return null
        return ThesisMath.parse(m.groupValues[1])
    }

    /**
     * Значения headers у ячеек таблиц report_table_sem*, которых парсер не знает (всё, кроме предмета, списка оценок, семестровой оценки и тезы TEZA*),
     * без повторов, по порядку появления. Нужны для журнала: когда на портале появится колонка тезы, в логе сразу видно её точное имя.
     * В значении через пробел бывает несколько идентификаторов, каждый считается отдельно.
     */
    fun unknownHeaders(html: String): List<String> {
        val result = LinkedHashSet<String>()
        for (td in Jsoup.parse(html).select("table[id^=report_table_sem] td[headers]")) {
            for (id in td.attr("headers").trim().split(Regex("\\s+"))) {
                if (id.isEmpty()) continue
                if (knownHeaderPrefixes.none { id.startsWith(it, ignoreCase = true) }) result.add(id)
            }
        }
        return result.toList()
    }

    fun parse(html: String): List<SubjectGrades> {
        val doc = Jsoup.parse(html)
        val result = mutableListOf<SubjectGrades>()

        // report_table_sem1, report_table_sem2 ... по одной таблице на семестр
        for (table in doc.select("table[id^=report_table_sem]")) {
            // Название семестра берём как есть. Если его нет, остаётся пустая строка:
            // что показать пользователю вместо него, решает интерфейс, а не парсер.
            val semester = table.attr("aria-label")

            for (row in table.select("tbody tr")) {
                // Ячейки ищем по атрибуту headers, а не по порядковому номеру.
                // Если сайт поменяет порядок колонок, парсер продолжит работать.
                val subjectCell = row.select("td[headers=DISCIPLINA]").first()
                    ?: continue // строка без названия предмета (служебная) - пропускаем

                val subject = subjectCell.text().trim()
                if (subject.isEmpty()) continue

                // headers="LISTA_EVALUATION1" в 1-м семестре и, скорее всего,
                // LISTA_EVALUATION2 во 2-м, поэтому сравниваем только начало ([headers^=...])
                val scoresText = row.select("td[headers^=LISTA_EVALUATION]").first()?.text().orEmpty()
                // Числа идут в scores как раньше; слова-квалификативы (Foarte bine, Bine...) уезжают в textMarks
                val (scores, textMarks) = TextMarks.splitCell(scoresText)

                val media = row.select("td[headers^=MED_SEM]").first()?.text()?.trim().orEmpty()

                // Теза отдельной колонкой (если портал её уже отдаёт): только целая оценка 1..10, всё остальное это «тезы нет»
                val thesis = parseThesis(row.select(THESIS_CELL).first()?.text())

                result.add(SubjectGrades(subject, scores, semester, media, textMarks = textMarks, thesis = thesis))
            }
        }
        return result
    }
}

/**
 * Журнал «неизвестных колонок таблицы Reușită»: сообщение показывается один раз, а потом только когда набор изменился
 * (появилась новая колонка или теза). Так в логе AGENDA_DEBUG нет повторов на каждом обновлении. Чистый Kotlin: сам Log вызывает PortalDataSync.
 */
class UnknownHeaderLog {
    private var lastKey: String? = null

    /** Текст для журнала или null, если такое же сообщение уже было. */
    @Synchronized
    fun messageFor(headers: List<String>, thesisFound: Boolean): String? {
        val key = headers.joinToString(",") + "|" + thesisFound
        if (key == lastKey) return null
        lastKey = key
        val list = if (headers.isEmpty()) "нет" else headers.joinToString(", ")
        return "Reușită: неизвестные headers в ячейках таблицы: $list. Теза с портала: " + if (thesisFound) "есть" else "не найдена"
    }
}
