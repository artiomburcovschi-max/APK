package com.agenda.client

import android.annotation.SuppressLint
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
 * Уведомление «Доступна новая версия WatchYourGrade» (из фоновой проверки, один раз на версию).
 * Нажатие открывает приложение: баннер обновления там (MainActivity.showUpdateBanner), скачивание и проверку SHA-256 делает UpdateInstaller.
 */
object UpdateNotifier {
    private const val CHANNEL_ID = "app_updates"
    private const val NOTIFICATION_ID = 4309
    private const val TAG = "UpdateNotifier"

    /** true, если уведомление показано. */
    @SuppressLint("MissingPermission") // разрешение проверяет LessonNotifier.canPost() строкой ниже
    fun show(context: Context, info: UpdateInfo): Boolean {
        val app = context.applicationContext
        return try {
            if (!LessonNotifier.canPost(app)) return false
            ensureChannel(app)
            val open = Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val tap = PendingIntent.getActivity(app, 7, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val text = "Версия ${info.versionName}. Нажми, чтобы открыть приложение и скачать"
            val notification = NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_lesson)
                .setContentTitle("Доступна новая версия WatchYourGrade")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setContentIntent(tap)
                .build()
            NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, notification)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Не удалось показать уведомление: ${e.javaClass.simpleName}")
            false
        }
    }

    /** Версию уже поставили (или баннера больше нет): уведомление устарело. */
    fun cancel(context: Context) {
        try {
            NotificationManagerCompat.from(context.applicationContext).cancel(NOTIFICATION_ID)
        } catch (e: Exception) {
            Log.e(TAG, "Не удалось убрать уведомление: ${e.javaClass.simpleName}")
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL_ID, "Обновления приложения", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Когда вышла новая версия WatchYourGrade"
        }
        manager.createNotificationChannel(channel)
    }
}
