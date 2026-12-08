package com.agenda.client

import android.content.Context
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.BulletSpan
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat

/**
 * ScrollView, который не вырастает выше заданного предела: короткий текст занимает ровно свою высоту,
 * длинный упирается в предел и прокручивается.
 */
class MaxHeightScrollView(context: Context, private val maxHeightPx: Int) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(maxHeightPx, View.MeasureSpec.AT_MOST))
    }
}

/**
 * Окно «Что нового». Текст не обрезается: список лежит в прокручиваемой области, которая занимает не больше
 * WhatsNewLayout.MAX_HEIGHT_PERCENT высоты экрана, а заголовок и кнопка «Понятно» всегда на виду.
 * Каждый пункт это абзац с маркером, длинные строки переносятся с отступом под маркер.
 */
object WhatsNewDialog {

    fun show(context: Context, versionName: String?, items: List<String>) {
        val dm = context.resources.displayMetrics
        val pad = (20 * dm.density).toInt()
        val gap = (10 * dm.density).toInt()

        val text = TextView(context)
        text.text = bulletList(items, gap, ContextCompat.getColor(context, R.color.wyg_text_primary))
        text.textSize = 15f
        text.setLineSpacing(0f, 1.1f)
        text.setTextColor(ContextCompat.getColor(context, R.color.wyg_text_primary))
        text.setTextIsSelectable(true) // пункт можно скопировать
        text.setPadding(pad, pad / 2, pad, pad / 2)

        val scroll = MaxHeightScrollView(context, WhatsNewLayout.maxBodyHeightPx(dm.heightPixels))
        scroll.addView(text)

        AlertDialog.Builder(context)
            .setTitle(if (versionName.isNullOrBlank()) "Что нового" else "Что нового в $versionName")
            .setView(scroll)
            .setPositiveButton("Понятно", null)
            .show()
    }

    /** Абзац на пункт с маркером; между пунктами пустая строка. */
    private fun bulletList(items: List<String>, gapPx: Int, color: Int): CharSequence {
        val builder = SpannableStringBuilder()
        for ((index, item) in items.withIndex()) {
            if (index > 0) builder.append("\n\n")
            val start = builder.length
            builder.append(item)
            builder.setSpan(BulletSpan(gapPx, color), start, builder.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return builder
    }
}
