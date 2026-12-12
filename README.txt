agenda-v39: статистика всегда включена, настройки прокручиваются, проверка каникул и сессии

Версию (vMajor/vMinor/vPatch) и latest.json не трогал. Патч накладывается поверх v38.
./gradlew test в песочнице запустить нельзя (нет Gradle и Android SDK): все чистые тесты прогнал через kotlinc 2.1.20 и свой раннер, 760 зелёные.
Классы с Android проверены только на синтаксис.

1. HTTP-ДВИЖОК (ApexProtocol, ApexProtocolTest): уже было сделано в v38, не менял.
   findLoginDialogUrl ищет ссылку через unescapeUrl, а тот первым шагом раскрывает HTML-сущности (Parser.unescapeEntities) и только потом снимает \u002F, \u0026.
   Тест с hex-экранированным href для ролей 1 и 2 уже лежит в ApexProtocolTest (aHexEscapedHrefFromTheLivePublicPageIsFound).
   Отличие от твоего текста: второй параметр unescapeEntities у меня true («внутри атрибута»), а не false. На твоём образце результат одинаковый, а при false
   в адресе /x?a=1&section=2 текст «&sect» превращается в «§» (то же &copy, &para). Если хочешь строго false, это одна буква в decodeEntities, но тогда
   тест anAddressWithAnUnescapedAmpersandIsNotMangledByLegacyEntities придётся убрать.

2. АНОНИМНАЯ СТАТИСТИКА ВСЕГДА ВКЛЮЧЕНА
   - StatsPolicy: удалены StatsConsent, isEnabled, withDefault и проверка согласия в nextPing. В StatsState больше нет поля consent.
   - StatsStore: ключ "consent" из SharedPreferences("stats") не читается (старый отказ NO просто игнорируется) и стирается при ближайшем сохранении.
   - StatsLifecycle.onActivityResumed: если открыта MainActivity, сразу StatsReporter.get(app).pingIfDue(). Он сам проверяет StatsConfig.enabled
     (PING_URL не пустой), отладочную сборку и «не чаще раза в сутки».
   - StatsPolicyTest переписан: первый сигнал без всякого выбора, в состоянии нет поля для отказа, старый стейт с датами продолжает слать, API согласия удалён.
     StatsTest.kt (это тест статистики ОЦЕНОК, Stats.kt, а не телеметрии) к согласию не относился, менять там было нечего.
   - Что уходит, не менялось: версия приложения и три отметки (новая неделя, новый месяц, первый сигнал), без идентификатора.

3. НАСТРОЙКИ
   - Из fragment_settings.xml удалены statsSection и swStats, из SettingsFragment код их привязки.
   - Весь экран обёрнут в ScrollView с fillViewport="true": прежний корень был обычным LinearLayout без прокрутки, и после добавления раздела «Каникулы»
     нижние разделы просто обрезались. Корневой LinearLayout теперь wrap_content по высоте внутри ScrollView.

4. СЕССИЯ И КАНИКУЛЫ: проверено, всё из v38 на месте, дублей нет, менять не пришлось
   - GradesParser: thesis по td[headers*=TEZA] / td[headers*=EXAMEN] (константа THESIS_CELL), unknownHeaders для остальных headers в report_table_sem*,
     одно сообщение в AGENDA_DEBUG на набор (UnknownHeaderLog в PortalDataSync).
   - Средний с тезой: Stats.subjectAverages -> ThesisMath.finalGrade; SubjectAdapter: бейдж «Теза: N» в рамке; AnalyticsFragment: вкладка «Сессия».
   - Карточка каникул на Главной (по умолчанию включена, подпись ведёт в Настройки) и уведомление о каникулах (по умолчанию выключено) работают от тех же
     HolidaySettings. К прокрутке отношения не имеют: разделы лежат внутри нового ScrollView, RadioGroup «за сколько дней» просто показывается и прячется.

5. НЕ ПРОВЕРЕНО
   Настоящий ./gradlew test и сборка, вид прокрутки на телефоне (в том числе клавиатура и маленькие экраны), реальный сигнал статистики после обновления.
   Важно про политику: отключить статистику теперь нельзя, поэтому текст политики конфиденциальности и FAQ на сайте надо обновить (там сказано, что её можно отключить).
