package com.agenda.client

import java.security.MessageDigest

/** Итог проверки скачанного APK. */
sealed class ApkCheck {
    object Ok : ApkCheck()
    data class WrongSize(val expected: Long, val actual: Long) : ApkCheck()
    object WrongHash : ApkCheck()
}

/** Чистая логика скачивания обновления (без Android): проверка SHA-256 и размера, имя файла, проценты. */
object ApkVerifier {

    private val hex64 = Regex("^[0-9a-f]{64}$")

    /** Приводим к виду «64 шестнадцатеричных знака в нижнем регистре»; допускаем префикс «sha256:» и пробелы. */
    fun normalizeHash(text: String): String = text.trim().lowercase().removePrefix("sha256:").trim()

    /** В latest.json есть настоящая контрольная сумма (иначе проверять нечем). */
    fun isValidHash(text: String): Boolean = hex64.matches(normalizeHash(text))

    fun sha256Hex(bytes: ByteArray): String = toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun toHex(digest: ByteArray): String = digest.joinToString("") { String.format("%02x", it.toInt() and 0xff) }

    /**
     * Сверяет скачанное с latest.json. Размер проверяем, только если он там указан (> 0): старые файлы без sizeBytes
     * тоже должны работать. Хэш обязателен всегда.
     */
    fun check(expectedSha256: String, expectedSize: Long, actualSha256: String, actualSize: Long): ApkCheck = when {
        expectedSize > 0 && expectedSize != actualSize -> ApkCheck.WrongSize(expectedSize, actualSize)
        normalizeHash(expectedSha256) != normalizeHash(actualSha256) -> ApkCheck.WrongHash
        else -> ApkCheck.Ok
    }

    /** Имя файла только из цифр версии: ничего из latest.json не попадает в путь на диске. */
    fun fileName(versionCode: Int): String = "WatchYourGrade-$versionCode.apk"

    /** Процент скачанного 0..100; размер неизвестен (total <= 0) -> null, показываем «Скачивание…» без цифр. */
    fun percent(done: Long, total: Long): Int? =
        if (total <= 0) null else (done * 100 / total).toInt().coerceIn(0, 100)

    fun errorText(check: ApkCheck): String? = when (check) {
        ApkCheck.Ok -> null
        is ApkCheck.WrongSize -> "Размер файла не совпал (ожидалось ${check.expected} байт, пришло ${check.actual}). Файл удалён, установка отменена."
        ApkCheck.WrongHash -> "Контрольная сумма SHA-256 не совпала с указанной в latest.json. Файл удалён, установка отменена."
    }
}
