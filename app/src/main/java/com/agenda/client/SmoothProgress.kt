package com.agenda.client

import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import com.google.android.material.progressindicator.LinearProgressIndicator

/**
 * Плавно двигает полоску обновления к нужному проценту вместо скачков: чем дальше прыжок, тем дольше едем
 * (см. ProgressAnimation). Если процент не вырос (началось новое обновление), просто ставит его сразу.
 * Один объект на одну полоску; при закрытии экрана вызвать [cancel].
 */
class SmoothProgress(private val bar: LinearProgressIndicator) {
    private var animator: ValueAnimator? = null
    private var shown = 0       // что сейчас нарисовано
    private var lastTarget = -1 // куда едем

    fun setTarget(percent: Int) {
        val target = ProgressAnimation.clamp(percent)
        if (target == lastTarget) return // тот же процент: не перезапускаем движение
        lastTarget = target

        val duration = ProgressAnimation.durationMs(shown, target)
        animator?.cancel()
        if (duration == 0L) {
            shown = target
            bar.setProgressCompat(target, false)
            return
        }
        animator = ValueAnimator.ofInt(shown, target).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                shown = it.animatedValue as Int
                bar.setProgressCompat(shown, false)
            }
            start()
        }
    }

    /** Остановить движение и забыть, где были (панель скрыта или экран закрыт): следующий показ начнётся с нуля. */
    fun cancel() {
        animator?.cancel()
        animator = null
        lastTarget = -1
        shown = 0
    }
}
