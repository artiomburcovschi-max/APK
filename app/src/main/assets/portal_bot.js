/*
 * Автомат входа и чтения страницы портала agenda.sime.md (Oracle APEX). Запускается из PortalWebEngine на каждой
 * загруженной странице портала. Параметры передаёт Kotlin отдельной строкой перед скриптом:
 *   window.__WYG_PARAMS = { role: "Părinte" | "Elev", child: "id ребёнка или пусто", steps: сколько прошлых месяцев листать, fast: bool }
 * (для проверок можно добавить noTableGraceS и noTableEvalOnlyS: сколько секунд ждать таблицу Reușită, когда оценки уже есть в Agendă)
 * Логина и пароля здесь нет: когда форма входа найдена, скрипт просит их у приложения (onLoginFormFound), и приложение
 * вызывает одноразовую window._wygFillLogin(u, p).
 *
 * Как устроено ожидание. Раньше скрипт опрашивал страницу раз в секунду и ждал полсекунды перед кликом, поэтому форма, кнопка роли
 * и таблица оценок подхватывались с задержкой до секунды. Теперь одна проверка (tick) запускается тремя способами:
 *   1) сразу при старте (если сеанс жив и таблица уже на странице, данные уходят без ожидания);
 *   2) по MutationObserver: любое изменение DOM, в том числе внутри iframe с формой входа (проверки склеиваются в одну);
 *   3) по таймеру каждые FAST_MS как страховка (iframe меняется без событий, APEX дорисовывает таблицу сам).
 * Всё, что раньше считалось «секундами опроса», теперь считается по часам (Date.now), поэтому сроки прежние
 * (таймаут 30 с, таблица до 16 с, календарь до 10 с), а проценты для полоски идут от настоящих секунд.
 */
(function () {
    'use strict';
    if (window._agendaBotStarted) return;
    window._agendaBotStarted = true;

    var P = window.__WYG_PARAMS || {};
    var ROLE = String(P.role || '');
    var WANT_KID = String(P.child || '');
    var MAX_STEPS = (P.steps | 0);
    var FAST = !!P.fast;

    var FAST_MS = 180;                 // страховочный опрос
    var LOGIN_CLICK_DELAY_MS = 0;      // пауза между заполнением формы и кликом; 0 = без паузы (если вход сломается, вернуть 150–500)
    var TIMEOUT_S = 30;                // общий срок на странице
    var TABLE_WAIT_MAX_S = 16;         // сколько ждать таблицу оценок после входа
    var CAL_WAIT_MAX_S = 10;           // сколько ждать календарь, когда таблица уже есть
    // Таблицы Reușită может не быть вовсе (у части учеников она пустая), а оценки лежат в календаре Agendă и в «Note recente».
    // Если эти блоки уже на странице, ждём таблицу недолго (за это время успевает сработать обновление региона) и отдаём страницу.
    var NO_TABLE_GRACE_S = (P.noTableGraceS | 0) || 6;   // календарь с карточками есть: ждём таблицу столько
    var NO_TABLE_EVAL_ONLY_S = (P.noTableEvalOnlyS | 0) || 9; // есть только «Note recente», календарь ещё рисуется: ждём столько
    var NO_FORM_REPORT_S = FAST ? 2 : 3; // сколько страница без формы, кнопок и таблицы, прежде чем сообщить приложению
    var MONTH_SETTLE_MS = 700;         // календарь с карточками считается дорисованным, если число карточек не менялось столько
    var MONTH_SETTLE_EMPTY_MS = 1600;  // то же для месяца без карточек
    var MONTH_TIMEOUT_MS = 8000;       // месяц не переключился за это время

    var T0 = Date.now();
    var stopped = false;
    var timer = null;
    var observers = [];
    var queued = false;

    // ---------- вспомогательное ----------

    function secs(since) { return Math.floor((Date.now() - since) / 1000); }

    var lastProg = '';
    // Сообщает приложению, на каком этапе вход. try/catch обязателен: сбой индикатора не должен ломать сам вход.
    // sub = настоящие секунды ожидания на этапе: каждую секунду значение растёт, и сторож видит, что страница жива.
    function prog(stage, sub) {
        var key = stage + ':' + sub;
        if (key === lastProg) return;
        lastProg = key;
        try { window.AndroidBridge.onProgress(stage, sub | 0); } catch (e) {}
    }

    function stop() {
        stopped = true;
        if (timer) { clearInterval(timer); timer = null; }
        observers.forEach(function (o) { try { o.disconnect(); } catch (e) {} });
        observers = [];
    }

    function observe(node) {
        if (!node || !window.MutationObserver) return;
        try {
            var mo = new MutationObserver(schedule);
            mo.observe(node, { childList: true, subtree: true });
            observers.push(mo);
        } catch (e) {}
    }

    // Склеивает пачку изменений DOM в одну проверку и запускает её сразу после текущей задачи
    function schedule() {
        if (queued || stopped) return;
        queued = true;
        Promise.resolve().then(function () { queued = false; tick(); });
    }

    function diag() {
        try {
            console.log("DIAG width=" + window.innerWidth + " ua=" + navigator.userAgent);
            console.log("DIAG tables=" + Array.from(document.querySelectorAll('table[id]')).map(function (t) { return t.id; }).join(','));
            var s1 = document.getElementById('sem1');
            console.log("DIAG sem1 exists=" + !!s1 + " text=" + (s1 ? s1.innerText.substring(0, 300).replace(/\s+/g, ' ') : ''));
            console.log("DIAG eleve=" + apex.item('P1_ELEVE_ID').getValue() + " semester=" + apex.item('P1_SEMESTER_ID').getValue());
            console.log("DIAG tabs=" + Array.from(document.querySelectorAll('.t-Tabs-link')).map(function (a) { return a.innerText.trim(); }).join('|'));
        } catch (e) { console.log("DIAG error " + e); }
    }

    // Состояние календаря для лога: сколько карточек уроков, размер контейнера и окна.
    function calDiag(tag) {
        try {
            var c = document.getElementById('orar_calendar_calendar');
            console.log("CAL " + tag + ": карточек=" + document.querySelectorAll('.lesson-card').length
                + " событий=" + document.querySelectorAll('.fc-event').length
                + " дней=" + document.querySelectorAll('.fc-daygrid-day').length
                + " контейнер=" + (c ? c.offsetWidth + 'x' + c.offsetHeight : 'нет')
                + " окно=" + window.innerWidth + 'x' + window.innerHeight
                + " видимость=" + document.visibilityState);
        } catch (e) { console.log("CAL diag error " + e); }
    }

    function monthKey() {
        var c = document.querySelector('.fc-daygrid-day:not(.fc-day-other)');
        var d = c ? c.getAttribute('data-date') : '';
        return d ? d.substring(0, 7) : '';
    }

    function cardCount() { return document.querySelectorAll('.lesson-card').length; }

    // ---------- листание прошлых месяцев ----------

    // Ждёт, пока календарь переключится с месяца prevKey и дорисует карточки. Проверяет по MutationObserver на самом календаре
    // и по короткому таймеру. Результат: cb(месяц, число карточек).
    function waitMonthChange(prevKey, pagingStart, cb) {
        var t0 = Date.now();
        var lastN = -1;
        var lastChange = t0;
        var finished = false;
        var mo = null;
        var tm = null;

        function end() {
            if (finished) return;
            finished = true;
            clearInterval(tm);
            if (mo) { try { mo.disconnect(); } catch (e) {} }
            cb(monthKey(), cardCount());
        }

        function sample() {
            if (finished) return;
            var now = Date.now();
            var k = monthKey();
            var n = cardCount();
            if (k !== prevKey) {
                if (n !== lastN) { lastN = n; lastChange = now; }
            } else {
                lastN = -1;
                lastChange = now;
            }
            prog('PAGING_BACK', secs(pagingStart)); // полоска идёт, пока листаем, и сторож видит, что страница жива
            var stable = now - lastChange;
            var settled = (k !== prevKey) && ((n > 0 && stable >= MONTH_SETTLE_MS) || stable >= MONTH_SETTLE_EMPTY_MS);
            if (settled || now - t0 >= MONTH_TIMEOUT_MS) end();
        }

        tm = setInterval(sample, 150);
        var cal = document.getElementById('orar_calendar_calendar');
        if (cal && window.MutationObserver) {
            try { mo = new MutationObserver(sample); mo.observe(cal, { childList: true, subtree: true }); } catch (e) {}
        }
    }

    // Листает календарь назад до месяца начала семестра и отдаёт каждый месяц в Android (processMonth).
    // На любой неожиданности просто заканчивает: основная страница всё равно будет отправлена.
    function pageBack(done) {
        var finished = false;
        function finish() { if (!finished) { finished = true; done(); } }
        try {
            var begin = (document.getElementById('P1_BEGIN_SEMESTER_DATE') || {}).value || '';
            var m = begin.match(/(\d{2})\.(\d{2})\.(\d{4})/);
            var stopKey = m ? (m[3] + '-' + m[2]) : null;
            var steps = 0;
            var pagingStart = Date.now();
            prog('PAGING_BACK', 0);
            (function step() {
                var key = monthKey();
                var pb = document.querySelector('.fc-prev-button');
                if (!stopKey || !key || !pb || key <= stopKey || steps >= MAX_STEPS) { finish(); return; }
                steps++;
                pb.click();
                waitMonthChange(key, pagingStart, function (k, n) {
                    if (k === key) { console.log("CAL месяц не переключился"); finish(); return; }
                    console.log("CAL месяц " + k + ": карточек=" + n);
                    try { window.AndroidBridge.processMonth(document.getElementsByTagName('html')[0].innerHTML); }
                    catch (e) { console.log("CAL processMonth error " + e); }
                    step();
                });
            })();
        } catch (e) {
            console.log("CAL pageBack error " + e);
            finish();
        }
    }

    // ---------- шаг 1: страница после входа (блок с оценками) ----------

    var childChecked = false;
    var childMismatch = false;
    var tableWaitStart = 0;
    var calWaitStart = 0;
    var calResized = false;
    var calNudged = false;
    var tableRefreshed = false;

    // Несколько детей в аккаунте: если открыт не тот, кого выбрали вкладкой, переходим по его ссылке из меню.
    // true: ушли на другую страницу, на этой делать больше нечего.
    function switchChildIfNeeded() {
        if (childChecked) return false;
        childChecked = true;
        try {
            var kidLinks = document.querySelectorAll('#t_TreeNav a.a-TreeView-label');
            var kidCur = document.querySelector('#t_TreeNav a.a-TreeView-label.is-current');
            var kidId = function (a) {
                var mm = (a.getAttribute('href') || '').match(/user_eleve_id=([A-Za-z0-9]+)/);
                return mm ? mm[1] : '';
            };
            var curKid = kidCur ? kidId(kidCur) : '';
            console.log("CHILDREN: ссылок=" + kidLinks.length + " текущий=" + curKid + " нужный=" + WANT_KID);
            if (WANT_KID && curKid && curKid !== WANT_KID) {
                var already = false;
                try { already = sessionStorage.getItem('wyg_switched') === WANT_KID; } catch (e) {}
                if (!already) {
                    for (var ki = 0; ki < kidLinks.length; ki++) {
                        if (kidId(kidLinks[ki]) === WANT_KID) {
                            try { sessionStorage.setItem('wyg_switched', WANT_KID); } catch (e) {}
                            console.log("CHILDREN: переключаемся на " + WANT_KID);
                            stop();
                            window.location.href = kidLinks[ki].href;
                            return true;
                        }
                    }
                    console.log("CHILDREN: ссылка на нужного ребёнка не найдена");
                }
                childMismatch = true;
            } else {
                try { sessionStorage.removeItem('wyg_switched'); } catch (e) {}
            }
        } catch (e) { console.log("CHILDREN error " + e); }
        return false;
    }

    function isLoggedInPage(evalList) {
        if (evalList && evalList.value) return true;                       // «Note recente» с оценками
        if (document.getElementById('report_table_sem1')) return true;     // Reușită
        if (cardCount() > 0) return true;                                  // календарь Agendă с уроками
        // «Note recente» без оценок: страница главная, если рядом есть её поля или каркас календаря
        if (evalList && (document.getElementById('P1_BEGIN_SEMESTER_DATE') || document.getElementById('orar_calendar_calendar'))) return true;
        return false;
    }

    function onLoggedIn(evalList) {
        if (switchChildIfNeeded()) return;
        if (!tableWaitStart) tableWaitStart = Date.now();
        var tw = secs(tableWaitStart);
        var hasTable = !!document.getElementById('report_table_sem1');
        var evalReady = !!(evalList && evalList.value);

        // Календарь «Agenda» рисуется отдельно от таблицы оценок и иногда позже неё. Ждём его до CAL_WAIT_MAX_S секунд.
        // Если не появляется, один раз «встряхиваем» его: событие resize и пролистывание месяца вперёд-назад
        // заставляют FullCalendar перерисоваться.
        var calReady = cardCount() > 0;
        var cw = 0;
        if (hasTable && !calReady) {
            if (!calWaitStart) calWaitStart = Date.now();
            cw = secs(calWaitStart);
            if (cw >= 3 && !calResized) {
                calResized = true;
                calDiag('ждём');
                try { window.dispatchEvent(new Event('resize')); } catch (e) {}
            }
            if (cw >= 6 && !calNudged) {
                calNudged = true;
                try {
                    var nb = document.querySelector('.fc-next-button');
                    var pb = document.querySelector('.fc-prev-button');
                    if (nb && pb) {
                        console.log("CAL встряхиваем: месяц вперёд и назад");
                        nb.click();
                        setTimeout(function () { pb.click(); }, 800);
                    }
                } catch (e) { console.log("CAL nudge error " + e); }
            }
        }

        // Таблицы нет, но оценки есть в Agendă или «Note recente»: после короткого ожидания отдаём страницу, не ждём таблицу до конца
        var noTableButData = !hasTable && ((calReady && tw >= NO_TABLE_GRACE_S) || ((calReady || evalReady) && tw >= NO_TABLE_EVAL_ONLY_S));

        if ((hasTable && (calReady || cw >= CAL_WAIT_MAX_S)) || noTableButData || tw >= TABLE_WAIT_MAX_S) {
            if (!hasTable) diag();
            calDiag('итог');
            console.log("Передаем страницу в Android, таблица есть: " + hasTable + ", календарь: " + calReady + ", Note recente: " + evalReady);
            // Страница текущего месяца: её разбирает основной обработчик. Забираем HTML сейчас, пока календарь стоит
            // на текущем месяце, потом листаем назад за прошлыми месяцами.
            var mainHtml = document.getElementsByTagName('html')[0].innerHTML;
            stop();
            if (childMismatch) {
                // открыт не тот ребёнок: прошлые месяцы не листаем, Android сам решит, что с этим делать
                window.AndroidBridge.processHTML(mainHtml);
            } else {
                pageBack(function () { window.AndroidBridge.processHTML(mainHtml); });
            }
            return;
        }
        prog('WAITING_TABLE', tw);
        if (tw >= 3 && !hasTable && !tableRefreshed) {
            tableRefreshed = true;
            try {
                apex.region('sem1').refresh();
                console.log("Вызвали apex.region('sem1').refresh()");
            } catch (e) { console.log("refresh error: " + e); }
        }
    }

    // ---------- шаги 2 и 3: форма входа и выбор роли ----------

    var loginSubmitted = false;
    var submitStart = 0;
    var parentClicked = false;
    var roleStart = 0;
    var noFormSince = 0;
    var noFormReported = false;

    // Подписка на iframe: загрузка формы внутри него не видна MutationObserver страницы, поэтому слушаем load
    // и, если документ доступен, наблюдаем и его.
    function watchFrame(f) {
        if (f._wygWatched) return;
        f._wygWatched = true;
        try { f.addEventListener('load', schedule); } catch (e) {}
        try { if (f.contentDocument && f.contentDocument.documentElement) observe(f.contentDocument.documentElement); } catch (e) {}
    }

    function findLoginFrame() {
        var found = null;
        document.querySelectorAll('iframe').forEach(function (f) {
            watchFrame(f);
            try {
                if (f.contentDocument && f.contentDocument.getElementById('P101_USERNAME')) found = f;
            } catch (e) {}
        });
        return found;
    }

    function clickLogin(d, passField) {
        var btn = d.getElementById('P101_LOGIN')
            || d.querySelector('button.t-Button--hot, button[type=submit], input[type=submit]');

        if (!btn) {
            var all = d.querySelectorAll('button, input[type=button], a.t-Button, a[role=button]');
            for (var i = 0; i < all.length; i++) {
                var t = (all[i].innerText || all[i].value || '').toLowerCase();
                if (/autentific|intr|login|conect|sign/.test(t)) { btn = all[i]; break; }
            }
        }

        if (btn) {
            console.log("Кликаем кнопку входа: " + btn.outerHTML.substring(0, 200));
            btn.click();
        } else {
            console.log("Кнопка входа не найдена, дампим элементы iframe:");
            d.querySelectorAll('button, a.t-Button, input[type=button], input[type=submit], form').forEach(function (el) {
                console.log("EL: " + el.outerHTML.substring(0, 400));
            });
            console.log("Пробуем Enter в поле пароля");
            ['keydown', 'keypress', 'keyup'].forEach(function (type) {
                passField.dispatchEvent(new KeyboardEvent(type, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
            });
        }
    }

    function onLoginFrame(loginFrame) {
        var d = loginFrame.contentDocument;
        var userField = d.getElementById('P101_USERNAME');
        var passField = d.getElementById('P101_PASSWORD');
        if (!userField || !passField) return; // форма ещё дорисовывается: проверим на следующем изменении

        if (userField.value === '' && !loginSubmitted) {
            loginSubmitted = true;
            submitStart = Date.now();
            prog('LOGGING_IN', 0);
            console.log("Форма логина найдена, просим данные у приложения...");
            // Функция одноразовая: приложение вызывает её сразу с логином и паролем, после вызова она стирается,
            // так что данные не остаются ни в тексте скрипта, ни на странице.
            window._wygFillLogin = function (u, p) {
                window._wygFillLogin = null;
                userField.value = u;
                userField.dispatchEvent(new Event('input', { bubbles: true }));
                userField.dispatchEvent(new Event('change', { bubbles: true }));
                passField.value = p;
                passField.dispatchEvent(new Event('input', { bubbles: true }));
                passField.dispatchEvent(new Event('change', { bubbles: true }));
                if (LOGIN_CLICK_DELAY_MS > 0) {
                    setTimeout(function () { clickLogin(d, passField); }, LOGIN_CLICK_DELAY_MS);
                } else {
                    clickLogin(d, passField);
                }
            };
            try { window.AndroidBridge.onLoginFormFound(); } catch (e) { console.log("onLoginFormFound error " + e); }
        } else {
            prog('SUBMITTED', submitStart ? secs(submitStart) : 0);
        }
    }

    function findRoleLink() {
        var imgs = document.querySelectorAll('img[alt]');
        for (var i = 0; i < imgs.length; i++) {
            if (imgs[i].getAttribute('alt') === ROLE) return imgs[i].closest('a');
        }
        return null;
    }

    // ---------- одна проверка ----------

    function tick() {
        if (stopped) return;
        try {
            var elapsed = secs(T0);

            // Шаг 1: после успешного входа появляется главная страница портала. Признак: блок «Note recente» (с оценками или пустой),
            // таблица Reușită или календарь Agendă. Раньше ждали непустой «Note recente», и у ученика без свежих оценок
            // автомат не понимал, что вход уже выполнен.
            var evalList = document.getElementById('P1_LAST_3_EVAL_LIST');
            if (isLoggedInPage(evalList)) { onLoggedIn(evalList); return; }

            // Шаг 2: iframe, внутри которого реально есть форма логина
            var loginFrame = findLoginFrame();
            if (loginFrame) {
                noFormSince = 0;
                onLoginFrame(loginFrame);
            } else if (!parentClicked) {
                // Шаг 3: открываем модалку входа для выбранной роли (один раз)
                var parentLink = findRoleLink();
                if (parentLink) {
                    parentClicked = true;
                    roleStart = Date.now();
                    noFormSince = 0;
                    console.log("Кликаем по кнопке входа: " + ROLE);
                    parentLink.click();
                    prog('CHOOSING_ROLE', 0);
                } else {
                    prog('PAGE_LOADED', elapsed);
                    // Ни формы входа, ни кнопок входа, ни таблицы: возможно, портал показал «сеанс завершён» (или быстрый путь
                    // открыл мёртвый сеанс). Один раз присылаем начало текста страницы, решает приложение (SessionExpiry).
                    if (!noFormSince) noFormSince = Date.now();
                    if (!noFormReported && secs(noFormSince) >= NO_FORM_REPORT_S) {
                        noFormReported = true;
                        try {
                            window.AndroidBridge.onNoLoginForm((document.body ? (document.body.innerText || document.body.textContent || '') : '').substring(0, 600));
                        } catch (e) {}
                    }
                }
            } else {
                prog('CHOOSING_ROLE', secs(roleStart));
            }

            if (elapsed > TIMEOUT_S) {
                console.log("Таймаут автоматизации истек.");
                stop();
                window.AndroidBridge.onTimeout();
            }
        } catch (e) {
            console.log("BOT tick error " + e);
        }
    }

    // ---------- старт ----------

    timer = setInterval(tick, FAST_MS);
    observe(document.documentElement);
    tick(); // сразу: сеанс жив и всё уже на странице, ждать нечего
})();
