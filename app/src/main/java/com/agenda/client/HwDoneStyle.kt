package com.agenda.client

import android.graphics.Paint
import android.view.View
import android.widget.TextView

/** Как выглядит выполненное задание: карточка приглушена, текст зачёркнут. Один вид для «Домашки» и главной. */
object HwDoneStyle {
    const val DONE_ALPHA = 0.55f

    fun apply(card: View, texts: List<TextView>, done: Boolean) {
        card.alpha = if (done) DONE_ALPHA else 1f
        for (t in texts) {
            t.paintFlags = if (done) t.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            else t.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }
    }
}
