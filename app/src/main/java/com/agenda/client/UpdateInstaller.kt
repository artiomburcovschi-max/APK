package com.agenda.client

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Обновление внутри приложения: скачивает APK с прогрессом, сверяет SHA-256 (и размер, если он указан в latest.json)
 * и только после совпадения открывает системную установку через FileProvider. Не совпало: файл удаляется, установки нет.
 *
 * Куда лежит файл: cache/updates (временный, в облачную копию не попадает, перед каждым скачиванием папка чистится).
 * Что решает логика проверки: ApkVerifier (чистый Kotlin, под тестами); здесь только сеть, диалог и Intent.
 */
class UpdateInstaller(private val activity: AppCompatActivity, private val client: OkHttpClient) {

    private var dialog: AlertDialog? = null
    private var message: TextView? = null
    private var bar: LinearProgressIndicator? = null

    // Окно «зачем разрешение» и обновление, которое продолжится само, когда человек вернётся из системных настроек
    private var permissionDialog: AlertDialog? = null
    private var pendingAfterPermission: UpdateInfo? = null

    @Volatile private var call: Call? = null
    @Volatile private var cancelled = false
    private var running = false

    fun start(info: UpdateInfo) {
        if (running) return
        // Даже если latest.json подменят, с чужого адреса ничего не качаем
        if (!UpdatePolicy.isTrusted(info.apkUrl, UpdateConfig.TRUSTED_APK_PREFIX)) {
            Toast.makeText(activity, "Ссылка на APK не из доверенного репозитория", Toast.LENGTH_LONG).show()
            return
        }
        // Без контрольной суммы проверять нечем: честно возвращаемся к старому способу (браузер)
        if (!ApkVerifier.isValidHash(info.sha256)) {
            Toast.makeText(activity, "В latest.json нет контрольной суммы: открываю в браузере", Toast.LENGTH_LONG).show()
            openBrowser(info.apkUrl)
            return
        }
        // Разрешения на установку ещё нет: не бросаем человека в системные настройки без объяснений, сначала говорим, зачем оно
        if (!canInstallPackages()) {
            showPermissionDialog(info)
            return
        }
        running = true
        cancelled = false
        showDialog(info)
        Thread { download(info) }.start()
    }

    /** Вызывается, когда приложение снова на экране: если человек ходил в настройки за разрешением, обновление продолжается само. */
    fun onHostResumed() {
        val info = pendingAfterPermission ?: return
        pendingAfterPermission = null
        if (canInstallPackages()) start(info) // разрешили: сразу скачиваем, повторно нажимать не нужно
    }

    /** До Android 8 разрешение на установку одно на весь телефон («Неизвестные источники»), у приложения отдельного нет. */
    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.packageManager.canRequestPackageInstalls()

    private fun showPermissionDialog(info: UpdateInfo) {
        if (permissionDialog?.isShowing == true || activity.isFinishing) return
        permissionDialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Разрешить установку обновлений?")
            .setMessage(
                "Чтобы обновлять приложение в один тап, без браузера, Android один раз просит разрешить " +
                    "WatchYourGrade устанавливать обновления.\n\n" +
                    "Нажми «Разрешить»: откроются настройки, включи там переключатель и вернись назад. " +
                    "Скачивание начнётся само.\n\n" +
                    "Не хочешь давать разрешение? Скачай файл через браузер и установи его вручную."
            )
            .setPositiveButton("Разрешить") { _, _ ->
                pendingAfterPermission = info
                openInstallPermissionSettings()
            }
            .setNegativeButton("Скачать в браузере") { _, _ -> openBrowser(info.apkUrl) }
            .create()
        permissionDialog?.show()
    }

    /** Страница «Установка неизвестных приложений» именно для WatchYourGrade. */
    private fun openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.packageName))
            )
        } catch (e: ActivityNotFoundException) {
            pendingAfterPermission = null
            Toast.makeText(activity, "Открой настройки телефона и разреши установку из этого приложения", Toast.LENGTH_LONG).show()
        }
    }

    /** Вызывается при закрытии экрана: обрывает скачивание и убирает окно, чтобы Activity не текла. */
    fun cancel() {
        cancelled = true
        call?.cancel()
        dialog?.dismiss()
        dialog = null
        permissionDialog?.dismiss()
        permissionDialog = null
        pendingAfterPermission = null
        running = false
    }

    // ---------- окно ----------

    private fun showDialog(info: UpdateInfo) {
        val pad = UiStyle.dp(activity, 24)
        val text = TextView(activity).apply {
            textSize = 15f
            setTextColor(ContextCompat.getColor(activity, R.color.wyg_text_body))
            this.text = "Скачивание…"
        }
        val indicator = LinearProgressIndicator(activity).apply {
            max = 100
            isIndeterminate = info.sizeBytes <= 0 // размер известен: полоска с процентами, иначе бегущая
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiStyle.dp(activity, 12) }
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, UiStyle.dp(activity, 8), pad, 0)
            addView(text)
            addView(indicator)
        }
        message = text
        bar = indicator
        val d = MaterialAlertDialogBuilder(activity)
            .setTitle("Версия ${info.versionName}")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Установить", null)
            .create()
        d.show()
        // Слушатели вешаем после show(): иначе любая кнопка сама закрывала бы окно
        d.getButton(AlertDialog.BUTTON_POSITIVE).visibility = View.GONE
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { cancel() }
        dialog = d
    }

    private fun ui(block: () -> Unit) {
        activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed && !cancelled) block() }
    }

    private fun showProgress(percent: Int?) {
        val b = bar ?: return
        if (percent == null) {
            message?.text = "Скачивание…"
            return
        }
        message?.text = "Скачивание… $percent%"
        if (b.isIndeterminate) b.isIndeterminate = false
        b.setProgressCompat(percent, true)
    }

    private fun showVerifying() {
        message?.text = "Проверка контрольной суммы…"
        bar?.isIndeterminate = true
    }

    private fun showError(text: String) {
        running = false
        message?.text = text
        bar?.visibility = View.GONE
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.visibility = View.GONE
        dialog?.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
            this.text = "Закрыть"
            setOnClickListener { dialog?.dismiss(); dialog = null }
        }
    }

    private fun showVerified(file: File) {
        bar?.visibility = View.GONE
        if (launchInstaller(file)) {
            dialog?.dismiss()
            dialog = null
            running = false
            return
        }
        // Нет разрешения на установку из этого приложения: открыли настройки, после возврата кнопка попробует снова
        message?.text = "Файл проверен. Разреши установку из этого приложения в открывшихся настройках, вернись и нажми «Установить»."
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            visibility = View.VISIBLE
            setOnClickListener {
                if (launchInstaller(file)) {
                    dialog?.dismiss()
                    dialog = null
                    running = false
                }
            }
        }
    }

    // ---------- скачивание ----------

    private fun download(info: UpdateInfo) {
        val dir = File(activity.cacheDir, UPDATES_DIR)
        try {
            dir.deleteRecursively() // старые APK не копим
            dir.mkdirs()
            val target = File(dir, ApkVerifier.fileName(info.versionCode))
            val part = File(dir, target.name + ".part")

            // Общий клиент ограничивает звонок по времени: для 5 МБ на медленной сети нужен свой запас
            val http = client.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
            val c = http.newCall(Request.Builder().url(info.apkUrl).build())
            call = c
            c.execute().use { response ->
                if (!response.isSuccessful) throw IOException("сервер ответил кодом ${response.code}")
                val body = response.body ?: throw IOException("пустой ответ сервера")
                val total = if (body.contentLength() > 0) body.contentLength() else info.sizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var done = 0L
                var lastPercent: Int? = -1
                body.byteStream().use { input ->
                    FileOutputStream(part).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            done += n
                            val percent = ApkVerifier.percent(done, total)
                            if (percent != lastPercent) { // обновляем окно только когда процент изменился
                                lastPercent = percent
                                ui { showProgress(percent) }
                            }
                        }
                    }
                }
                ui { showVerifying() }
                val check = ApkVerifier.check(info.sha256, info.sizeBytes, ApkVerifier.toHex(digest.digest()), done)
                val error = ApkVerifier.errorText(check)
                if (error != null) {
                    dir.deleteRecursively() // не совпало: файл не оставляем
                    ui { showError(error) }
                    return
                }
                if (!part.renameTo(target)) throw IOException("не удалось сохранить файл")
                ui { showVerified(target) }
            }
        } catch (e: Exception) {
            dir.deleteRecursively()
            if (!cancelled) {
                ui { showError("Не удалось скачать: " + UpdatePolicy.networkFailureText(e)) }
            }
        }
    }

    // ---------- установка ----------

    /** true: системная установка запущена. false: нужно разрешение «Установка неизвестных приложений», открыли настройки. */
    private fun launchInstaller(file: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            openInstallPermissionSettings()
            return false
        }
        return try {
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".fileprovider", file)
            activity.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
            true
        } catch (e: Exception) {
            showError("Не удалось запустить установку: ${e.message ?: e.javaClass.simpleName}")
            true // окно с ошибкой уже показано, повторять запуск незачем
        }
    }

    private fun openBrowser(url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(activity, "Не нашлось приложения, чтобы открыть ссылку", Toast.LENGTH_LONG).show()
        }
    }

    private companion object {
        const val UPDATES_DIR = "updates" // то же имя в res/xml/file_paths.xml
    }
}
