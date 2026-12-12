package com.agenda.client

import android.content.Context
import android.os.CountDownTimer
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.BulletSpan
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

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
 *
 * Первые WhatsNewCountdown.DELAY_SECONDS секунд окно закрыть нельзя (ни тапом вне окна, ни «Назад»), а кнопка неактивна и считает
 * «Понятно (3)», «Понятно (2)», «Понятно (1)». Потом кнопка включается, и окно закрывается как обычно. Таймер останавливается, когда окно
 * закрыто и когда уничтожается экран (поворот), поэтому ссылок на мёртвый экран он не держит.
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

        val dialog = AlertDialog.Builder(context)
            .setTitle(if (versionName.isNullOrBlank()) "Что нового(Крупное обновление!)" else "Что нового в $versionName")
            .setView(scroll)
            .setPositiveButton(WhatsNewCountdown.buttonLabel(WhatsNewCountdown.DELAY_SECONDS), null)
            .setCancelable(false) // «Назад» не закрывает, пока идёт отсчёт
            .create()
        dialog.setCanceledOnTouchOutside(false) // и тап вне окна тоже
        dialog.show()
        startCountdown(context, dialog)
    }

    /** Кнопка неактивна и считает секунды; по окончании включается, а окно снова можно закрыть «Назад» и тапом вне окна. */
    private fun startCountdown(context: Context, dialog: AlertDialog) {
        val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE) ?: return
        button.isEnabled = false
        button.text = WhatsNewCountdown.buttonLabel(WhatsNewCountdown.DELAY_SECONDS)

        val timer = object : CountDownTimer(WhatsNewCountdown.DELAY_SECONDS * 1000L, 250L) {
            override fun onTick(millisUntilFinished: Long) {
                button.text = WhatsNewCountdown.buttonLabel(WhatsNewCountdown.secondsLeft(millisUntilFinished))
            }

            override fun onFinish() {
                button.text = WhatsNewCountdown.buttonLabel(0)
                button.isEnabled = true
                dialog.setCancelable(true)
                dialog.setCanceledOnTouchOutside(true)
            }
        }

        // Экран уничтожают (поворот, выход): окно закрываем и таймер гасим сразу, иначе он дотикал бы с мёртвым экраном в руках
        val owner = context as? LifecycleOwner
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                timer.cancel()
                if (dialog.isShowing) dialog.dismiss()
            }
        }
        owner?.lifecycle?.addObserver(observer)
        dialog.setOnDismissListener {
            timer.cancel()
            owner?.lifecycle?.removeObserver(observer)
        }
        timer.start()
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
