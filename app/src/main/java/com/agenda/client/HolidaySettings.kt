package com.agenda.client

import android.content.Context


object HolidaySettings {
    private const val PREFS = "settings"
    private const val STATE = "holiday_notify"
    private const val KEY_HINT = "holiday_hint"
    private const val KEY_NOTIFY = "holiday_notify"
    private const val KEY_DAYS = "holiday_notify_days"
    private const val KEY_LAST = "last_key"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun state(context: Context) = context.applicationContext.getSharedPreferences(STATE, Context.MODE_PRIVATE)

    fun homeHintEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_HINT, true)

    fun setHomeHintEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_HINT, on).apply()
    }

    fun notifyEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_NOTIFY, false)

    /** Включая, ставим напоминание (HolidayNotifyScheduler), выключая, снимаем его и уже показанное уведомление. */
    fun setNotifyEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOTIFY, on).apply()
        if (on) {
            HolidayNotifyScheduler.reschedule(context)
        } else {
            HolidayNotifyScheduler.cancel(context)
            HolidayNotifier.cancel(context)
        }
    }

    fun notifyDaysBefore(context: Context): Int =
        HolidayNotifyPlanner.normalizeDaysBefore(prefs(context).getInt(KEY_DAYS, HolidayNotifyPlanner.DEFAULT_DAYS_BEFORE))

    /** Новое «за сколько дней»: напоминание пересчитывается сразу. */
    fun setNotifyDaysBefore(context: Context, days: Int) {
        prefs(context).edit().putInt(KEY_DAYS, HolidayNotifyPlanner.normalizeDaysBefore(days)).apply()
        if (notifyEnabled(context)) HolidayNotifyScheduler.reschedule(context)
    }

    /** Ключ последнего показанного напоминания (HolidayNotifyPlan.key): про те же каникулы второй раз не напоминаем. */
    fun lastNotifiedKey(context: Context): String? = state(context).getString(KEY_LAST, null)

    fun setLastNotifiedKey(context: Context, key: String) {
        state(context).edit().putString(KEY_LAST, key).apply()
    }
}
