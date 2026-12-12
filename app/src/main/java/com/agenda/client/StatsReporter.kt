package com.agenda.client

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.util.Log
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Настройки анонимной статистики. Пока PING_URL пустой, статистика полностью выключена: ничего не отправляется.
 * Когда адрес задан, статистика работает всегда и для всех: отключить её в приложении нельзя.
 */
object StatsConfig {
    /** Адрес Worker'а вида "https://agenda-stats.ИМЯ.workers.dev/ping". Подставить после развёртывания сервера. */
    const val PING_URL = "https://agenda-stats.watchyourgrade.workers.dev/ping"

    /** Из отладочных сборок сигнал не шлём, чтобы твои запуски не искажали цифры. Для проверки можно поставить true. */
    const val SEND_FROM_DEBUG = false

    val enabled: Boolean get() = PING_URL.startsWith("https://")
}

/** Хранилище состояния статистики: даты последних отправок. Идентификаторов здесь нет и не будет. */
class StatsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("stats", Context.MODE_PRIVATE)

    // Ключ "consent" старых версий (в том числе отказ NO) нарочно не читается: после обновления статистика работает у всех
    fun load(): StatsState {
        return StatsState(
            lastDay = prefs.getString("last_day", "").orEmpty(),
            lastWeek = prefs.getString("last_week", "").orEmpty(),
            lastMonth = prefs.getString("last_month", "").orEmpty(),
            firstSent = prefs.getBoolean("first_sent", false),
            lastAttemptMs = prefs.getLong("last_attempt", 0L)
        )
    }

    fun save(state: StatsState) {
        prefs.edit()
            .remove("consent") // остаток старых версий: больше не нужен
            .putString("last_day", state.lastDay)
            .putString("last_week", state.lastWeek)
            .putString("last_month", state.lastMonth)
            .putBoolean("first_sent", state.firstSent)
            .putLong("last_attempt", state.lastAttemptMs)
            .apply()
    }
}

/**
 * Отправка анонимного сигнала «приложение открыли». Что именно уходит, описано в StatsPing:
 * версия приложения и три отметки. Без куки, без заголовков про пользователя, без идентификатора.
 */
class StatsReporter private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val store = StatsStore(appContext)
    // Отдельный клиент: без общих куки и перехватчиков остальной сети приложения
    private val client = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    private fun isDebuggable() = (appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private fun versionName(): String = try {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    /** Отправляет сигнал, если пора (сегодня ещё не отправляли, недавней неудачной попытки нет). Согласие не спрашивается. */
    fun pingIfDue() {
        if (!StatsConfig.enabled) return
        if (isDebuggable() && !StatsConfig.SEND_FROM_DEBUG) return
        val now = System.currentTimeMillis()
        val zone = TimeZone.getDefault()
        val state = store.load()
        val ping = StatsPolicy.nextPing(state, versionName(), now, zone) ?: return

        // Время попытки запоминаем до запроса: два быстрых запуска подряд не отправят сигнал дважды
        store.save(state.copy(lastAttemptMs = now))

        val request = try {
            Request.Builder()
                .url(StatsConfig.PING_URL)
                .post(ping.toJson().toRequestBody("application/json".toMediaType()))
                .build()
        } catch (e: Exception) {
            Log.d(TAG, "Неверный адрес статистики: ${e.message}")
            return
        }
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.d(TAG, "Сигнал статистики не отправлен: ${e.message}")
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (it.isSuccessful) {
                        // Успех: запоминаем, что за сегодня, неделю и месяц уже сообщили
                        store.save(StatsPolicy.afterSuccess(store.load(), now, zone))
                    } else {
                        Log.d(TAG, "Сервер статистики ответил ${it.code}")
                    }
                }
            }
        })
    }

    companion object {
        private const val TAG = "AGENDA_STATS"

        @Volatile private var instance: StatsReporter? = null

        fun get(context: Context): StatsReporter =
            instance ?: synchronized(this) { instance ?: StatsReporter(context).also { instance = it } }
    }
}

/**
 * Следит за главным экраном: если MainActivity на экране, отправляет сигнал (не чаще раза в сутки, см. StatsPolicy).
 * Статистика работает всегда (пока в StatsConfig задан адрес): ни окна с вопросом, ни переключателя в «Настройках» нет.
 * Подключается в AgendaApp, поэтому MainActivity трогать не нужно.
 */
class StatsLifecycle(private val app: Application) : Application.ActivityLifecycleCallbacks {

    override fun onActivityResumed(activity: Activity) {
        if (activity is MainActivity) StatsReporter.get(app).pingIfDue() // сам проверит StatsConfig.enabled и «не чаще раза в сутки»
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
