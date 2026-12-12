package com.agenda.client

import android.content.Context
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.Calendar
import java.util.concurrent.TimeUnit


object HolidayNotifyScheduler {
    const val WORK_NAME = "holiday_notify"
    private const val TAG = "HolidayNotifier"

    /** Следующее напоминание на сейчас: null, если уведомления выключены или напоминать больше не о чем. */
    fun nextPlan(context: Context, cal: Calendar = Calendar.getInstance()): HolidayNotifyPlan? {
        val app = context.applicationContext
        if (!HolidaySettings.notifyEnabled(app)) return null
        return HolidayNotifyPlanner.next(
            plans = SchoolYears.ALL,
            todayIso = DiaryLogic.todayIso(),
            hour = cal.get(Calendar.HOUR_OF_DAY),
            daysBefore = HolidaySettings.notifyDaysBefore(app),
            lastKey = HolidaySettings.lastNotifiedKey(app)
        )
    }

    /** Поставить (или переставить) задачу на ближайшее напоминание; нечего напоминать или выключено: снять. */
    fun reschedule(context: Context) {
        val app = context.applicationContext
        try {
            val cal = Calendar.getInstance()
            val plan = nextPlan(app, cal)
            if (plan == null) {
                cancel(app)
                return
            }
            val delay = HolidayNotifyPlanner.delayMinutes(plan.daysUntilFire, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
            val request = OneTimeWorkRequest.Builder(HolidayNotifyWorker::class.java)
                .setInitialDelay(delay, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(app).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        } catch (e: Exception) {
            // Напоминание необязательно: сбой планировщика не должен ронять экран настроек
            Log.e(TAG, "Не удалось поставить напоминание о каникулах: ${e.javaClass.simpleName}")
        }
    }

    fun cancel(context: Context) {
        try {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
        } catch (e: Exception) {
            Log.e(TAG, "Не удалось снять напоминание о каникулах: ${e.javaClass.simpleName}")
        }
    }

    /** При запуске приложения с входом: если уведомления включены, задача должна стоять и быть пересчитана. */
    fun ensure(context: Context) {
        if (HolidaySettings.notifyEnabled(context)) reschedule(context)
    }
}

/** Срабатывание напоминания: показывает уведомление (если сегодня тот самый день), запоминает его и ставит следующее. Никаких retry. */
class HolidayNotifyWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext
        try {
            val plan = HolidayNotifyScheduler.nextPlan(app)
            if (plan != null && plan.daysUntilFire == 0) {
                HolidayNotifier.show(app, plan)
                // Отметка ставится и при неудаче (нет разрешения): иначе то же напоминание ставилось бы снова и снова
                HolidaySettings.setLastNotifiedKey(app, plan.key)
            }
            HolidayNotifyScheduler.reschedule(app)
        } catch (e: Exception) {
            Log.e("HolidayNotifier", "Напоминание о каникулах: ${e.javaClass.simpleName}")
        }
        return Result.success()
    }
}
