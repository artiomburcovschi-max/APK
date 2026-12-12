package com.agenda.client

import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Куки сеанса портала только в памяти: на диск не пишутся и исчезают вместе с процессом. */
class MemoryCookieJar : CookieJar {
    private val store = CopyOnWriteArrayList<Cookie>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val now = System.currentTimeMillis()
        for (c in cookies) {
            store.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
            if (c.expiresAt > now) store.add(c) // кука с истёкшим сроком означает «удалить»
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        store.removeAll { it.expiresAt < now }
        return store.filter { it.matches(url) }
    }

    fun clear() = store.clear()
}

/**
 * HttpTransport поверх OkHttp. Переходы (redirect) обрабатываем сами и проверяем каждый: ни запрос, ни переход не должны уйти с
 * портала (иначе логин, пароль и куки сеанса могли бы попасть на чужой сервер). Тела ответов и адреса с параметрами в лог не пишем.
 */
class OkHttpTransport(base: OkHttpClient) : HttpTransport {

    private val jar = MemoryCookieJar()
    private val client: OkHttpClient = base.newBuilder()
        .cookieJar(jar)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    @Volatile private var current: Call? = null

    override fun get(url: String, referer: String?): HttpReply = execute("GET", url, null, referer, false)

    override fun postForm(url: String, fields: Map<String, String>, referer: String?, ajax: Boolean): HttpReply =
        execute("POST", url, fields, referer, ajax)

    override fun cancel() {
        current?.cancel()
    }

    fun clearCookies() = jar.clear()

    private fun execute(method: String, url: String, fields: Map<String, String>?, referer: String?, ajax: Boolean): HttpReply {
        var target = url
        var verb = method
        var form = fields
        for (hop in 0..MAX_HOPS) {
            if (!ApexProtocol.isPortalUrl(target)) throw ApexStructureException("transport", "адрес вне портала")
            val builder = Request.Builder().url(target.toHttpUrl())
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "ro,ru;q=0.8,en;q=0.5")
            if (referer != null) builder.header("Referer", referer)
            if (verb == "POST") {
                val body = FormBody.Builder()
                form?.forEach { (k, v) -> body.add(k, v) }
                builder.post(body.build()).header("Origin", ApexProtocol.ORIGIN)
                if (ajax) builder.header("X-Requested-With", "XMLHttpRequest").header("Accept", "application/json, text/javascript, */*; q=0.01")
            } else {
                builder.header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            }
            val call = client.newCall(builder.build())
            current = call
            call.execute().use { resp ->
                val code = resp.code
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val location = resp.header("Location") ?: throw ApexStructureException("transport", "переход без Location")
                    val next = ApexProtocol.resolve(target, location) ?: throw ApexStructureException("transport", "переход вне портала")
                    // POST после 302/303 превращается в GET (как в браузере); 307/308 повторили бы POST с паролем: не делаем
                    if (verb == "POST" && code != 302 && code != 303) throw ApexStructureException("transport", "POST перенаправлен кодом $code")
                    target = next
                    verb = "GET"
                    form = null
                    return@use
                }
                return HttpReply(code, resp.body?.string().orEmpty(), target)
            }
        }
        throw ApexStructureException("transport", "слишком много переходов")
    }

    private companion object {
        const val MAX_HOPS = 6
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    }
}
