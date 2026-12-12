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

/** Локальное уведомление «Осенние каникулы начинаются завтра». Тексты и даты дают HolidayNotifyPlanner. Нажатие открывает приложение: на «Главной» уже есть карточка про каникулы. */
object HolidayNotifier {
    private const val CHANNEL_ID = "holidays"
    private const val NOTIFICATION_ID = 4310
    private const val TAG = "HolidayNotifier"

    /** true, если уведомление показано (нет разрешения или система его не принимает: false). */
    @SuppressLint("MissingPermission") // разрешение проверяет LessonNotifier.canPost() строкой ниже
    fun show(context: Context, plan: HolidayNotifyPlan): Boolean {
        val app = context.applicationContext
        return try {
            if (!LessonNotifier.canPost(app)) return false
            ensureChannel(app)
            val open = Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val tap = PendingIntent.getActivity(app, 8, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val text = HolidayNotifyPlanner.text(plan.holiday)
            val notification = NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_lesson)
                .setContentTitle(HolidayNotifyPlanner.title(plan.holiday, plan.daysBefore))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setContentIntent(tap)
                .build()
            NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, notification)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Не удалось показать уведомление: ${e.javaClass.simpleName}")
            false
        }
    }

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
        val channel = NotificationChannel(CHANNEL_ID, "Каникулы", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Напоминание, что скоро начинаются каникулы"
        }
        manager.createNotificationChannel(channel)
    }
}
