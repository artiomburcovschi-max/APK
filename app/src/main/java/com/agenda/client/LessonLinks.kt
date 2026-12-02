package com.agenda.client

import java.util.Locale


data class LessonLink(val date: String, val order: Int, val subject: String, val teacher: String, val path: String)


object LessonLinks {


    const val PATH_PREFIX = "/ords/r/agenda/main/calendar-info?"
    const val HOST = "https://agenda.sime.md"

    private val openTag = Regex("""<a\b[^>]*?href="javascript:apex\.theme42\.dialog\('([^']*)'[^"]*"[^>]*>""")
    private val unicodeEscape = Regex("""\\u([0-9a-fA-F]{4})""")
    private val lessonDate = Regex("""[?&]p19_lesson_date=(\d{1,2})\.(\d{1,2})\.(\d{4})""")
    private val orderText = Regex("""class="lesson-order"[^>]*>\s*(\d+)\s*<""")
    private val subjectText = Regex("""class="lesson-text-wrap"[^>]*>([^<]*)<""")
    private val teacherText = Regex("""class="lesson-teacher"[^>]*>([^<]*)<""")
    private val lessonIds = Regex("""[?&](p19_orar_id|p19_catalog_id)=([^&]*)""")

    fun parse(html: String): List<LessonLink> {
        val result = mutableListOf<LessonLink>()
        for (m in openTag.findAll(html)) {
            val path = safePath(decodeJs(unescapeEntities(m.groupValues[1]))) ?: continue
            val dm = lessonDate.find(path) ?: continue
            val date = String.format(
                Locale.US, "%04d-%02d-%02d",
                dm.groupValues[3].toInt(), dm.groupValues[2].toInt(), dm.groupValues[1].toInt()
            )
            val end = html.indexOf("</a>", m.range.last)
            if (end < 0) continue
            val inner = html.substring(m.range.last + 1, end)
            val order = orderText.find(inner)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val subject = unescapeEntities(subjectText.find(inner)?.groupValues?.get(1).orEmpty())
                .replace('\u00A0', ' ').trim()
            val teacher = unescapeEntities(teacherText.find(inner)?.groupValues?.get(1).orEmpty())
                .replace('\u00A0', ' ').trim()
            result.add(LessonLink(date, order, subject, teacher, path))
        }
        return result
    }


    fun find(links: List<LessonLink>, date: String, order: Int, subject: String, teacher: String = ""): LessonLink? {
        var slot = links.filter { it.date == date && it.order == order }.distinctBy { idsOf(it.path) }
        if (slot.size <= 1) return slot.firstOrNull()
        slot = slot.filter { norm(it.subject) == norm(subject) }
        if (slot.size <= 1) return slot.firstOrNull()
        if (teacher.isBlank()) return null
        return slot.filter { norm(it.teacher) == norm(teacher) }.singleOrNull()
    }

    private fun idsOf(path: String): String =
        lessonIds.findAll(path).joinToString("&") { it.groupValues[1] + "=" + it.groupValues[2] }


    fun safePath(path: String): String? {
        val p = path.trim()
        if (!p.startsWith(PATH_PREFIX)) return null
        if (p.any { it.isWhitespace() || it == '"' || it == '\'' || it == '<' || it == '>' || it == '\\' }) return null
        return p
    }

    fun absoluteUrl(path: String): String? = safePath(path)?.let { HOST + it }

    internal fun decodeJs(s: String): String =
        unicodeEscape.replace(s) { it.groupValues[1].toInt(16).toChar().toString() }

    private fun unescapeEntities(s: String): String =
        s.replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&amp;", "&")

    private fun norm(s: String): String = s.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
}


object CalendarMonths {

    const val MAX_STEPS = 6

    private fun index(month: String): Int? {
        if (month.length != 7 || month[4] != '-') return null
        val y = month.substring(0, 4).toIntOrNull() ?: return null
        val m = month.substring(5, 7).toIntOrNull() ?: return null
        return if (m in 1..12) y * 12 + (m - 1) else null
    }


    fun stepsBetween(shown: String, target: String): Int? {
        val a = index(shown) ?: return null
        val b = index(target) ?: return null
        return b - a
    }
}
