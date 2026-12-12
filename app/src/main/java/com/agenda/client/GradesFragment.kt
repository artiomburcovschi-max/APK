package com.agenda.client

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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
        view.findViewById<View>(R.id.btnShareGrades).setOnClickListener { showShareDialog(h) }

        val panel = view.findViewById<View>(R.id.progressPanel)
        val tvPercent = view.findViewById<TextView>(R.id.tvProgressPercent)
        val bar = view.findViewById<LinearProgressIndicator>(R.id.progressBar)
        val smooth = SmoothProgress(bar).also { smoothBar = it }
        view.findViewById<Button>(R.id.btnProgressHide).setOnClickListener { h.hideProgress() }

        fun render() {
            adapter.teachers = TeacherLookup.bySubject(h.extras.dosar)
            adapter.includeTextMarks = TextMarksSettings.includeInAverage(requireContext())
            adapter.manualTheses = ThesisStore(requireContext(), ChildStore(requireContext()).profileKey()).all() // тезы, введённые вручную
            adapter.submit(h.grades)
            if (!enterPlayed && h.grades.isNotEmpty()) {
                enterPlayed = true
                rv.scheduleLayoutAnimation()
            }
            val progress = h.progress
            // Процент показывает панель с полоской; в строке статуса он появляется, только если панель скрыта
            tvStatus.text = RefreshStatusText.line(h.status, progress?.percent, h.progressHidden)

            // Панель видна, пока идёт обновление и человек её не скрыл
            if (progress != null && !h.progressHidden) {
                panel.visibility = View.VISIBLE
                tvPercent.text = "${progress.percent}%"
                smooth.setTarget(progress.percent)
            } else {
                panel.visibility = View.GONE
                smooth.cancel() // следующее обновление начнёт полоску с нуля
            }
        }
        h.observeState(viewLifecycleOwner) { render() }
        render()
    }

    private var smoothBar: SmoothProgress? = null

    /** «Скопировать» кладёт оценки в буфер обмена, «Отправить текстом» открывает системное окно выбора приложения. */
    private fun showShareDialog(h: AppHost) {
        val ctx = requireContext()
        val text = ShareText.grades(h.grades, TextMarksSettings.includeInAverage(ctx))
        if (h.grades.none { it.scores.isNotEmpty() || it.textMarks.isNotEmpty() }) {
            Toast.makeText(ctx, "Оценок пока нет", Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle("Поделиться оценками")
            .setItems(arrayOf("Скопировать", "Отправить текстом")) { _, which ->
                if (which == 0) {
                    val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Оценки", text))
                    Toast.makeText(ctx, "Оценки скопированы", Toast.LENGTH_SHORT).show()
                } else {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    try {
                        startActivity(Intent.createChooser(send, "Отправить оценки"))
                    } catch (e: ActivityNotFoundException) {
                        Toast.makeText(ctx, "Не нашлось приложения, чтобы отправить текст", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    override fun onDestroyView() {
        smoothBar?.cancel()
        smoothBar = null
        // Отписываемся, иначе Activity держит ссылку на мёртвый экран
        host = null
        super.onDestroyView()
    }
}
