package com.agenda.client

import android.os.Bundle
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.Button
import android.widget.TextView
import com.google.android.material.progressindicator.LinearProgressIndicator
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Раздел «Оценки»: список предметов и кнопка «Обновить». Данные берёт у MainActivity. */
class GradesFragment : Fragment(R.layout.fragment_grades) {

    private val adapter = SubjectAdapter()
    private var host: AppHost? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val h = requireActivity() as AppHost
        host = h

        val rv = view.findViewById<RecyclerView>(R.id.rvGrades)
        rv.layoutManager = LinearLayoutManager(requireContext())
        rv.adapter = adapter
        // Каскадное появление карточек: запускаем один раз, когда в списке впервые появились данные
        // (render() вызывается каждую секунду во время обновления, повторять анимацию нельзя)
        rv.layoutAnimation = AnimationUtils.loadLayoutAnimation(requireContext(), R.anim.layout_list_enter)
        var enterPlayed = false

        val tvStatus = view.findViewById<TextView>(R.id.tvStatus)
        view.findViewById<Button>(R.id.btnRefresh).setOnClickListener { h.requestRefresh() }

        val panel = view.findViewById<View>(R.id.progressPanel)
        val tvPercent = view.findViewById<TextView>(R.id.tvProgressPercent)
        val bar = view.findViewById<LinearProgressIndicator>(R.id.progressBar)
        val smooth = SmoothProgress(bar).also { smoothBar = it }
        view.findViewById<Button>(R.id.btnProgressHide).setOnClickListener { h.hideProgress() }

        fun render() {
            adapter.teachers = TeacherLookup.bySubject(h.extras.dosar)
            adapter.submit(h.grades)
            if (!enterPlayed && h.grades.isNotEmpty()) {
                enterPlayed = true
                rv.scheduleLayoutAnimation()
            }
            tvStatus.text = h.status

            // Панель видна, пока идёт обновление и человек её не скрыл (строка статуса с процентом остаётся всегда)
            val progress = h.progress
            if (progress != null && !h.progressHidden) {
                panel.visibility = View.VISIBLE
                tvPercent.text = "${progress.percent}%"
                smooth.setTarget(progress.percent)
            } else {
                panel.visibility = View.GONE
                smooth.cancel() // следующее обновление начнёт полоску с нуля
            }
        }
        h.setStateListener { render() }
        render()
    }

    private var smoothBar: SmoothProgress? = null

    override fun onDestroyView() {
        smoothBar?.cancel()
        smoothBar = null
        // Отписываемся, иначе Activity держит ссылку на мёртвый экран
        host?.setStateListener(null)
        host = null
        super.onDestroyView()
    }
}
