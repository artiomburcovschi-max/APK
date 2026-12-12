package com.agenda.client

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.util.Locale

/**
 * Структурная ошибка HTTP-клиента: портал вернул не то, что мы ждём (изменились вёрстка, токены, адреса). Это не «нет сети»
 * и не «неверный пароль»: в таком случае обновление автоматически идёт через WebView (PortalWebEngine).
 * missingTable: в HTML главной нет таблицы Reușită: отдельный случай (таблицу портал может рисовать скриптом), см. HttpModePolicy.
 */
class ApexStructureException(val step: String, message: String, val missingTable: Boolean = false) :
    Exception("[$step] $message")

/** Портал отклонил логин или пароль. Сразу показываем человеку понятную ошибку, на WebView не откатываемся. */
class ApexLoginException(message: String) : Exception(message)

/** Одно событие календаря из ответа портала: дата, HTML карточки урока и ссылка на «Detalii lecție» (если есть в JSON). */
data class CalendarEvent(val date: String, val titleHtml: String, val linkPath: String?)

/** Токены формы входа (скрытые поля APEX). itemsToSubmit: что уходит в p_json, у защищённых полей с контрольной суммой ck. */
data class ApexItem(val name: String, val value: String, val ck: String? = null)

data class ApexLoginForm(
    val flowId: String,
    val flowStepId: String,
    val instance: String,
    val pageSubmissionId: String,
    val salt: String,
    val protectedToken: String,
    val items: List<ApexItem>
)

/** Контекст страницы для запросов wwv_flow.ajax. */
data class ApexPageContext(val flowId: String, val flowStepId: String, val instance: String, val salt: String)

sealed class LoginOutcome {
    /** Вход удался: куда перейти (путь или полный адрес). */
    data class Redirect(val url: String) : LoginOutcome()

    /** Портал сказал, что логин или пароль неверны. */
    data class Rejected(val message: String) : LoginOutcome()

    /** Ни перехода, ни понятной ошибки входа: считаем изменением протокола. */
    data class Unknown(val hint: String) : LoginOutcome()
}

/** Минимальный Base64 без java.util.Base64 (его нет на Android 7, а minSdk у приложения 24). */
object Base64Lite {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    /** Понимает обычный и URL-вариант (-_), с «=» или без. Мусор: null. */
    fun decode(text: String): ByteArray? {
        val clean = text.trim().trimEnd('=').replace('-', '+').replace('_', '/')
        if (clean.isEmpty() || clean.length % 4 == 1) return null
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (c in clean) {
            val v = ALPHABET.indexOf(c)
            if (v < 0) return null
            buffer = (buffer shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buffer shr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    fun decodeToString(text: String): String? = decode(text)?.toString(Charsets.UTF_8)
}

/**
 * Чистые помощники протокола Oracle APEX портала agenda.sime.md: достают из HTML и JSON всё, что нужно для входа и чтения календаря
 * без WebView, и собирают тела запросов. Сети тут нет: ходит PortalHttpFlow через HttpTransport.
 * Формат страниц я не мог сверить с живым порталом, поэтому каждое место, где что-то ищется, лениво (несколько способов) и при неудаче
 * бросает ApexStructureException с названием шага: так сбой любого токена превращается в откат на WebView, а не в зависание.
 */
object ApexProtocol {

    const val ORIGIN = "https://agenda.sime.md"
    const val PUBLIC_URL = "$ORIGIN/ords/r/agenda/main/public"
    private const val USER_TYPE = "P101_USER_TYPE"
    private const val USER_TYPE_NAME = "P101_USER_TYPE_NAME"

    /** Роль для p101_user_type: родитель 1, ученик 2. */
    fun roleType(type: AccountType): Int = if (type == AccountType.STUDENT) 2 else 1

    // ---------- общие мелочи ----------

    /**
     * HTML-сущности в обычные символы: &amp; &#38; &#x3A; и так далее. Живая страница /public записывает так всю ссылку целиком
     * (javascript&#x3A;apex.theme42.dialog&#x28;&#x27;&#x5C;u002Fords...login_desktop&#x3F;p101_user_type&#x3D;1&#x5C;u0026...),
     * поэтому искать в сыром HTML по шаблону нельзя: сначала раскодируем.
     * Режим «внутри атрибута» (inAttribute = true) нарочно: в нём «&section=2» в адресе остаётся адресом, а не превращается в «§ion=2»
     * (в обычном тексте HTML старые сущности вроде &sect и &copy раскрываются и без точки с запятой).
     */
    fun decodeEntities(s: String): String = if (s.indexOf('&') < 0) s else Parser.unescapeEntities(s, true)

    /**
     * Адреса в HTML и JS записаны с экранированием: HTML-сущности, а внутри них ещё \\u0026, \\u002F, \\/. Приводим к обычному виду.
     * Порядок важен: сущности раскрываем первыми (&#x5C;u0026 становится \\u0026), и только потом снимаем экранирование JS.
     */
    fun unescapeUrl(s: String): String =
        decodeEntities(s)
            .replace("\\u0026", "&").replace("\\u002F", "/").replace("\\u002f", "/").replace("\\u003D", "=").replace("\\u003d", "=")
            .replace("\\u003F", "?").replace("\\u003f", "?").replace("\\/", "/")

    /** Относительную ссылку делает полной. Чужой сервер или не https: null (портал не должен перенаправить нас в другое место). */
    fun resolve(base: String, href: String): String? {
        val h = unescapeUrl(href.trim())
        val full = try {
            java.net.URI(base).resolve(h).toString()
        } catch (e: Exception) {
            return null
        }
        return if (isPortalUrl(full)) full else null
    }

    fun isPortalUrl(url: String): Boolean = try {
        val uri = java.net.URI(url)
        uri.scheme.equals("https", ignoreCase = true) && HostPolicy.isPortalHost(uri.host)
    } catch (e: Exception) {
        false
    }

    /** Значение параметра query из адреса (без разбора через android.net.Uri). */
    fun queryParam(url: String, name: String): String? {
        val q = url.substringAfter('?', "").substringBefore('#')
        for (pair in q.split('&')) {
            val k = pair.substringBefore('=')
            if (k.equals(name, ignoreCase = true)) {
                return try {
                    java.net.URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
                } catch (e: Exception) {
                    pair.substringAfter('=', "")
                }
            }
        }
        return null
    }

    // ---------- шаг 1: ссылка на окно входа ----------

    private val loginLink = Regex("""(?i)[^"'\s<>()\\]*login_desktop\?[^"'\s<>()\\]*""")

    /**
     * Ссылка на окно входа (login_desktop) для роли role (p101_user_type=1 родитель, 2 ученик) со страницы /public.
     * Ищем по всему тексту, а не только в href: APEX часто кладёт адрес диалога внутрь javascript:apex.theme42.dialog('...').
     */
    fun findLoginDialogUrl(html: String, base: String, role: Int): String {
        val text = unescapeUrl(html)
        val candidates = loginLink.findAll(text).map { it.value }.toList()
        if (candidates.isEmpty()) throw ApexStructureException("public", "на странице нет ссылки login_desktop")
        val wanted = Regex("(?i)p101_user_type=$role(?!\\d)")
        val match = candidates.firstOrNull { wanted.containsMatchIn(it) }
            ?: throw ApexStructureException("public", "нет ссылки на вход для роли $role (найдено ссылок: ${candidates.size})")
        return resolve(base, match) ?: throw ApexStructureException("public", "ссылка на вход ведёт не на портал")
    }

    // ---------- шаг 2: форма входа ----------

    private fun hidden(doc: org.jsoup.nodes.Document, vararg selectors: String): String? {
        for (s in selectors) {
            val v = doc.selectFirst(s)?.attr("value")
            if (!v.isNullOrBlank()) return v
        }
        return null
    }

    private fun jsonString(html: String, key: String): String? =
        Regex(""""$key"\s*:\s*"([^"]*)"""").find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    /** Контрольная сумма защищённого поля: input[data-for=ИМЯ] (APEX 5+), data-ck у самого поля или "ck" в JSON страницы. */
    private fun ckFor(doc: org.jsoup.nodes.Document, html: String, name: String): String? =
        doc.selectFirst("input[data-for=$name]")?.attr("value")?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("#$name, input[name=$name]")?.attr("data-ck")?.takeIf { it.isNotBlank() }
            ?: Regex(""""n"\s*:\s*"$name"[^}]*?"ck"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.get(1)

    private fun itemValue(doc: org.jsoup.nodes.Document, html: String, name: String): String? =
        hidden(doc, "input[name=$name]", "#$name")
            ?: Regex(""""n"\s*:\s*"$name"\s*,\s*"v"\s*:\s*"([^"]*)"""").find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    /** Токены формы входа: p_flow_id, p_flow_step_id, p_instance, p_page_submission_id, salt, protected и защищённые поля с ck. */
    fun parseLoginForm(html: String, role: Int): ApexLoginForm {
        val doc = Jsoup.parse(html)
        // Запасные пути ищут по сырому тексту (JSON в странице). Если APEX положил JSON в атрибут, кавычки там &quot;: раскрываем
        val text = decodeEntities(html)
        fun need(what: String, value: String?): String =
            value ?: throw ApexStructureException("login-form", "в форме входа нет поля $what")

        val flowId = need("p_flow_id", hidden(doc, "input[name=p_flow_id]", "#pFlowId"))
        val stepId = need("p_flow_step_id", hidden(doc, "input[name=p_flow_step_id]", "#pFlowStepId"))
        val instance = need("p_instance", hidden(doc, "input[name=p_instance]", "#pInstance"))
        val submission = need("p_page_submission_id", hidden(doc, "input[name=p_page_submission_id]", "#pPageSubmissionId"))
        val salt = need("salt", hidden(doc, "#pSalt", "input[name=p_salt]") ?: jsonString(text, "salt"))
        val prot = hidden(doc, "#pPageItemsProtected", "input[name=p_page_items_protected]") ?: jsonString(text, "protected")

        val typeCk = ckFor(doc, text, USER_TYPE)
        val nameCk = ckFor(doc, text, USER_TYPE_NAME)
        // Значение роли: из поля формы, а если его нет, то известное нам (то же, что в ссылке на вход)
        val typeValue = itemValue(doc, text, USER_TYPE) ?: role.toString()
        val nameValue = itemValue(doc, text, USER_TYPE_NAME)

        // Есть защищённые поля с контрольной суммой, а токена protected нет: запрос заведомо будет отклонён
        if ((typeCk != null || nameCk != null) && prot == null) {
            throw ApexStructureException("login-form", "есть защищённые поля, но нет токена protected")
        }
        val items = mutableListOf(ApexItem(USER_TYPE, typeValue, typeCk))
        if (nameValue != null) items.add(ApexItem(USER_TYPE_NAME, nameValue, nameCk))
        return ApexLoginForm(flowId, stepId, instance, submission, salt, prot.orEmpty(), items)
    }

    fun loginPostUrl(form: ApexLoginForm): String = "$ORIGIN/ords/wwv_flow.accept?p_context=main/login_desktop/${form.instance}"

    // ---------- шаг 3: отправка логина и пароля ----------

    private fun itemJson(item: ApexItem): JSONObject {
        val o = JSONObject().put("n", item.name).put("v", item.value)
        if (item.ck != null) o.put("ck", item.ck)
        return o
    }

    /** p_json: поля страницы (с ck у защищённых), логин и пароль, токен protected и salt. */
    fun buildLoginJson(form: ApexLoginForm, username: String, password: String): String {
        val items = JSONArray()
        form.items.forEach { items.put(itemJson(it)) }
        items.put(itemJson(ApexItem("P101_USERNAME", username)))
        items.put(itemJson(ApexItem("P101_PASSWORD", password)))
        val pageItems = JSONObject()
            .put("itemsToSubmit", items)
            .put("protected", form.protectedToken)
            .put("rowVersion", "")
            .put("formRegionChecksums", JSONArray())
        return JSONObject().put("pageItems", pageItems).put("salt", form.salt).toString()
    }

    /** Поля application/x-www-form-urlencoded для POST входа. */
    fun buildLoginFields(form: ApexLoginForm, username: String, password: String): LinkedHashMap<String, String> =
        linkedMapOf(
            "p_flow_id" to form.flowId,
            "p_flow_step_id" to form.flowStepId,
            "p_instance" to form.instance,
            "p_page_submission_id" to form.pageSubmissionId,
            "p_request" to "LOGIN",
            "p_reload_on_submit" to "S",
            "p_json" to buildLoginJson(form, username, password)
        )

    private val atobCall = Regex("""atob\(\s*\\*["']([A-Za-z0-9+/=_\-]+)\\*["']\s*\)""")
    private val redirectUrlJson = Regex(""""redirectURL"\s*:\s*"((?:[^"\\]|\\.)*)"""")

    /** Слова, по которым сообщение портала считаем ошибкой логина или пароля (без диакритики, в нижнем регистре). */
    private val credentialWords = listOf(
        "parol", "utilizator", "autentific", "incorect", "gresit", "invalid", "credent", "login", "password", "username",
        "неверн", "парол", "логин"
    )

    /** Слова, по которым сообщение говорит о нашей ошибке запроса (защита состояния сеанса APEX и т.п.), а не о пароле. */
    private val protocolWords = listOf("checksum", "session state", "protection", "tamper", "salt", "stare sesiune", "suma de control", "csrf")

    private fun fold(s: String): String =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)

    /** Тексты сообщений об ошибке из ответа: JSON (error/errors/message) или блоки оповещений в HTML. */
    fun errorMessages(text: String): List<String> {
        val out = mutableListOf<String>()
        try {
            val trimmed = text.trim()
            if (trimmed.startsWith("{")) {
                fun walk(o: Any?, inError: Boolean) {
                    when (o) {
                        is JSONObject -> for (idx in 0 until (o.names()?.length() ?: 0)) {
                            val k = o.names()!!.getString(idx)
                            val v = o.opt(k)
                            val errKey = inError || k.contains("error", ignoreCase = true)
                            if (v is String && errKey && (k.equals("message", true) || k.equals("text", true) || k.equals("errorMessage", true))) out.add(v)
                            else walk(v, errKey)
                        }
                        is JSONArray -> for (i in 0 until o.length()) walk(o.opt(i), inError)
                    }
                }
                walk(JSONObject(trimmed), false)
            }
        } catch (e: Exception) {
            // не JSON: смотрим HTML ниже
        }
        if (out.isEmpty() && (text.contains("t-Alert") || text.contains("apex-error") || text.contains("u-danger"))) {
            Jsoup.parse(text).select(".t-Alert-title, .t-Alert-body, .apex-page-error, .u-danger-text, .a-Notification-item")
                .forEach { if (it.text().isNotBlank()) out.add(it.text()) }
        }
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Что ответил портал на POST входа: переход (успех), ошибка логина или нечто непонятное. */
    fun parseLoginResponse(text: String, base: String): LoginOutcome {
        // 1. atob("...") внутри redirectURL: base64 пути главной страницы
        atobCall.find(text)?.let { m ->
            val decoded = Base64Lite.decodeToString(m.groupValues[1])
            if (decoded != null) {
                val resolved = resolve(base, decoded)
                if (resolved != null) return LoginOutcome.Redirect(resolved)
                return LoginOutcome.Unknown("redirect вне портала")
            }
        }
        // 2. Обычный redirectURL со ссылкой
        redirectUrlJson.find(text)?.let { m ->
            val value = unescapeUrl(m.groupValues[1])
            if (!value.startsWith("javascript:", ignoreCase = true) && value.isNotBlank()) {
                resolve(base, value)?.let { return LoginOutcome.Redirect(it) }
            }
        }
        // 3. Ошибка: классифицируем по тексту сообщения (не по всему ответу: слово «login» есть и в обычных адресах)
        val messages = errorMessages(text)
        if (messages.isNotEmpty()) {
            val folded = messages.map { fold(it) }
            if (folded.none { m -> protocolWords.any { m.contains(it) } } && folded.any { m -> credentialWords.any { m.contains(it) } }) {
                return LoginOutcome.Rejected(messages.first())
            }
            return LoginOutcome.Unknown("сообщение портала не про пароль (${messages.size})")
        }
        return LoginOutcome.Unknown("нет ни перехода, ни сообщения об ошибке")
    }

    // ---------- шаг 4: главная страница, ребёнок ----------

    /** Это главная страница после входа (а не окно входа и не «сеанс завершён»). */
    fun isMainPage(html: String): Boolean =
        html.contains("P1_BEGIN_SEMESTER_DATE") || html.contains("P1_LAST_3_EVAL_LIST") ||
            html.contains("report_table_sem") || html.contains("orar_calendar")

    fun hasReusitaTable(html: String): Boolean = html.contains("id=\"report_table_sem") || html.contains("id='report_table_sem")

    /** Ссылка на страницу нужного ребёнка из меню (#t_TreeNav, user_eleve_id=...), либо null. */
    fun findChildLink(html: String, base: String, childId: String): String? {
        if (childId.isEmpty()) return null
        for (a in Jsoup.parse(html).select("#t_TreeNav a.a-TreeView-label")) {
            val href = a.attr("href")
            val id = Regex("user_eleve_id=([A-Za-z0-9]+)").find(href)?.groupValues?.get(1)
            if (id == childId) return resolve(base, href)
        }
        return null
    }

    // ---------- шаг 5: календарь ----------

    /** Контекст страницы для wwv_flow.ajax. Номер сеанса берётся из адреса, если в самой странице его нет. */
    fun parsePageContext(html: String, mainUrl: String): ApexPageContext {
        val doc = Jsoup.parse(html)
        val flow = hidden(doc, "input[name=p_flow_id]", "#pFlowId") ?: throw ApexStructureException("main-page", "нет p_flow_id")
        val step = hidden(doc, "input[name=p_flow_step_id]", "#pFlowStepId") ?: throw ApexStructureException("main-page", "нет p_flow_step_id")
        val instance = hidden(doc, "input[name=p_instance]", "#pInstance") ?: queryParam(mainUrl, "session")
            ?: throw ApexStructureException("main-page", "нет номера сеанса")
        val salt = hidden(doc, "#pSalt", "input[name=p_salt]") ?: jsonString(decodeEntities(html), "salt")
            ?: throw ApexStructureException("main-page", "нет salt")
        return ApexPageContext(flow, step, instance, salt)
    }

    private val pluginToken = Regex("""PLUGIN=([A-Za-z0-9_\-]+)""")

    /**
     * Токен «PLUGIN=...» плагина календаря (#orar_calendar_calendar). Если токен на странице один, берём его; если несколько,
     * тот, рядом с которым (до 1500 знаков) упоминается календарь; иначе ошибка: гадать, какой токен чей, нельзя.
     */
    fun findCalendarPlugin(html: String): String {
        val text = unescapeUrl(html)
        val all = pluginToken.findAll(text).toList()
        if (all.isEmpty()) throw ApexStructureException("calendar", "на странице нет токена PLUGIN=")
        val distinct = all.map { it.value }.distinct()
        if (distinct.size == 1) return distinct.first()
        val near = all.filter { m ->
            val from = maxOf(0, m.range.first - 1500)
            val to = minOf(text.length, m.range.last + 1500)
            val around = text.substring(from, to)
            around.contains("orar_calendar") || around.contains("fullcalendar", ignoreCase = true)
        }.map { it.value }.distinct()
        return near.singleOrNull() ?: throw ApexStructureException("calendar", "не удалось выбрать токен календаря из ${distinct.size}")
    }

    fun calendarUrl(ctx: ApexPageContext): String = "$ORIGIN/ords/wwv_flow.ajax?p_context=main/main-page/${ctx.instance}"

    /** «2026-09-01» -> «20260901000000» (формат x02 и x03). */
    fun apexStamp(iso: String): String = iso.replace("-", "") + "000000"

    /** Поля POST для событий календаря за [startIso; endIso). */
    fun buildCalendarFields(ctx: ApexPageContext, plugin: String, startIso: String, endIso: String): LinkedHashMap<String, String> =
        linkedMapOf(
            "p_flow_id" to ctx.flowId,
            "p_flow_step_id" to ctx.flowStepId,
            "p_instance" to ctx.instance,
            "p_debug" to "",
            "p_request" to plugin,
            "x01" to "GET",
            "x02" to apexStamp(startIso),
            "x03" to apexStamp(endIso),
            "p_json" to JSONObject().put("salt", ctx.salt).toString()
        )

    /**
     * За какой период просим события: с начала текущего семестра (P1_BEGIN_SEMESTER_DATE), а если его нет, за monthsBack месяцев назад,
     * до конца следующего месяца (конец не включается: первое число через месяц после следующего).
     * Второй результат: покрыт ли весь семестр (тогда история считается полной).
     */
    fun calendarRange(todayIso: String, beginSemesterIso: String?, monthsBack: Int = RefreshHistory.FULL_STEPS): Pair<String, String> {
        val first = todayIso.take(7) + "-01"
        val begin = beginSemesterIso?.takeIf { SchoolYearLogic.dayNumber(it) != null && it <= todayIso }
        val start = begin ?: (shiftMonth(first.take(7), -monthsBack) + "-01")
        return start to (shiftMonth(first.take(7), 2) + "-01")
    }

    /** «2026-12» плюс delta месяцев. */
    fun shiftMonth(month: String, delta: Int): String {
        val y = month.substring(0, 4).toInt()
        val m = month.substring(5, 7).toInt() - 1 + delta
        val yy = y + Math.floorDiv(m, 12)
        val mm = Math.floorMod(m, 12) + 1
        return String.format(Locale.US, "%04d-%02d", yy, mm)
    }

    private val calendarInfoPath = Regex("""/ords/r/agenda/main/calendar-info\?[^"'\s<>\\]*""")

    private fun linkIn(vararg texts: String?): String? {
        for (t in texts) {
            if (t == null) continue
            val m = calendarInfoPath.find(unescapeUrl(t)) ?: continue
            LessonLinks.safePath(m.value)?.let { return it }
        }
        return null
    }

    /**
     * События из ответа календаря. Ответ: JSON-массив или объект с массивом (events/data/items/rows). У события берём start (дата,
     * первые 10 знаков), title (HTML карточки .lesson-card) и ссылку calendar-info из url/title/любого строкового поля.
     */
    fun parseCalendarEvents(text: String): List<CalendarEvent> {
        val trimmed = text.trim()
        val array: JSONArray = try {
            when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val o = JSONObject(trimmed)
                    listOf("events", "data", "items", "rows").firstNotNullOfOrNull { o.optJSONArray(it) }
                        ?: throw ApexStructureException("calendar", "в ответе нет массива событий")
                }
                else -> throw ApexStructureException("calendar", "ответ календаря не JSON")
            }
        } catch (e: ApexStructureException) {
            throw e
        } catch (e: Exception) {
            throw ApexStructureException("calendar", "ответ календаря не разобрался: ${e.javaClass.simpleName}")
        }
        val out = mutableListOf<CalendarEvent>()
        for (i in 0 until array.length()) {
            val ev = array.optJSONObject(i) ?: continue
            val start = ev.optString("start", "")
            val date = start.take(10)
            if (SchoolYearLogic.dayNumber(date) == null) continue
            val title = ev.optString("title", "")
            if (title.isBlank()) continue
            val extra = StringBuilder()
            val names = ev.names()
            for (idx in 0 until (names?.length() ?: 0)) {
                val k = names!!.getString(idx)
                val v = ev.opt(k)
                if (v is String && k != "title") extra.append(v).append(' ')
            }
            ev.optJSONObject("extendedProps")?.toString()?.let { extra.append(it) }
            out.add(CalendarEvent(date, title, linkIn(extra.toString(), title)))
        }
        return out
    }

    /** События -> Lesson теми же парсерами, что и для календаря в WebView: каждая карточка кладётся в ячейку с data-date. */
    fun lessonsFromEvents(events: List<CalendarEvent>): List<Lesson> {
        if (events.isEmpty()) return emptyList()
        val html = StringBuilder("<table><tbody><tr>")
        for (e in events) html.append("<td data-date=\"").append(e.date).append("\">").append(e.titleHtml).append("</td>")
        html.append("</tr></tbody></table>")
        return AgendaParser.parseLessons(html.toString())
    }

    /**
     * Уроки для разбора страницы: из календаря (HTTP) и из DOM страницы (WebView). Календарь главный; уроки DOM берём только за те
     * дни, которых в календаре нет. calendar = null: календарь не запрашивали (WebView), берём DOM как есть.
     */
    fun combineLessons(calendar: List<Lesson>?, dom: List<Lesson>): List<Lesson> {
        if (calendar == null) return dom
        val days = calendar.map { it.date }.toSet()
        return calendar + dom.filter { it.date !in days }
    }

    /** HTML месяца для поиска ссылок «Detalii lecție» (LessonLinks.parse): те же ссылки-диалоги, что в календаре WebView. */
    fun snapshotHtml(events: List<CalendarEvent>, month: String): String {
        val sb = StringBuilder()
        for (e in events) {
            val path = e.linkPath ?: continue
            if (!e.date.startsWith(month)) continue
            sb.append("<a href=\"javascript:apex.theme42.dialog('").append(path.replace("&", "&amp;"))
                .append("',{})\" class=\"fc-event\">").append(e.titleHtml).append("</a>\n")
        }
        return sb.toString()
    }
}
