package com.agenda.client

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.tabs.TabLayout
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Раздел «Аналитика»: три вкладки.
 *  «Обзор»: общий средний, средние по предметам и динамика (если у предмета есть теза, средний идёт уже с ней).
 *  «Цель»: что нужно получить по предмету, чтобы дойти до целевого среднего (экран в GoalTab).
 *  «Сессия»: тезы по предметам: средний, теза, итог; тезу можно отметить или изменить, если портал её ещё не отдал.
 * Данные берём из кэша (там уже лежат оценки вместе с датами), в сеть не ходим.
 * Семестр выбирается один раз сверху и действует на все вкладки.
 */
class AnalyticsFragment : Fragment(R.layout.fragment_analytics) {

    private var items: List<SubjectGrades> = emptyList() // только предметы с настоящими оценками (без дескрипторов)
    private var descriptorItems: List<SubjectGrades> = emptyList() // предметы с баллами по дескрипторам: в средние не входят
    private var includeTextMarks = false
    private var semesters: List<String> = emptyList()
    private var semesterIndex = 0
    private var tabIndex = 0
    private lateinit var goalTab: GoalTab
    private lateinit var thesisStore: ThesisStore
    private var overallAnim: ValueAnimator? = null // счётчик общего среднего: гасим при уходе с экрана

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val profile = ChildStore(requireContext()).profileKey() // данные выбранного ребёнка
        val all = SnapshotCache(requireContext(), profile).load()
        // Текстовые оценки (Foarte bine...) попадают в средние, график и цели только при включённой настройке
        includeTextMarks = TextMarksSettings.includeInAverage(requireContext())
        items = TextMarks.withMarks(Descriptors.marksOnly(all), includeTextMarks)
        descriptorItems = all.filter { Descriptors.isDescriptorSubject(it) }
        thesisStore = ThesisStore(requireContext(), profile)
        goalTab = GoalTab(view, GoalStore(requireContext(), profile), thesisStore)
        setupTabs(view, savedInstanceState?.getInt(KEY_TAB) ?: 0)
        // семестры, в которых есть хотя бы одна оценка; по умолчанию показываем самый свежий
        semesters = items.filter { it.scores.isNotEmpty() }.map { it.semester }.distinct()
        val last = (semesters.size - 1).coerceAtLeast(0)
        semesterIndex = (savedInstanceState?.getInt(KEY_SEMESTER) ?: last).coerceIn(0, last)

        view.findViewById<Button>(R.id.btnSemester).setOnClickListener {
            if (semesters.size > 1) {
                semesterIndex = (semesterIndex + 1) % semesters.size
                render(view)
            }
        }
        render(view)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SEMESTER, semesterIndex)
        outState.putInt(KEY_TAB, tabIndex)
    }

    private fun setupTabs(root: View, initial: Int) {
        val tabs = root.findViewById<TabLayout>(R.id.tabs)
        tabIndex = initial.coerceIn(0, 2)
        showTab(root)
        // Сначала выбираем вкладку, и только потом вешаем слушатель: иначе выбор вызовет его сам
        tabs.getTabAt(tabIndex)?.select()
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                tabIndex = tab?.position ?: return
                showTab(root)
            }

            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
    }

    private fun showTab(root: View) {
        root.findViewById<View>(R.id.overviewContent).visibility =
            if (tabIndex == 0) View.VISIBLE else View.GONE
        root.findViewById<View>(R.id.goalContent).visibility =
            if (tabIndex == 1) View.VISIBLE else View.GONE
        root.findViewById<View>(R.id.sessionContent).visibility =
            if (tabIndex == 2) View.VISIBLE else View.GONE
    }

    private fun render(root: View) {
        val tvSemester = root.findViewById<TextView>(R.id.tvSemester)
        val tvOverall = root.findViewById<TextView>(R.id.tvOverall)
        val tvInfo = root.findViewById<TextView>(R.id.tvInfo)
        val tvChartHint = root.findViewById<TextView>(R.id.tvChartHint)
        val chart = root.findViewById<LineChartView>(R.id.chart)
        val chartCard = root.findViewById<View>(R.id.chartCard)
        val container = root.findViewById<LinearLayout>(R.id.subjectsContainer)
        val btnSemester = root.findViewById<Button>(R.id.btnSemester)

        container.removeAllViews()

        if (semesters.isEmpty()) {
            tvSemester.text = ""
            tvOverall.text = "—"
            tvInfo.text = "Пока нет данных. Обнови оценки в разделе «Оценки»."
            tvChartHint.text = ""
            chartCard.visibility = View.GONE
            btnSemester.visibility = View.GONE
            goalTab.bind("", emptyList(), emptyList())
            renderSession(root, "", emptyList())
            return
        }

        val semester = semesters[semesterIndex]
        val current = items.filter { it.semester == semester }
        goalTab.bind(semester, current, items)
        renderSession(root, semester, current)
        tvSemester.text = semester.ifEmpty { "Семестр" }
        btnSemester.visibility = if (semesters.size > 1) View.VISIBLE else View.GONE

        // общий и по предметам; теза (с портала или введённая вручную) входит в итог предмета, а он в общий средний
        val manual = thesisStore.all()
        val averages = Stats.subjectAverages(current) { SessionLogic.thesisOf(it, manual)?.value }
        val overall = Stats.overall(averages)
        overallAnim?.cancel()
        if (overall == null) {
            tvOverall.text = "—"
        } else {
            // Счётчик «набегает» от нуля до значения; в конце ставим точный текст, чтобы округление float не подвело
            val exact = String.format(Locale.US, "%.2f", overall)
            overallAnim = ValueAnimator.ofFloat(0f, overall.toFloat()).apply {
                duration = 700
                interpolator = DecelerateInterpolator()
                addUpdateListener { tvOverall.text = String.format(Locale.US, "%.2f", it.animatedValue as Float) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) { tvOverall.text = exact }
                })
                start()
            }
        }
        if (overall != null) tvOverall.setTextColor(GradeColors.forScore(requireContext(), overall))

        // динамика: только по оценкам, у которых известна дата
        val totalGrades = current.sumOf { it.scores.size }
        val dated = Stats.datedGrades(current)
        val skipped = Descriptors.note(Descriptors.namesOf(descriptorItems.filter { it.semester == semester }))
        val marksNote = if (includeTextMarks && current.any { it.textMarks.isNotEmpty() }) TextMarks.scaleNote() else null
        val thesisNote = if (averages.any { it.thesis != null }) "В среднем учтены тезы: итог предмета это среднее между средним баллом и тезой." else null
        tvInfo.text = "Оценок с известной датой: ${dated.size} из $totalGrades" +
            (skipped?.let { "\n$it" } ?: "") + (marksNote?.let { "\n$it" } ?: "") + (thesisNote?.let { "\n$it" } ?: "")

        val trend = Stats.runningOverall(dated)
        if (trend.size >= 2) {
            chartCard.visibility = View.VISIBLE
            chart.setData(
                trend.map { it.value.toFloat() },
                trend.map { GradeDates.toShort(it.date) ?: "" }
            )
            tvChartHint.text = "Динамика общего среднего (по оценкам с датой)"
        } else {
            chartCard.visibility = View.GONE
            tvChartHint.text = "График появится, когда накопится минимум 2 оценки с датой"
        }

        // строки по предметам: сначала самые сильные
        val inflater = LayoutInflater.from(requireContext())
        for ((rowIndex, avg) in averages.sortedByDescending { it.average }.withIndex()) {
            val row = inflater.inflate(R.layout.item_subject_avg, container, false)
            row.findViewById<TextView>(R.id.tvAvgName).text = avg.subject
            val value = SpannableStringBuilder(
                if (avg.thesis == null) String.format(Locale.US, "%.2f  ·  оценок: %d", avg.average, avg.count)
                else String.format(Locale.US, "%.2f  ·  теза %d (без неё %.2f)  ·  оценок: %d", avg.average, avg.thesis, avg.rawAverage, avg.count)
            )
            val trend = Trend.of(current.firstOrNull { it.subject == avg.subject }?.scores.orEmpty())
            val arrow = Trend.arrow(trend.direction)
            if (arrow.isNotEmpty()) {
                value.append("  ")
                val start = value.length
                value.append(arrow)
                value.setSpan(
                    ForegroundColorSpan(GradeColors.forTrend(requireContext(), trend.direction)),
                    start, value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            row.findViewById<TextView>(R.id.tvAvgValue).text = value
            val bar = row.findViewById<ProgressBar>(R.id.pbAvg)
            val target = (avg.average * 10).roundToInt().coerceIn(0, 100)
            bar.progress = 0
            bar.progressTintList = ColorStateList.valueOf(GradeColors.forScore(requireContext(), avg.average))
            container.addView(row)

            // Каскадное появление: строка проявляется, полоска заполняется (задержка растёт с номером строки, потолок 600 мс)
            val delay = (rowIndex * 50L).coerceAtMost(600L)
            row.alpha = 0f
            row.translationY = UiStyle.dp(requireContext(), 8).toFloat()
            row.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(300).start()
            bar.postDelayed({ bar.setProgress(target, true) }, delay + 150)
        }
    }

    // ---------- вкладка «Сессия» ----------

    /** Тезы по предметам выбранного семестра: средний, теза, итог. Нажатие на строку: выбрать или сменить тезу (если её не отдал портал). */
    private fun renderSession(root: View, semester: String, current: List<SubjectGrades>) {
        val summaryView = root.findViewById<TextView>(R.id.tvSessionSummary)
        val hintView = root.findViewById<TextView>(R.id.tvSessionHint)
        val container = root.findViewById<LinearLayout>(R.id.sessionContainer)
        container.removeAllViews()

        val rows = SessionLogic.rows(current, thesisStore.all())
        summaryView.text = SessionLogic.summaryText(SessionLogic.summary(rows))
        hintView.text = if (rows.isEmpty()) "" else
            "Нажми на предмет, чтобы отметить тезу или изменить её. Оценка с портала (если он её отдаёт) главнее и не меняется. " +
                "Введённая вручную хранится только на телефоне. Итог: среднее между средним баллом и тезой (вес тезы ${ThesisMath.WEIGHT_PERCENT}%)."

        val inflater = LayoutInflater.from(requireContext())
        for (row in rows) {
            val view = inflater.inflate(R.layout.item_session_row, container, false)
            view.findViewById<TextView>(R.id.tvSessionSubject).text = row.subject
            view.findViewById<TextView>(R.id.tvSessionNumbers).text = SessionLogic.numbersLine(row)
            val pill = view.findViewById<TextView>(R.id.tvSessionPill)
            pill.text = SessionLogic.pillText(row.thesis)
            if (row.thesis == null) {
                UiStyle.outlinePill(pill, ContextCompat.getColor(requireContext(), R.color.wyg_text_secondary))
            } else {
                UiStyle.outlinePill(pill, GradeColors.forScore(requireContext(), row.thesis.value.toDouble()))
            }
            view.setOnClickListener { chooseThesis(root, semester, row) }
            container.addView(view)
        }
    }

    private fun chooseThesis(root: View, semester: String, row: SessionRow) {
        if (row.thesis?.fromPortal == true) {
            Toast.makeText(requireContext(), "Эту оценку выставил портал: изменить её здесь нельзя.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Теза: ${row.subject}")
            .setSingleChoiceItems(SessionLogic.choiceLabels().toTypedArray(), SessionLogic.checkedIndex(row.thesis?.value)) { dialog, which ->
                val value = SessionLogic.thesisFromChoice(which)
                if (value == null) thesisStore.clear(semester, row.subject) else thesisStore.set(semester, row.subject, value)
                dialog.dismiss()
                render(root) // средние, «Цель» и «Сессия» пересчитываются по новой тезе
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    override fun onDestroyView() {
        overallAnim?.cancel()
        overallAnim = null
        super.onDestroyView()
    }

    private companion object {
        const val KEY_SEMESTER = "semester_index"
        const val KEY_TAB = "tab_index"
    }
}
