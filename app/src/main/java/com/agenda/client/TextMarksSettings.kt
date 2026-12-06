package com.agenda.client

import android.content.Context

/** Настройка «Учитывать текстовые оценки в среднем» (по умолчанию выключена). Хранится в settings.xml рядом с темой. */
object TextMarksSettings {
    private const val PREFS = "settings"
    private const val KEY = "text_marks_in_average"

    fun includeInAverage(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setIncludeInAverage(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }
}
