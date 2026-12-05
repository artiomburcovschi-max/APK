package com.agenda.client

import java.util.Locale

/**
 * Какие сторонние адреса не пускаем во встроенный браузер.
 * Страница портала сама подтягивает видео YouTube, иконки и счётчики. Для работы приложения
 * это не нужно, а лишние обращения к чужим серверам раскрывают им, что вы открыли портал.
 * Сам портал (agenda.sime.md и его поддомены) здесь никогда не блокируется.
 */
object HostPolicy {

    private val blockedDomains = listOf(
        "youtube.com",
        "youtube-nocookie.com",
        "ytimg.com",
        "googlevideo.com",
        "icons8.com",
        "google-analytics.com",
        "googletagmanager.com"
    )

    fun isBlocked(host: String): Boolean {
        val h = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (h.isEmpty()) return false
        return blockedDomains.any { h == it || h.endsWith(".$it") }
    }

    /**
     * Тяжёлые файлы, которые скрытому WebView не нужны: приложение читает DOM и тексты, а не смотрит страницу.
     * Картинки, шрифты и видео/звук по расширению пути. Скрипты, стили и страницы портала не трогаем: на них держится APEX.
     * Элементы <img> на странице остаются (кнопки входа ищутся по их alt), просто их картинка не скачивается.
     */
    private val heavyExtensions = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "avif", "bmp", "ico", "svg",
        "woff", "woff2", "ttf", "otf", "eot",
        "mp4", "webm", "mov", "avi", "mkv", "mp3", "ogg", "wav", "m4a"
    )

    fun isHeavyAsset(path: String?): Boolean {
        if (path.isNullOrEmpty()) return false
        val clean = path.substringBefore('?').substringBefore('#').trimEnd('/')
        val name = clean.substringAfterLast('/')
        if (!name.contains('.')) return false
        return name.substringAfterLast('.').lowercase(Locale.ROOT) in heavyExtensions
    }

    const val PORTAL_HOST = "agenda.sime.md"

    /** Адрес принадлежит порталу (сам домен или его поддомен). «evilagenda.sime.md» и «agenda.sime.md.evil.com» не подходят. */
    fun isPortalHost(host: String?): Boolean {
        val h = host?.trim()?.trimEnd('.')?.lowercase(Locale.ROOT) ?: return false
        return h == PORTAL_HOST || h.endsWith(".$PORTAL_HOST")
    }

    /** Блокировать ли запрос: чужой адрес из списка выше или тяжёлый файл. */
    fun shouldBlock(host: String, path: String?): Boolean = isBlocked(host) || isHeavyAsset(path)
}
