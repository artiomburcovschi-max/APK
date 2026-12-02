package com.agenda.client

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


    fun setStateListener(listener: (() -> Unit)?)


    fun requestRefresh()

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
     * Ничего не сохраняется на диск: только кэш в памяти на несколько минут.
     */
    fun loadLessonDetails(lesson: Lesson, onResult: (DetailsResult) -> Unit)
}
