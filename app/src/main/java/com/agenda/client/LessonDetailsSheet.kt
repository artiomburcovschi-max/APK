package com.agenda.client

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * Нижняя шторка «Detalii lecție»: тема, сообщение учителя, оценка или пропуск, домашнее задание, ссылка на онлайн-урок.
 * Показывает только то, что учитель реально заполнил.
 *
 * Если урок уже открывали, сначала сразу видно сохранённое с пометкой «сохранено 5 мин назад», а поверх идёт обновление
 * с портала (см. AppHost.loadLessonDetails). Не вышло обновить (нет сети, страница портала не открыта): остаётся
 * сохранённое с пометкой и причиной, плюс кнопка «Обновить».
 */
object LessonDetailsSheet {

    fun show(context: Context, host: AppHost, lesson: Lesson) {
        val dialog = BottomSheetDialog(context)
        val pad = UiStyle.dp(context, 20)

        val root = LinearLayout(context)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(pad, pad, pad, pad + UiStyle.dp(context, 8))

        root.addView(text(context, lesson.subject, 20f, R.color.wyg_text_primary, bold = true))
        val whenText = listOfNotNull(
            GradeDates.toDisplay(lesson.date),
            "${lesson.order} урок",
            if (lesson.start.isNotEmpty() && lesson.end.isNotEmpty()) "${lesson.start}–${lesson.end}" else null,
            lesson.teacher.takeIf { it.isNotEmpty() }
        ).joinToString(" · ")
        root.addView(text(context, whenText, 13f, R.color.wyg_text_secondary).also { top(it, context, 2) })

        val status = text(context, "", 13f, R.color.wyg_text_secondary)
        status.visibility = View.GONE
        top(status, context, 8)
        root.addView(status)

        val body = LinearLayout(context)
        body.orientation = LinearLayout.VERTICAL
        root.addView(body)

        val scroll = ScrollView(context)
        scroll.addView(root)
        dialog.setContentView(scroll)

        fun setStatus(message: String?) {
            status.text = message.orEmpty()
            status.visibility = if (message.isNullOrEmpty()) View.GONE else View.VISIBLE
        }

        fun start() {
            body.removeAllViews()
            val saved = host.cachedLessonDetails(lesson)
            if (saved != null) {
                // Сохранённое видно сразу, пока идёт обновление
                render(context, body, saved.details)
                setStatus("Сохранено ${DetailsAge.label(saved.savedAt, System.currentTimeMillis())}. Обновляю…")
            } else {
                setStatus(null)
                val bar = ProgressBar(context)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.gravity = Gravity.CENTER_HORIZONTAL
                lp.topMargin = UiStyle.dp(context, 24)
                lp.bottomMargin = UiStyle.dp(context, 16)
                bar.layoutParams = lp
                body.addView(bar)
            }

            host.loadLessonDetails(lesson) { result ->
                if (!dialog.isShowing) return@loadLessonDetails // шторку уже закрыли
                body.removeAllViews()
                when (result) {
                    is DetailsResult.Ok -> {
                        render(context, body, result.details)
                        val age = DetailsAge.label(result.savedAt, System.currentTimeMillis())
                        when {
                            result.refreshError != null -> {
                                // показано сохранённое, обновить не вышло: говорим, от какого времени и почему
                                setStatus("Показаны сохранённые данные (${age}). ${result.refreshError.message}")
                                body.addView(retryButton(context) { start() })
                            }
                            result.fromCache -> setStatus("Загружено $age")
                            else -> setStatus(null)
                        }
                    }
                    is DetailsResult.Failed -> {
                        setStatus(null)
                        body.addView(text(context, result.error.message, 15f, R.color.wyg_text_body).also { top(it, context, 16) })
                        body.addView(retryButton(context) { start() })
                    }
                }
            }
        }

        dialog.show()
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        start()
    }

    private fun retryButton(context: Context, onClick: () -> Unit): Button {
        val retry = Button(context)
        retry.text = "Обновить"
        retry.setOnClickListener { onClick() }
        top(retry, context, 12)
        return retry
    }

    private fun render(context: Context, body: LinearLayout, d: LessonDetails) {
        var any = false

        if (d.isSummative || d.isThesis) {
            val row = LinearLayout(context)
            row.orientation = LinearLayout.HORIZONTAL
            row.addView(pill(context, if (d.isSummative) "Суммативная" else "Теза"))
            if (d.isSummative && d.isThesis) row.addView(pill(context, "Теза").also { left(it, context, 8) })
            top(row, context, 12)
            body.addView(row)
            any = true
        }

        if (d.topic.isNotEmpty()) {
            section(context, body, "Тема урока", d.topic); any = true
        }

        if (d.gradeText.isNotEmpty()) {
            val absent = d.gradeText.equals("a", ignoreCase = true)
            body.addView(label(context, "Оценка / пропуск"))
            val v = TextView(context)
            v.text = if (absent) "Пропуск" else d.gradeText
            v.textSize = 16f
            UiStyle.tintPill(v, ContextCompat.getColor(context, if (absent) R.color.grade_bad else R.color.wyg_primary))
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = UiStyle.dp(context, 4)
            v.layoutParams = lp
            body.addView(v)
            any = true
        }

        if (d.teacherMessage.isNotEmpty()) {
            section(context, body, "Сообщение учителя", d.teacherMessage); any = true
        }

        if (d.homeworkText.isNotEmpty()) {
            section(context, body, "Домашнее задание", d.homeworkText)
            val meta = listOfNotNull(
                d.homeworkFor?.let { GradeDates.toDisplay(it) }?.let { "На $it" },
                d.homeworkPostedRaw.takeIf { it.isNotEmpty() }?.let { "задано $it" }
            ).joinToString(" · ")
            if (meta.isNotEmpty()) body.addView(text(context, meta, 12f, R.color.wyg_text_secondary).also { top(it, context, 2) })
            any = true
        }

        d.meetingLink?.let { link ->
            val b = Button(context)
            b.text = "Открыть онлайн-урок"
            b.setOnClickListener {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(context, "Не нашлось приложения, чтобы открыть ссылку", Toast.LENGTH_LONG).show()
                }
            }
            top(b, context, 16)
            body.addView(b)
            any = true
        }

        if (!any) body.addView(text(context, "Учитель пока ничего не заполнил для этого урока", 15f, R.color.wyg_text_secondary).also { top(it, context, 16) })
    }

    // ---------- мелкие помощники ----------

    private fun section(context: Context, body: LinearLayout, title: String, content: String) {
        body.addView(label(context, title))
        body.addView(text(context, content, 15f, R.color.wyg_text_primary).also {
            it.setTextIsSelectable(true) // текст задания удобно копировать
            top(it, context, 4)
        })
    }

    private fun label(context: Context, s: String): TextView =
        text(context, s, 12f, R.color.wyg_text_secondary, bold = true).also { top(it, context, 16) }

    private fun pill(context: Context, s: String): TextView {
        val v = TextView(context)
        v.text = s
        v.textSize = 13f
        UiStyle.tintPill(v, ContextCompat.getColor(context, R.color.wyg_accent_text))
        return v
    }

    private fun text(context: Context, s: String, size: Float, colorRes: Int, bold: Boolean = false): TextView {
        val v = TextView(context)
        v.text = s
        v.textSize = size
        v.setTextColor(ContextCompat.getColor(context, colorRes))
        if (bold) v.setTypeface(v.typeface, android.graphics.Typeface.BOLD)
        return v
    }

    private fun top(v: View, context: Context, dp: Int) {
        val lp = (v.layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = UiStyle.dp(context, dp)
        v.layoutParams = lp
    }

    private fun left(v: View, context: Context, dp: Int) {
        val lp = (v.layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.marginStart = UiStyle.dp(context, dp)
        v.layoutParams = lp
    }
}
