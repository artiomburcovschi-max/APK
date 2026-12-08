// Проверка автомата входа (app/src/main/assets/portal_bot.js) на поддельной странице в jsdom. На телефоне не нужна.
// Запуск: в папке tools выполнить `npm i jsdom@24 --no-save`, потом `node portal_bot_smoke.js` (папку node_modules в git не добавляй).
// Проверяет: мгновенное чтение при живом сеансе, клик нужной роли, форму входа в iframe, подхват таблицы по MutationObserver,
// отчёт «страница без формы», секунды вместо числа проверок, листание прошлых месяцев, смену ребёнка.
const { JSDOM } = require('jsdom');
const fs = require('fs');
const bot = fs.readFileSync(require('path').join(__dirname, '..', 'app/src/main/assets/portal_bot.js'), 'utf8');

function make(html, params) {
  const dom = new JSDOM(html, { runScripts: 'outside-only', pretendToBeVisual: true, url: 'https://agenda.sime.md/' });
  const w = dom.window;
  const log = [];
  w.AndroidBridge = {
    onProgress: (s, n) => log.push(['prog', s, n]),
    processHTML: (h) => log.push(['processHTML', h.length]),
    processMonth: (h) => log.push(['processMonth']),
    onLoginFormFound: () => log.push(['loginFormFound']),
    onNoLoginForm: (t) => log.push(['noForm', t.slice(0, 30)]),
    onTimeout: () => log.push(['timeout']),
  };
  w.console.log = () => {};
  w.__WYG_PARAMS = params;
  return { dom, w, log };
}
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
const results = [];
function check(name, ok) { results.push([name, ok]); console.log((ok ? 'OK  ' : 'FAIL') + ' ' + name); }

(async () => {
  // 1. Сеанс жив: таблица и карточки уже есть -> данные уходят сразу, без ожидания секунды
  {
    const { w, log } = make(`<body><input id="P1_LAST_3_EVAL_LIST" value="x"><table id="report_table_sem1"></table><div class="lesson-card"></div></body>`, { role: 'Părinte', child: '', steps: 0 });
    const t = Date.now();
    w.eval(bot);
    await sleep(60);
    check('1. живой сеанс: processHTML сразу (<100 мс)', log.some(l => l[0] === 'processHTML') && Date.now() - t < 200);
    check('1b. один вызов processHTML', log.filter(l => l[0] === 'processHTML').length === 1);
  }
  // 2. Роль: кнопка по alt кликается сразу
  {
    const { w, log } = make(`<body><a id="roleA" href="#"><img alt="Părinte"></a><a id="roleB" href="#"><img alt="Elev"></a></body>`, { role: 'Elev', child: '', steps: 0 });
    let clicked = '';
    w.document.getElementById('roleA').addEventListener('click', e => { e.preventDefault(); clicked += 'A'; });
    w.document.getElementById('roleB').addEventListener('click', e => { e.preventDefault(); clicked += 'B'; });
    w.eval(bot);
    await sleep(30);
    check('2. выбранная роль (Elev) кликнута сразу, чужая нет', clicked === 'B');
    await sleep(500);
    check('2b. повторного клика нет', clicked === 'B');
  }
  // 3. Форма в iframe появляется позже: подхватывается быстро, пароль просят у приложения, клик без паузы
  {
    const { w, log } = make(`<body><a id="roleA" href="#"><img alt="Părinte"></a></body>`, { role: 'Părinte', child: '', steps: 0 });
    w.document.getElementById('roleA').addEventListener('click', e => e.preventDefault());
    w.eval(bot);
    await sleep(50);
    const t = Date.now();
    const f = w.document.createElement('iframe');
    w.document.body.appendChild(f);
    f.contentDocument.write(`<input id="P101_USERNAME" value=""><input id="P101_PASSWORD" value=""><button id="P101_LOGIN">go</button>`);
    let loginClicks = 0;
    f.contentDocument.getElementById('P101_LOGIN').addEventListener('click', () => loginClicks++);
    // ждём вызова onLoginFormFound, затем как приложение вызываем _wygFillLogin
    for (let i = 0; i < 40 && !log.some(l => l[0] === 'loginFormFound'); i++) await sleep(20);
    const foundMs = Date.now() - t;
    check('3. форма найдена быстро (' + foundMs + ' мс < 400)', log.some(l => l[0] === 'loginFormFound') && foundMs < 400);
    check('3b. _wygFillLogin объявлена', typeof w._wygFillLogin === 'function');
    w._wygFillLogin('user', 'pass');
    check('3c. клик сразу после заполнения', loginClicks === 1);
    check('3d. функция одноразовая (стёрта)', w._wygFillLogin === null);
    check('3e. поля заполнены', f.contentDocument.getElementById('P101_USERNAME').value === 'user' && f.contentDocument.getElementById('P101_PASSWORD').value === 'pass');
    await sleep(300);
    check('3f. логин не просили дважды', log.filter(l => l[0] === 'loginFormFound').length === 1);
  }
  // 4. Таблица появляется позже (после входа): подхват по MutationObserver, не по таймеру
  {
    const { w, log } = make(`<body><input id="P1_LAST_3_EVAL_LIST" value="x"></body>`, { role: 'Părinte', child: '', steps: 0 });
    w.eval(bot);
    await sleep(100);
    check('4. таблицы нет -> ждёт (WAITING_TABLE)', log.some(l => l[0] === 'prog' && l[1] === 'WAITING_TABLE') && !log.some(l => l[0] === 'processHTML'));
    const t = Date.now();
    const tb = w.document.createElement('table'); tb.id = 'report_table_sem1'; w.document.body.appendChild(tb);
    const card = w.document.createElement('div'); card.className = 'lesson-card'; w.document.body.appendChild(card);
    await sleep(40);
    check('4b. подхвачено сразу после появления (' + (Date.now() - t) + ' мс)', log.some(l => l[0] === 'processHTML'));
  }
  // 5. Нет ни формы, ни роли: сообщает onNoLoginForm примерно через NO_FORM_REPORT_S (быстрый путь = 2 с)
  {
    const { w, log } = make(`<body>Your session has ended</body>`, { role: 'Părinte', child: '', steps: 0, fast: true });
    w.eval(bot);
    await sleep(2300);
    check('5. быстрый путь: onNoLoginForm через ~2 с', log.some(l => l[0] === 'noForm' && /session/.test(l[1])));
    check('5b. один раз', log.filter(l => l[0] === 'noForm').length === 1);
  }
  // 6. Проценты идут от настоящих секунд, а не от числа проверок: за 1.3 с у PAGE_LOADED не больше 2 значений
  {
    const { w, log } = make(`<body>blank</body>`, { role: 'Părinte', child: '', steps: 0 });
    w.eval(bot);
    await sleep(1300);
    const subs = log.filter(l => l[0] === 'prog' && l[1] === 'PAGE_LOADED').map(l => l[2]);
    check('6. PAGE_LOADED: sub = секунды (' + subs.join(',') + ')', subs.length >= 1 && subs.length <= 2 && Math.max(...subs) <= 1);
  }
  // 7. Повторный запуск на той же странице игнорируется
  {
    const { w, log } = make(`<body><input id="P1_LAST_3_EVAL_LIST" value="x"><table id="report_table_sem1"></table><div class="lesson-card"></div></body>`, { role: 'Părinte', child: '', steps: 0 });
    w.eval(bot); w.eval(bot);
    await sleep(100);
    check('7. двойной запуск: один processHTML', log.filter(l => l[0] === 'processHTML').length === 1);
  }
  // 8. Другой ребёнок: переход по ссылке из меню
  {
    const { w, log } = make(`<body><input id="P1_LAST_3_EVAL_LIST" value="x"><ul id="t_TreeNav"><a class="a-TreeView-label is-current" href="/f?p=1&user_eleve_id=AAA">A</a><a class="a-TreeView-label" href="/f?p=1&user_eleve_id=BBB">B</a></ul></body>`, { role: 'Părinte', child: 'BBB', steps: 0 });
    let nav = '';
    w.document.querySelectorAll('a.a-TreeView-label')[1].addEventListener('click', () => {});
    // jsdom не навигирует по location.href: проверяем побочный эффект в sessionStorage и что processHTML не вызван
    w.eval(bot);
    await sleep(80);
    check('8. смена ребёнка: страница не отдана, помечено wyg_switched', !log.some(l => l[0] === 'processHTML') && w.sessionStorage.getItem('wyg_switched') === 'BBB');
  }
  // 9. Листание прошлых месяцев: два шага назад, processMonth на каждый, потом processHTML; быстрее прежних 1 с на месяц
  {
    const { w, log } = make(`<body><input id="P1_LAST_3_EVAL_LIST" value="x"><input id="P1_BEGIN_SEMESTER_DATE" value="01.09.2026">
      <table id="report_table_sem1"></table><button class="fc-prev-button">prev</button>
      <div id="orar_calendar_calendar"><div class="fc-daygrid-day" data-date="2026-11-10"></div><div class="lesson-card"></div></div></body>`, { role: 'Părinte', child: '', steps: 4 });
    const cal = w.document.getElementById('orar_calendar_calendar');
    let month = 11;
    w.document.querySelector('.fc-prev-button').addEventListener('click', () => {
      setTimeout(() => {
        month--;
        cal.innerHTML = '<div class="fc-daygrid-day" data-date="2026-' + String(month).padStart(2, '0') + '-10"></div><div class="lesson-card"></div><div class="lesson-card"></div>';
      }, 30);
    });
    const t = Date.now();
    w.eval(bot);
    for (let i = 0; i < 80 && !log.some(l => l[0] === 'processHTML'); i++) await sleep(50);
    const months = log.filter(l => l[0] === 'processMonth').length;
    const ms = Date.now() - t;
    check('9. листание: месяцев отдано ' + months + ' (октябрь, сентябрь), потом processHTML за ' + ms + ' мс', months === 2 && log.some(l => l[0] === 'processHTML') && ms < 3500);
    check('9b. processHTML после всех месяцев', log.findIndex(l => l[0] === 'processHTML') > log.map(l => l[0]).lastIndexOf('processMonth'));
    check('9c. полоска PAGING_BACK сообщалась', log.some(l => l[0] === 'prog' && l[1] === 'PAGING_BACK'));
  }
  // 10. Reușită пустая (таблицы нет), но календарь Agendă уже нарисован: страница уходит после короткого ожидания, а не через 16 с
  {
    const { w, log } = make(`<body><input id="P1_LAST_3_EVAL_LIST" value=""><input id="P1_BEGIN_SEMESTER_DATE" value="01.09.2026"><div id="orar_calendar_calendar"><div class="lesson-card"></div></div></body>`, { role: 'Părinte', child: '', steps: 0, noTableGraceS: 1 });
    const t = Date.now();
    w.eval(bot);
    await sleep(600);
    check('10. без таблицы, календарь есть: пока ждём (<1 с)', !log.some(l => l[0] === 'processHTML'));
    for (let i = 0; i < 40 && !log.some(l => l[0] === 'processHTML'); i++) await sleep(50);
    const ms = Date.now() - t;
    check('10b. без таблицы: страница отдана через ~1 с (' + ms + ' мс), не через 16 с', log.some(l => l[0] === 'processHTML') && ms >= 900 && ms < 2500);
  }
  // 11. «Note recente» пустая (нет свежих оценок), таблицы нет, календарь пуст: вход всё равно распознан как выполненный
  {
    const { w, log } = make(`<body><input id="P1_LAST_3_EVAL_LIST" value=""><input id="P1_BEGIN_SEMESTER_DATE" value="01.09.2026"></body>`, { role: 'Părinte', child: '', steps: 0 });
    w.eval(bot);
    await sleep(300);
    check('11. пустая «Note recente» не мешает: идёт ожидание таблицы, а не поиск формы входа', log.some(l => l[0] === 'prog' && l[1] === 'WAITING_TABLE') && !log.some(l => l[0] === 'prog' && l[1] === 'PAGE_LOADED'));
  }
  // 12. Только «Note recente» с оценками, календарь не рисуется: страница уходит после более длинной паузы (noTableEvalOnlyS)
  {
    const { w, log } = make(`<body><input id="P1_LAST_3_EVAL_LIST" value="<li>x</li>"></body>`, { role: 'Părinte', child: '', steps: 0, noTableEvalOnlyS: 2 });
    const t = Date.now();
    w.eval(bot);
    for (let i = 0; i < 80 && !log.some(l => l[0] === 'processHTML'); i++) await sleep(50);
    const ms = Date.now() - t;
    check('12. только «Note recente»: страница отдана через ~2 с (' + ms + ' мс)', log.some(l => l[0] === 'processHTML') && ms >= 1900 && ms < 3500);
  }
  // 13. Таблица есть: поведение прежнее, без лишней паузы
  {
    const { w, log } = make(`<body><input id="P1_LAST_3_EVAL_LIST" value="x"><table id="report_table_sem1"></table><div class="lesson-card"></div></body>`, { role: 'Părinte', child: '', steps: 0, noTableGraceS: 1 });
    w.eval(bot);
    await sleep(80);
    check('13. таблица есть: отдано сразу', log.some(l => l[0] === 'processHTML'));
  }
  const bad = results.filter(r => !r[1]).length;
  console.log(bad === 0 ? 'ALL SMOKE OK (' + results.length + ')' : 'FAILED ' + bad);
  process.exit(bad ? 1 : 0);
})();
