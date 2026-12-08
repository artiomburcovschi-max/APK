package com.agenda.client

import android.content.Context

/**
 * Где хранятся отметки «Сделано» (см. HomeworkDoneLogic): набор ключей в SharedPreferences, свой у каждого ребёнка.
 * Только на телефоне; «Сменить аккаунт» стирает их вместе с остальными данными (clearAll).
 */
class HomeworkDoneStore(context: Context, profile: String = "") {
    private val prefs = context.getSharedPreferences(
        if (profile.isEmpty()) "hw_done" else "hw_done_$profile", Context.MODE_PRIVATE
    )

    /** Отметки; заодно выбрасываем устаревшие (по дате задания), чтобы набор не рос годами. */
    fun load(todayIso: String): Set<String> {
        val raw = prefs.getStringSet(KEY, null)?.toSet() ?: return emptySet()
        val pruned = HomeworkDoneLogic.prune(raw, todayIso)
        if (pruned.size != raw.size) save(pruned)
        return pruned
    }

    fun setDone(key: String, done: Boolean) {
        val current = prefs.getStringSet(KEY, null)?.toSet() ?: emptySet()
        save(HomeworkDoneLogic.with(current, key, done))
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    // Возвращённый getStringSet нельзя менять на месте: пишем всегда новый набор
    private fun save(keys: Set<String>) {
        prefs.edit().putStringSet(KEY, HashSet(keys)).apply()
    }

    private companion object {
        const val KEY = "done"
    }
}
