package com.agenda.client

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment

/**
 * Раздел «Каникулы и учебный год»: где мы в году (семестр, дни до его конца) и список всех каникул со статусом
 * (прошли / идут сейчас / через N дней). Даты и счёт дней в SchoolYearLogic (чистый Kotlin под тестами), здесь только показ.
 * День смены считаем при открытии экрана и при возврате на него (onResume), чтобы после полуночи цифры не устаревали.
 */
class HolidaysFragment : Fragment(R.layout.fragment_holidays) {

    private var tvYear: TextView? = null
    private var tvEmpty: TextView? = null
    private var tvNotes: TextView? = null
    private var container: LinearLayout? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        tvYear = view.findViewById(R.id.tvHolidaysYear)
        tvEmpty = view.findViewById(R.id.tvHolidaysEmpty)
        tvNotes = view.findViewById(R.id.tvHolidaysNotes)
        container = view.findViewById(R.id.holidaysContainer)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val list = container ?: return
        val year = tvYear ?: return
        val empty = tvEmpty ?: return
        val notes = tvNotes ?: return
        list.removeAllViews()

        val today = DiaryLogic.todayIso()
        val plan = SchoolYearLogic.planFor(today)
        if (plan == null) {
            // Для этой даты в приложении нет структуры года: честно говорим, а не показываем чужие даты
            year.text = "Учебный год"
            empty.text = "Для сегодняшней даты в приложении нет структуры учебного года. Она появится в обновлении приложения."
            empty.visibility = View.VISIBLE
            notes.visibility = View.GONE
            return
        }
        empty.visibility = View.GONE

        val phase = SchoolYearLogic.phase(plan, today)
        year.text = "Учебный год ${plan.title}" + (phase?.let { "\n" + SchoolYearLogic.phaseText(it) } ?: "")

        val inflater = LayoutInflater.from(requireContext())
        for (row in SchoolYearLogic.rows(plan, today)) {
            val card = inflater.inflate(R.layout.item_holiday, list, false)
            card.findViewById<TextView>(R.id.tvHolidayTitle).text = row.holiday.kind.title
            card.findViewById<TextView>(R.id.tvHolidayDates).text = SchoolYearLogic.detailText(row)
            val status = card.findViewById<TextView>(R.id.tvHolidayStatus)
            status.text = SchoolYearLogic.statusText(row)
            val color = when (row.status) {
                HolidayStatus.ONGOING -> R.color.grade_excellent
                HolidayStatus.UPCOMING -> R.color.wyg_primary
                HolidayStatus.PAST -> R.color.wyg_text_hint
            }
            UiStyle.tintPill(status, ContextCompat.getColor(requireContext(), color))
            list.addView(card)
        }

        notes.text = plan.notes.joinToString("\n")
        notes.visibility = if (plan.notes.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun onDestroyView() {
        tvYear = null
        tvEmpty = null
        tvNotes = null
        container = null
        super.onDestroyView()
    }
}
