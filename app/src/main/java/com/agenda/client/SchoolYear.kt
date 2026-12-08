package com.agenda.client

import java.util.Locale

/** Виды каникул. title это название в списке; по нему же строится фраза на «Главной». */
enum class HolidayKind(val title: String) {
    AUTUMN("Осенние каникулы"),
    WINTER("Зимние каникулы"),
    SPRING("Весенние каникулы"),
    EASTER("Пасхальные каникулы"),
    SUMMER("Летние каникулы")
}


data class Holiday(val kind: HolidayKind, val start: String, val end: String)

/** Семестр: start и end включительно. */
data class Semester(val number: Int, val start: String, val end: String)


data class SchoolYearPlan(
    val title: String,
    val semesters: List<Semester>,
    val holidays: List<Holiday>,
    val notes: List<String> = emptyList()
) {

    val start: String get() = semesters.first().start
    val end: String get() = holidays.maxOf { it.end }
}

object SchoolYears {


    val Y2026_2027 = SchoolYearPlan(
        title = "2026–2027",
        semesters = listOf(
            Semester(1, "2026-09-01", "2026-12-24"),
            Semester(2, "2027-01-11", "2027-05-31")
        ),
        holidays = listOf(
            Holiday(HolidayKind.AUTUMN, "2026-10-24", "2026-11-01"),
            Holiday(HolidayKind.WINTER, "2026-12-25", "2027-01-10"),
            Holiday(HolidayKind.SPRING, "2027-03-01", "2027-03-08"),
            Holiday(HolidayKind.EASTER, "2027-05-01", "2027-05-10"),
            Holiday(HolidayKind.SUMMER, "2027-06-01", "2027-08-31")
        ),
        notes = listOf(
            "У 9-х и 12-х классов занятия заканчиваются 25 мая: дальше подготовка к экзаменам.",
        )
    )


    val ALL: List<SchoolYearPlan> = listOf(Y2026_2027)
}

enum class HolidayStatus { PAST, ONGOING, UPCOMING }


data class HolidayRow(val holiday: Holiday, val status: HolidayStatus, val daysUntil: Int, val daysLeft: Int, val length: Int)

enum class Phase { BEFORE_YEAR, IN_SEMESTER, BETWEEN_SEMESTERS, AFTER_YEAR }

data class YearPhase(val phase: Phase, val semester: Int, val days: Int, val date: String)

object SchoolYearLogic {

    const val HINT_DAYS = 14

    fun dayNumber(iso: String): Int? {
        val p = iso.split("-")
        if (p.size != 3 || p[0].length != 4 || p[1].length != 2 || p[2].length != 2) return null // строгий «yyyy-MM-dd»
        val y = p[0].toIntOrNull() ?: return null
        val m = p[1].toIntOrNull() ?: return null
        val d = p[2].toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        val yy = if (m <= 2) y - 1 else y
        val era = (if (yy >= 0) yy else yy - 399) / 400
        val yoe = yy - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    /** Дней от [from] до [to] (отрицательно, если to раньше); неразборчивая дата: null. */
    fun daysBetween(from: String, to: String): Int? {
        val a = dayNumber(from) ?: return null
        val b = dayNumber(to) ?: return null
        return b - a
    }

    fun planFor(todayIso: String, plans: List<SchoolYearPlan> = SchoolYears.ALL): SchoolYearPlan? {
        val t = dayNumber(todayIso) ?: return null
        return plans.firstOrNull { (dayNumber(it.start) ?: Int.MAX_VALUE) <= t && t <= (dayNumber(it.end) ?: Int.MIN_VALUE) }
    }

    fun rows(plan: SchoolYearPlan, todayIso: String): List<HolidayRow> {
        val t = dayNumber(todayIso) ?: return emptyList()
        return plan.holidays.sortedBy { it.start }.mapNotNull { h ->
            val s = dayNumber(h.start) ?: return@mapNotNull null
            val e = dayNumber(h.end) ?: return@mapNotNull null
            val length = e - s + 1
            when {
                t > e -> HolidayRow(h, HolidayStatus.PAST, s - t, 0, length)
                t < s -> HolidayRow(h, HolidayStatus.UPCOMING, s - t, 0, length)
                else -> HolidayRow(h, HolidayStatus.ONGOING, s - t, e - t + 1, length)
            }
        }
    }

    fun nextRow(rows: List<HolidayRow>): HolidayRow? =
        rows.firstOrNull { it.status == HolidayStatus.ONGOING } ?: rows.firstOrNull { it.status == HolidayStatus.UPCOMING }

    fun shortDate(iso: String): String =
        if (iso.length >= 10 && dayNumber(iso) != null) iso.substring(8, 10) + "." + iso.substring(5, 7) else iso

    fun range(h: Holiday): String = shortDate(h.start) + " – " + shortDate(h.end)

    private fun days(n: Int) = "$n " + RuWords.plural(n, "день", "дня", "дней")

    fun statusText(row: HolidayRow): String = when (row.status) {
        HolidayStatus.PAST -> "прошли"
        HolidayStatus.ONGOING -> "идут сейчас"
        HolidayStatus.UPCOMING -> if (row.daysUntil == 1) "завтра" else "через " + days(row.daysUntil)
    }

    fun detailText(row: HolidayRow): String {
        val base = range(row.holiday) + " · " + days(row.length)
        return if (row.status == HolidayStatus.ONGOING) {
            base + if (row.daysLeft == 1) " · сегодня последний день" else " · осталось " + days(row.daysLeft)
        } else {
            base
        }
    }


    fun homeHint(plan: SchoolYearPlan?, todayIso: String, thresholdDays: Int = HINT_DAYS): String? {
        if (plan == null) return null
        val next = nextRow(rows(plan, todayIso)) ?: return null
        val title = next.holiday.kind.title
        return when (next.status) {
            HolidayStatus.ONGOING ->
                if (next.daysLeft == 1) "Сейчас " + title.lowercase(Locale.ROOT) + ": сегодня последний день"
                else "Сейчас " + title.lowercase(Locale.ROOT) + ": ещё " + days(next.daysLeft) + " (до " + shortDate(next.holiday.end) + ")"
            HolidayStatus.UPCOMING -> when {
                next.daysUntil > thresholdDays -> null
                next.daysUntil == 1 -> title + " начинаются завтра (с " + shortDate(next.holiday.start) + ")"
                else -> title + " через " + days(next.daysUntil) + " (с " + shortDate(next.holiday.start) + ")"
            }
            HolidayStatus.PAST -> null
        }
    }

    fun phase(plan: SchoolYearPlan, todayIso: String): YearPhase? {
        val t = dayNumber(todayIso) ?: return null
        val sems = plan.semesters.sortedBy { it.start }
        val first = sems.firstOrNull() ?: return null
        val firstStart = dayNumber(first.start) ?: return null
        if (t < firstStart) return YearPhase(Phase.BEFORE_YEAR, first.number, firstStart - t, first.start)
        for ((i, s) in sems.withIndex()) {
            val a = dayNumber(s.start) ?: continue
            val b = dayNumber(s.end) ?: continue
            if (t in a..b) return YearPhase(Phase.IN_SEMESTER, s.number, b - t, s.end)
            val next = sems.getOrNull(i + 1)
            val nextStart = next?.let { dayNumber(it.start) }
            if (next != null && nextStart != null && t > b && t < nextStart) {
                return YearPhase(Phase.BETWEEN_SEMESTERS, next.number, nextStart - t, next.start)
            }
        }
        return YearPhase(Phase.AFTER_YEAR, sems.last().number, 0, sems.last().end)
    }

    fun phaseText(p: YearPhase): String = when (p.phase) {
        Phase.BEFORE_YEAR -> "Учебный год начнётся через " + days(p.days) + " (" + shortDate(p.date) + ")"
        Phase.IN_SEMESTER ->
            if (p.days == 0) "Идёт ${p.semester}-й семестр: сегодня его последний день"
            else "Идёт ${p.semester}-й семестр: до конца ещё " + days(p.days) + " (" + shortDate(p.date) + ")"
        Phase.BETWEEN_SEMESTERS ->
            if (p.days == 1) "Между семестрами: ${p.semester}-й начнётся завтра (" + shortDate(p.date) + ")"
            else "Между семестрами: ${p.semester}-й начнётся через " + days(p.days) + " (" + shortDate(p.date) + ")"
        Phase.AFTER_YEAR -> "Учебный год закончился"
    }

    fun problems(plan: SchoolYearPlan): List<String> {
        val out = mutableListOf<String>()
        val sems = plan.semesters.sortedBy { it.start }
        val hols = plan.holidays.sortedBy { it.start }
        fun span(a: String, b: String): Pair<Int, Int>? {
            val x = dayNumber(a)
            val y = dayNumber(b)
            return if (x == null || y == null) null else x to y
        }
        if (sems.isEmpty()) out.add("нет семестров")
        if (hols.isEmpty()) out.add("нет каникул")
        for (s in sems) {
            val sp = span(s.start, s.end)
            if (sp == null || sp.first > sp.second) out.add("семестр ${s.number}: неверные даты")
        }
        for (h in hols) {
            val sp = span(h.start, h.end)
            if (sp == null || sp.first > sp.second) out.add("${h.kind}: неверные даты")
        }
        for ((a, b) in sems.zipWithNext()) if ((dayNumber(a.end) ?: 0) >= (dayNumber(b.start) ?: 0)) out.add("семестры ${a.number} и ${b.number} пересекаются")
        for ((a, b) in hols.zipWithNext()) if ((dayNumber(a.end) ?: 0) >= (dayNumber(b.start) ?: 0)) out.add("${a.kind} и ${b.kind} пересекаются")
        return out
    }
}
