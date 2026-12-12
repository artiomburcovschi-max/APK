package com.agenda.client

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.util.TimeZone

/**
 * Вкладка «Главная»: что сейчас (урок или перемена), новые оценки и домашка на ближайшие дни.
 * Что показывать, решает HomeLogic (под тестами); здесь отрисовка и секундный тик карточки «сейчас»,
 * который работает, пока экран на виду.
 */
class HomeFragment : Fragment(R.layout.fragment_home) {

    private class Views(root: View) {
        val status: TextView = root.findViewById(R.id.tvHomeStatus)
        val refresh: Button = root.findViewById(R.id.btnHomeRefresh)
        val progressPanel: View = root.findViewById(R.id.homeProgressPanel)
        val progressPercent: TextView = root.findViewById(R.id.tvHomeProgressPercent)
        val progressHide: Button = root.findViewById(R.id.btnHomeProgressHide)
        val progressBar: LinearProgressIndicator = root.findViewById(R.id.homeProgressBar)
        val smooth = SmoothProgress(progressBar) // плавное движение полоски
        val holidayCard: View = root.findViewById(R.id.cardHomeHoliday)
        val holidayTitle: TextView = root.findViewById(R.id.tvHomeHolidayTitle)
        val holidayDetail: TextView = root.findViewById(R.id.tvHomeHolidayDetail)
        val holidayHide: TextView = root.findViewById(R.id.tvHomeHolidayHide)
        val liveCard: View = root.findViewById(R.id.cardHomeLive)
        val liveTitle: TextView = root.findViewById(R.id.tvHomeLiveTitle)
        val countdown: TextView = root.findViewById(R.id.tvHomeCountdown)
        val caption: TextView = root.findViewById(R.id.tvHomeLiveCaption)
        val next: TextView = root.findViewById(R.id.tvHomeLiveNext)
        val recentEmpty: TextView = root.findViewById(R.id.tvHomeRecentEmpty)
        val recentContainer: LinearLayout = root.findViewById(R.id.homeRecentContainer)
        val allRecent: Button = root.findViewById(R.id.btnHomeAllRecent)
        val hwEmpty: TextView = root.findViewById(R.id.tvHomeHwEmpty)
        val hwContainer: LinearLayout = root.findViewById(R.id.homeHwContainer)
        val allHw: Button = root.findViewById(R.id.btnHomeAllHw)
    }

    private var host: AppHost? = null
    private var ui: Views? = null
    private var renderedHwDate = "" // дата, по которой сейчас нарисована домашка
    private var renderedHintDate = "" // день, на который посчитана строка про каникулы
    private val handler = Handler(Looper.getMainLooper())

    private val ticker = object : Runnable {
        override fun run() {
            updateLive()
            // Экран мог остаться открытым в 14:25 (или в полночь): актуальная дата сменилась, ДЗ перерисовываем
            val h = host
            if (h != null && ui != null && HomeworkLogic.relevantDate(h.extras.lessons) != renderedHwDate) renderHomework()
            if (ui != null && DiaryLogic.todayIso() != renderedHintDate) renderHoliday() // наступил новый день
            // следующий тик на границе секунды: цифры меняются ровно
            handler.postDelayed(this, 1000L - System.currentTimeMillis() % 1000L + 15L)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val h = requireActivity() as AppHost
        host = h
        val views = Views(view)
        ui = views

        views.refresh.setOnClickListener { h.requestRefresh() }
        views.progressHide.setOnClickListener { h.hideProgress() }
        views.liveCard.setOnClickListener { h.openSection(Section.SCHEDULE) }
        views.allRecent.setOnClickListener { h.openSection(Section.RECENT) }
        views.allHw.setOnClickListener { h.openSection(Section.HOMEWORK) }
        views.holidayCard.setOnClickListener { h.openSection(Section.HOLIDAYS) }
        views.holidayHide.setOnClickListener { h.openSection(Section.SETTINGS) } // скрыть подсказку или включить напоминание можно там

        renderStatus()
        renderHoliday()
        renderHomework()
        loadRecent()
        updateLive()

        // Подписка снимается сама вместе с экраном (observeState).
        // Статус перерисовываем на каждый тик обновления, остальное только когда обновление закончилось.
        var wasLoading = h.progress != null
        h.observeState(viewLifecycleOwner) {
            val loading = h.progress != null
            renderStatus()
            if (wasLoading && !loading) {
                renderHomework()
                loadRecent()
                updateLive()
            }
            wasLoading = loading
        }
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        // пока экрана не было, данные могли обновиться, а день смениться; в «Настройках» могли скрыть подсказку о каникулах
        renderStatus()
        renderHomework()
        renderHoliday()
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    // ---------- каникулы ----------

    /**
     * Карточка про каникулы под «Урок сейчас» (идут или начнутся через 14 дней и меньше). Далеко, год не известен, всё позади
     * или подсказка выключена в «Настройках»: карточки нет.
     */
    private fun renderHoliday() {
        val views = ui ?: return
        val today = DiaryLogic.todayIso()
        renderedHintDate = today
        val card = if (HolidaySettings.homeHintEnabled(requireContext())) SchoolYearLogic.homeCard(SchoolYearLogic.planFor(today), today) else null
        if (card == null) {
            views.holidayCard.visibility = View.GONE
            return
        }
        views.holidayTitle.text = card.title
        views.holidayDetail.text = card.detail
        views.holidayCard.visibility = View.VISIBLE
    }

    // ---------- статус ----------

    private fun renderStatus() {
        val h = host ?: return
        val views = ui ?: return
        val progress = h.progress
        // Процент показывает панель с полоской; в строке статуса он появляется, только если панель скрыта
        views.status.text = RefreshStatusText.line(h.status, progress?.percent, h.progressHidden)
        views.refresh.isEnabled = progress == null

        // Панель видна, пока идёт обновление и человек её не скрыл
        if (progress != null && !h.progressHidden) {
            views.progressPanel.visibility = View.VISIBLE
            views.progressPercent.text = "${progress.percent}%"
            views.smooth.setTarget(progress.percent)
        } else {
            views.progressPanel.visibility = View.GONE
            views.smooth.cancel() // следующее обновление начнёт полоску с нуля
        }
    }

    // ---------- что сейчас ----------

    private fun updateLive() {
        val h = host ?: return
        val views = ui ?: return
        val now = System.currentTimeMillis()
        val zone = TimeZone.getDefault()

        val state = LessonClock.stateAt(h.extras.lessons, now, zone)
        val info = LessonClock.info(state, now, zone)

        views.liveTitle.text = info.title

        val countdown = info.countdownMs
        if (countdown == null) {
            views.countdown.visibility = View.GONE
        } else {
            views.countdown.visibility = View.VISIBLE
            views.countdown.text = LessonClock.formatRemaining(countdown)
            // перемена зелёная, урок синий: как в «Расписании»
            val colorRes = if (state is ClockState.Break) R.color.grade_excellent else R.color.wyg_primary
            views.countdown.setTextColor(ContextCompat.getColor(requireContext(), colorRes))
        }

        views.caption.text = info.caption
        views.caption.visibility = if (info.caption.isEmpty()) View.GONE else View.VISIBLE
        views.next.text = info.nextLine.orEmpty()
        views.next.visibility = if (info.nextLine == null) View.GONE else View.VISIBLE
    }

    // ---------- новые оценки ----------

    private fun loadRecent() {
        val h = host ?: return
        // База читается не в главном потоке: запись очередного обновления может её ненадолго занять
        Thread {
            val items = try { HomeLogic.recentToShow(h.recentGrades()) } catch (e: Exception) { emptyList() }
            activity?.runOnUiThread {
                if (isAdded && ui != null) renderRecent(items)
            }
        }.start()
    }

    private fun renderRecent(items: List<FeedItem>) {
        val views = ui ?: return
        views.recentContainer.removeAllViews()
        views.recentEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        val inflater = LayoutInflater.from(requireContext())
        for (item in items) {
            val row = inflater.inflate(R.layout.item_recent, views.recentContainer, false)
            row.findViewById<TextView>(R.id.tvRecentScore).apply {
                text = item.score.toString()
                val pill = if (Descriptors.isDescriptorScore(item.subject, item.score)) {
                    ContextCompat.getColor(context, R.color.wyg_text_secondary) // не оценка 1–10: без цвета оценки
                } else {
                    GradeColors.forScore(context, item.score.toDouble())
                }
                UiStyle.tintPill(this, pill)
            }
            row.findViewById<TextView>(R.id.tvRecentSubject).text = item.subject
            row.findViewById<TextView>(R.id.tvRecentWhen).text = RecentFeed.subtitle(item)
            views.recentContainer.addView(row)
        }
    }

    // ---------- домашка ----------

    private fun renderHomework() {
        val h = host ?: return
        val views = ui ?: return
        // После 14:25 (когда уроки кончились) актуальное ДЗ уже завтрашнее: одна функция с экраном «Домашка»
        val today = HomeworkLogic.relevantDate(h.extras.lessons)
        renderedHwDate = today
        val doneStore = HomeworkDoneStore(requireContext(), ChildStore(requireContext()).profileKey())
        val done = doneStore.load(today)
        // Несделанные идут первыми, выполненные после них (приглушены): видно, что ещё осталось
        val items = HomeLogic.homeworkSoon(h.extras, today, done = done)
        views.hwContainer.removeAllViews()
        views.hwEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        val inflater = LayoutInflater.from(requireContext())
        for (item in items) {
            val row = inflater.inflate(R.layout.item_home_hw, views.hwContainer, false)
            val whenText = row.findViewById<TextView>(R.id.tvHomeHwWhen)
            val text = row.findViewById<TextView>(R.id.tvHomeHwText)
            val check = row.findViewById<CheckBox>(R.id.cbHomeHwDone)
            whenText.text = item.dayTitle + " · " + item.subject
            text.text = item.text

            check.isChecked = HomeworkDoneLogic.isDone(done, item.doneKey)
            HwDoneStyle.apply(row, listOf(text), check.isChecked)
            check.setOnCheckedChangeListener { _, isChecked ->
                doneStore.setDone(item.doneKey, isChecked)
                // порядок меняется: сделанное уходит в конец, видно следующее несделанное; перерисовываем не посреди нажатия
                check.post { renderHomework() }
            }
            views.hwContainer.addView(row)
        }
    }

    override fun onDestroyView() {
        handler.removeCallbacks(ticker)
        host = null
        ui?.smooth?.cancel()
        ui = null
        super.onDestroyView()
    }
}
