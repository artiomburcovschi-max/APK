package com.agenda.client

import android.content.Context

/**
 * Оценки за сессию (тезы), которые ввёл человек: портал их в разобранных страницах не отдаёт. Хранятся только
 * на телефоне, в theses.xml, свои у каждого ребёнка. Ключ «семестр|предмет», как у целей (GoalStore).
 * «Сменить аккаунт» стирает их вместе с остальными данными (clearAll).
 */
class ThesisStore(context: Context, profile: String = "") {
    private val prefs = context.getSharedPreferences(if (profile.isEmpty()) "theses" else "theses_$profile", Context.MODE_PRIVATE)

    fun get(semester: String, subject: String): Int? =
        ThesisMath.normalize(prefs.getInt(key(semester, subject), 0).takeIf { it != 0 })

    fun set(semester: String, subject: String, thesis: Int) {
        val t = ThesisMath.normalize(thesis) ?: return
        prefs.edit().putInt(key(semester, subject), t).apply()
    }

    fun clear(semester: String, subject: String) {
        prefs.edit().remove(key(semester, subject)).apply()
    }

    /** Тезы нескольких предметов семестра: название -> оценка (предметы без тезы в карту не попадают). */
    fun forSemester(semester: String, subjects: List<String>): Map<String, Int> {
        val result = LinkedHashMap<String, Int>()
        for (name in subjects) get(semester, name)?.let { result[name] = it }
        return result
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    /** Все введённые тезы: ключ «семестр|предмет» (ThesisKeys.of) -> оценка. Нужны экранам, чтобы не спрашивать хранилище по предмету. */
    fun all(): Map<String, Int> {
        val result = LinkedHashMap<String, Int>()
        for ((k, v) in prefs.all) {
            val t = ThesisMath.normalize(v as? Int) ?: continue
            result[k] = t
        }
        return result
    }

    private fun key(semester: String, subject: String) = ThesisKeys.of(semester, subject)
}
