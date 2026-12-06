package com.agenda.client

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment

class HomeworkFragment : Fragment(R.layout.fragment_homework) {

    private var host: AppHost? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val h = requireActivity() as AppHost
        host = h

        val container = view.findViewById<LinearLayout>(R.id.homeworkContainer)
        val tvEmpty = view.findViewById<TextView>(R.id.tvHomeworkEmpty)
        val tvProgress = view.findViewById<TextView>(R.id.tvHomeworkProgress)
        // Отметки «Сделано» этого ребёнка: только на телефоне
        val doneStore = HomeworkDoneStore(requireContext(), ChildStore(requireContext()).profileKey())

        fun render() {
            container.removeAllViews()
            val today = HomeworkLogic.relevantDate(h.extras.lessons) // после 14:25 актуальное ДЗ уже завтрашнее
            val rows = HomeworkLogic.rows(h.extras, today)
            tvEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE

            var done = doneStore.load(today)
            fun showProgress() {
                val line = HomeworkDoneLogic.progressLine(HomeworkDoneLogic.progress(rows, done))
                tvProgress.text = line.orEmpty()
                tvProgress.visibility = if (line == null) View.GONE else View.VISIBLE
            }
            showProgress()

            val inflater = LayoutInflater.from(requireContext())
            for (row in rows) {
                when (row) {
                    is HwRow.Section -> container.addView(
                        (inflater.inflate(R.layout.item_hw_header, container, false) as TextView).apply {
                            text = row.title
                            textSize = 20f
                            setTextColor(ContextCompat.getColor(context, R.color.wyg_text_primary))
                            setPadding(0, dp(if (container.childCount == 0) 4 else 20), 0, 0)
                        }
                    )
                    is HwRow.DateHeader -> container.addView(
                        (inflater.inflate(R.layout.item_hw_header, container, false) as TextView).apply {
                            // дата «таблеткой»: ряд заданий по дням читается как список
                            text = row.title
                            textSize = 13f
                            setTextColor(ContextCompat.getColor(context, R.color.wyg_accent_text))
                            setBackgroundResource(R.drawable.bg_chip)
                            setPadding(dp(12), dp(5), dp(12), dp(5))
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply {
                                topMargin = dp(14)
                                bottomMargin = dp(8)
                            }
                        }
                    )
                    is HwRow.Item -> container.addView(
                        inflater.inflate(R.layout.item_hw_item, container, false).also { card ->
                            val subject = card.findViewById<TextView>(R.id.tvHwSubject)
                            val text = card.findViewById<TextView>(R.id.tvHwText)
                            val check = card.findViewById<CheckBox>(R.id.cbHwDone)
                            subject.text = row.subject
                            text.text = row.text

                            // Выполненное приглушено и зачёркнуто: сразу видно, что ещё осталось сделать
                            val key = HomeworkDoneLogic.key(row.date, row.subject, row.text)
                            check.isChecked = HomeworkDoneLogic.isDone(done, key)
                            HwDoneStyle.apply(card, listOf(subject, text), check.isChecked)
                            check.setOnCheckedChangeListener { _, isChecked ->
                                doneStore.setDone(key, isChecked)
                                done = HomeworkDoneLogic.with(done, key, isChecked)
                                HwDoneStyle.apply(card, listOf(subject, text), isChecked)
                                showProgress()
                            }
                        }
                    )
                }
            }
        }
        render()
        ScreenRefresh.listen(h) { render() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroyView() {
        host?.setStateListener(null)
        host = null
        super.onDestroyView()
    }
}
