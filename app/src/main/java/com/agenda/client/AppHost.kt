package com.agenda.client

import androidx.lifecycle.LifecycleOwner

interface AppHost {
    /** Последний показанный список оценок */
    val grades: List<SubjectGrades>

    /** Строка статуса */
    val status: String

    /** Логин */
    val username: String
    val accountType: AccountType

    val progress: RefreshProgress?

    val progressHidden: Boolean

    fun hideProgress()


    fun observeState(owner: LifecycleOwner, listener: () -> Unit)


    fun requestRefresh()

    /** Полное обновление: заново листает все месяцы семестра (обычное берёт только текущий, если прошлые уже сохранены). */
    fun requestFullRefresh()

    val extras: PortalExtras

    fun recentGrades(): List<FeedItem>

    val updateStatus: UpdateStatus

    fun checkForUpdates(onResult: (UpdateCheckResult) -> Unit)

    fun openUpdate(info: UpdateInfo)

    fun confirmLogout()

    /**
     * Открыть экран по имени. Корневой экран вкладки заменяет текущий, подраздел открывается поверх и закрывается
     * кнопкой «назад» (возвращает туда, откуда открыли).
     */
    fun openSection(section: Section)

    /**
     * Загрузить окно «Detalii lecție» одного урока с портала (по нажатию на урок). Результат приходит в главном потоке.
     * Загруженное сохраняется на телефоне (файл ребёнка) со временем загрузки; если обновить не вышло, придёт
     * сохранённое с причиной в refreshError (см. LessonDetailsLoader).
     */
    fun loadLessonDetails(lesson: Lesson, onResult: (DetailsResult) -> Unit)

    /** Сохранённые детали урока для мгновенного показа до ответа портала; null, если урок ещё не открывали. */
    fun cachedLessonDetails(lesson: Lesson): CachedDetails?
}
