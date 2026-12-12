package com.agenda.client

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.RadioGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment

/** Раздел «Настройки»: тема оформления, уведомление «Урок сейчас», уведомления об оценках и анонимная статистика. */
class SettingsFragment : Fragment(R.layout.fragment_settings) {

    private val idToMode = mapOf(
        R.id.rbThemeSystem to ThemeMode.SYSTEM,
        R.id.rbThemeLight to ThemeMode.LIGHT,
        R.id.rbThemeDark to ThemeMode.DARK
    )

    private var notifySwitch: SwitchCompat? = null
    private var notifyListener: CompoundButton.OnCheckedChangeListener? = null
    private var gradeSwitch: SwitchCompat? = null
    private var gradeListener: CompoundButton.OnCheckedChangeListener? = null
    private var holidaySwitch: SwitchCompat? = null
    private var holidayListener: CompoundButton.OnCheckedChangeListener? = null
    private var holidayDays: RadioGroup? = null

    /** Радиокнопки «за сколько дней» по значению: 0 = в день начала каникул. */
    private val holidayDayIds = linkedMapOf(
        0 to R.id.rbHolidayDay0, 1 to R.id.rbHolidayDay1, 2 to R.id.rbHolidayDay2, 3 to R.id.rbHolidayDay3
    )

    /** Какой из двух переключателей ждёт ответа на запрос разрешения (одно системное разрешение на оба). */
    private enum class Pending { LESSON, GRADES, HOLIDAYS }
    private var pending: Pending? = null

    /** Ответ на запрос разрешения показывать уведомления (Android 13+). */
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val ctx = context?.applicationContext ?: return@registerForActivityResult
        val target = pending
        pending = null
        if (granted) {
            when (target) {
                Pending.LESSON -> LessonNotifier.setEnabled(ctx, true)
                Pending.GRADES -> GradeNotifier.setEnabled(ctx, true)
                Pending.HOLIDAYS -> {
                    HolidaySettings.setNotifyEnabled(ctx, true)
                    holidayDays?.visibility = View.VISIBLE
                }
                null -> Unit
            }
        } else {
            when (target) {
                Pending.LESSON -> setNotifySwitchSilently(false)
                Pending.GRADES -> setGradeSwitchSilently(false)
                Pending.HOLIDAYS -> setHolidaySwitchSilently(false)
                null -> Unit
            }
            Toast.makeText(
                ctx,
                "Без разрешения уведомление показать нельзя. Разрешить можно в настройках телефона.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ctx = requireContext().applicationContext
        val group = view.findViewById<RadioGroup>(R.id.rgTheme)

        // Сначала отмечаем текущий выбор, и только потом вешаем слушатель: иначе отметка сама его вызовет
        val current = ThemeSettings.load(ctx)
        group.check(idToMode.entries.first { it.value == current }.key)

        group.setOnCheckedChangeListener { _, checkedId ->
            val mode = idToMode[checkedId] ?: return@setOnCheckedChangeListener
            if (mode == ThemeSettings.load(ctx)) return@setOnCheckedChangeListener
            ThemeSettings.save(ctx, mode)   // сначала сохраняем: после apply Activity пересоздастся
            ThemeSettings.apply(mode)
        }

        // Уведомление «Урок сейчас»: включено, только если разрешено и в приложении, и в системе
        val notify = view.findViewById<SwitchCompat>(R.id.swLessonNotify)
        notifySwitch = notify
        notify.isChecked = LessonNotifier.isEnabled(ctx) && LessonNotifier.canPost(ctx) // отметка до слушателя
        val listener = CompoundButton.OnCheckedChangeListener { _, on ->
            if (!on) {
                LessonNotifier.setEnabled(ctx, false)
            } else if (needsPermission(ctx)) {
                pending = Pending.LESSON
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) // включим, когда разрешат
            } else {
                LessonNotifier.setEnabled(ctx, true)
            }
        }
        notifyListener = listener
        notify.setOnCheckedChangeListener(listener)

        // Полное обновление истории: заново листает все месяцы семестра (см. RefreshHistory)
        view.findViewById<Button>(R.id.btnFullRefresh).setOnClickListener {
            (requireActivity() as? AppHost)?.requestFullRefresh()
        }

        // Текстовые оценки в среднем: настройка читается при открытии «Оценок» и «Аналитики», пересчитывать тут нечего
        val textMarks = view.findViewById<SwitchCompat>(R.id.swTextMarks)
        textMarks.isChecked = TextMarksSettings.includeInAverage(ctx) // отметка до слушателя
        textMarks.setOnCheckedChangeListener { _, on -> TextMarksSettings.setIncludeInAverage(ctx, on) }

        // Уведомления о новых оценках и пропусках: тоже только если разрешено и в приложении, и в системе
        val gradeNotify = view.findViewById<SwitchCompat>(R.id.swGradeNotify)
        gradeSwitch = gradeNotify
        gradeNotify.isChecked = GradeNotifier.isEnabled(ctx) && LessonNotifier.canPost(ctx) // отметка до слушателя
        val gListener = CompoundButton.OnCheckedChangeListener { _, on ->
            if (!on) {
                GradeNotifier.setEnabled(ctx, false)
            } else if (needsPermission(ctx)) {
                pending = Pending.GRADES
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                GradeNotifier.setEnabled(ctx, true)
            }
        }
        gradeListener = gListener
        gradeNotify.setOnCheckedChangeListener(gListener)
        view.findViewById<View>(R.id.tvBackgroundHelp).setOnClickListener { openBackgroundSettings(ctx) }

        // Каникулы: подсказка на «Главной» (включена по умолчанию) и уведомление (выключено по умолчанию, нужно разрешение на Android 13+)
        val hint = view.findViewById<SwitchCompat>(R.id.swHolidayHint)
        hint.isChecked = HolidaySettings.homeHintEnabled(ctx) // отметка до слушателя
        hint.setOnCheckedChangeListener { _, on -> HolidaySettings.setHomeHintEnabled(ctx, on) }

        val holiday = view.findViewById<SwitchCompat>(R.id.swHolidayNotify)
        val days = view.findViewById<RadioGroup>(R.id.rgHolidayDays)
        holidaySwitch = holiday
        holidayDays = days
        holiday.isChecked = HolidaySettings.notifyEnabled(ctx) && LessonNotifier.canPost(ctx) // отметка до слушателя
        days.visibility = if (holiday.isChecked) View.VISIBLE else View.GONE
        days.check(holidayDayIds.getValue(HolidaySettings.notifyDaysBefore(ctx)))
        days.setOnCheckedChangeListener { _, checkedId ->
            val chosen = holidayDayIds.entries.firstOrNull { it.value == checkedId }?.key ?: return@setOnCheckedChangeListener
            HolidaySettings.setNotifyDaysBefore(ctx, chosen)
        }
        val hListener = CompoundButton.OnCheckedChangeListener { _, on ->
            if (!on) {
                HolidaySettings.setNotifyEnabled(ctx, false)
                days.visibility = View.GONE
            } else if (needsPermission(ctx)) {
                pending = Pending.HOLIDAYS
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) // включим, когда разрешат
            } else {
                HolidaySettings.setNotifyEnabled(ctx, true)
                days.visibility = View.VISIBLE
            }
        }
        holidayListener = hListener
        holiday.setOnCheckedChangeListener(hListener)
    }

    /**
     * «Не приходят уведомления?»: открывает системные настройки приложения, где на Xiaomi, Samsung и других прошивках снимается
     * ограничение фона (раздел «Батарея», пункт «Без ограничений»; на Xiaomi ещё «Автозапуск»). Самого разрешения на отключение
     * оптимизации батареи приложение не просит (оно требует отдельного разрешения в манифесте), решение остаётся за человеком.
     * Если экран приложения не открылся, пробуем общий список оптимизации батареи, потом просто настройки.
     */
    private fun openBackgroundSettings(ctx: Context) {
        val attempts = listOf(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in attempts) {
            try {
                startActivity(intent)
                Toast.makeText(
                    ctx,
                    "Открой «Батарея» (или «Энергосбережение») и выбери «Без ограничений». На Xiaomi включи ещё «Автозапуск».",
                    Toast.LENGTH_LONG
                ).show()
                return
            } catch (e: ActivityNotFoundException) {
                // этого экрана на прошивке нет: пробуем следующий
            } catch (e: SecurityException) {
                // тоже пробуем следующий
            }
        }
        Toast.makeText(ctx, "Не удалось открыть настройки телефона. Найди приложение в системных настройках вручную.", Toast.LENGTH_LONG).show()
    }

    /** На Android 13+ перед первым уведомлением нужно разрешение; раньше хватает общего выключателя. */
    private fun needsPermission(ctx: android.content.Context): Boolean =
        Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    /** Переставить переключатель, не запуская слушатель (иначе он снова пойдёт просить разрешение или выключать). */
    private fun setNotifySwitchSilently(checked: Boolean) {
        val s = notifySwitch ?: return
        s.setOnCheckedChangeListener(null)
        s.isChecked = checked
        s.setOnCheckedChangeListener(notifyListener)
    }

    private fun setHolidaySwitchSilently(checked: Boolean) {
        val s = holidaySwitch ?: return
        s.setOnCheckedChangeListener(null)
        s.isChecked = checked
        s.setOnCheckedChangeListener(holidayListener)
        holidayDays?.visibility = if (checked) View.VISIBLE else View.GONE
    }

    private fun setGradeSwitchSilently(checked: Boolean) {
        val s = gradeSwitch ?: return
        s.setOnCheckedChangeListener(null)
        s.isChecked = checked
        s.setOnCheckedChangeListener(gradeListener)
    }

    override fun onDestroyView() {
        notifySwitch = null
        notifyListener = null
        gradeSwitch = null
        gradeListener = null
        holidaySwitch = null
        holidayListener = null
        holidayDays = null
        super.onDestroyView()
    }
}
