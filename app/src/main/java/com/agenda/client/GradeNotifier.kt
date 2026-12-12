package com.agenda.client

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Уведомление «новая оценка» и «обновление пропусков». Показывается после обновления данных с портала, если
 * это включено в «Настройках» (по умолчанию выключено) и система разрешила уведомления. Что написать, решает
 * GradeAlertPlanner (чистая логика под тестами), здесь только показ.
 *
 * Уведомление относится к тому ребёнку, чьи данные только что обновились (выбранному в приложении): у каждого
 * ребёнка своё уведомление (тег = профиль), и если детей несколько, имя стоит в строке под заголовком.
 * Проверка идёт, когда приложение само обновляет данные (открыто или вернулось на экран), и в фоне: раз в ~2 часа
 * днём, быстрым HTTP-путём без WebView (BackgroundSync, BackgroundSyncWorker). Фоновая задача стоит, пока переключатель включён.
 * В фоне проверяется тот ребёнок, который выбран в приложении.
 */
object GradeNotifier {
    private const val CHANNEL_ID = "grade_alerts"
    private const val NOTIFICATION_ID = 4208
    private const val PREFS = "grade_notify"
    private const val KEY_ENABLED = "enabled"
    private const val TAG = "GradeNotifier"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    /**
     * Включить или выключить. Включая, ставим фоновую проверку (одна уникальная периодическая задача);
     * выключая, снимаем её и заодно убираем уже показанные уведомления.
     */
    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply()
        if (on) {
            BackgroundSync.schedule(context, replace = true)
        } else {
            BackgroundSync.cancel(context)
            cancelAll(context)
        }
    }

    /**
     * Показать уведомление.
     * @param profileKey профиль ребёнка (ChildStore.profileKey), по нему различаем уведомления детей
     * @param childName имя ребёнка; передавать, только если детей в аккаунте несколько (иначе имя ни к чему)
     */
    @SuppressLint("MissingPermission") // разрешение проверяет LessonNotifier.canPost() строкой ниже
    fun show(context: Context, profileKey: String, childName: String?, alert: GradeAlert) {
        val app = context.applicationContext
        try {
            if (!isEnabled(app) || !LessonNotifier.canPost(app)) return
            ensureChannel(app)

            val open = Intent(app, MainActivity::class.java)
                .putExtra(LessonWidget.EXTRA_OPEN, Section.GRADES.key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val tap = PendingIntent.getActivity(
                app, 5 + (profileKey.hashCode() and 0xFFF), open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_lesson)
                .setContentTitle(alert.title)
                .setContentText(alert.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(alert.text))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(tap)
            if (!childName.isNullOrBlank()) builder.setSubText(childName)

            NotificationManagerCompat.from(app).notify(tagOf(profileKey), NOTIFICATION_ID, builder.build())
        } catch (e: Exception) {
            // Уведомление не должно ронять обновление данных
            Log.e(TAG, "Не удалось показать уведомление: ${e.message}")
        }
    }

    /** Убрать показанные уведомления об оценках (выключили переключатель или вышли из аккаунта). */
    fun cancelAll(context: Context) {
        val app = context.applicationContext
        try {
            val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 23) {
                manager.activeNotifications.filter { it.id == NOTIFICATION_ID }.forEach { manager.cancel(it.tag, it.id) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Не удалось убрать уведомления: ${e.message}")
        }
    }

    private fun tagOf(profileKey: String) = "grades_" + profileKey.ifEmpty { "main" }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL_ID, "Новые оценки и пропуски", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Когда после обновления появились новые оценки или изменились пропуски"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE // оценки не показываем на заблокированном экране
        }
        manager.createNotificationChannel(channel) // повторное создание безопасно: настройки пользователя не сбрасываются
    }
}
