package com.agenda.client

import androidx.lifecycle.LifecycleOwner

/** Общая мелочь экранов, которые показывают данные страницы портала: перерисоваться, когда обновление закончилось. */
object ScreenRefresh {

    /**
     * Вызывает onFinished, когда очередное обновление закончилось (а не на каждый тик процента: они идут раз в секунду).
     * Подписка живёт, пока жив [owner] (viewLifecycleOwner экрана), и снимается сама. Других подписчиков она не задевает.
     */
    fun listen(host: AppHost, owner: LifecycleOwner, onFinished: () -> Unit) {
        var wasLoading = host.progress != null
        host.observeState(owner) {
            val loading = host.progress != null
            if (wasLoading && !loading) onFinished()
            wasLoading = loading
        }
    }
}
