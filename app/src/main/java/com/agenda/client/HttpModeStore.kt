package com.agenda.client

import android.content.Context
import android.util.Log

/** Включатель быстрого HTTP-пути. false: всё идёт через WebView, как раньше (если вдруг понадобится отключить без правки логики). */
object PortalHttpConfig {
    const val ENABLED = true
}

/** Хранит HttpModeState (SharedPreferences "http_mode"): сколько было сбоев и до какого времени HTTP отключён. */
class HttpModeStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("http_mode", Context.MODE_PRIVATE)

    fun load(): HttpModeState = HttpModeState(
        failures = prefs.getInt("failures", 0),
        disabledUntil = prefs.getLong("disabled_until", 0L),
        tableOptional = prefs.getBoolean("table_optional", false)
    )

    /**
     * Снять паузу и счётчик сбоев (HttpModePolicy.clearPause). Пишет одну строку в AGENDA_DEBUG, но только если было что снимать.
     * reason: что вызвало сброс, для лога.
     */
    fun resetPause(reason: String) {
        val state = load()
        if (state.failures == 0 && state.disabledUntil == 0L) return
        save(HttpModePolicy.clearPause(state))
        Log.d("AGENDA_DEBUG", "HTTP: пауза и счётчик сбоев сброшены ($reason)")
    }

    /** При старте приложения: после обновления версии снимает паузу (после фикса HTTP можно проверить сразу, без ожидания 24 часов или 7 дней). */
    fun resetPauseIfAppUpdated() {
        val current = currentVersionCode()
        val stored = prefs.getInt("app_version_code", 0)
        if (!HttpModePolicy.shouldResetOnAppUpdate(stored, current)) return
        prefs.edit().putInt("app_version_code", current).apply()
        resetPause("обновление приложения")
    }

    @Suppress("DEPRECATION") // versionCode работает на всех версиях Android
    private fun currentVersionCode(): Int = try {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionCode
    } catch (e: Exception) {
        0
    }

    fun save(state: HttpModeState) {
        prefs.edit()
            .putInt("failures", state.failures)
            .putLong("disabled_until", state.disabledUntil)
            .putBoolean("table_optional", state.tableOptional)
            .apply()
    }
}
