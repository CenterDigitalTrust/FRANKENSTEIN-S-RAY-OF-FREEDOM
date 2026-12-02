# Implementation Plan: Companion («Спутник»)

## Overview

План реализует дизайн на Kotlin небольшими шагами. Каждая задача оставляет проект в собираемом состоянии (`./gradlew build` проходит), поэтому после любой задачи можно сделать коммит и прерваться без потерь (отключения света). Порядок:

1. Скелет Gradle, steering-файл, README, контент (`scenarios/`, `lang/`, `config/`).
2. Чистый JVM-модуль `:core`: вся доменная логика и property-based тесты Kotest. Приложение в Базовом_режиме работает без API_ключа.
3. `:data` (Room, Keystore, DataStore, экспорт).
4. `:speech` и `:sensors` (SpeechRecognizer, TTS, CameraX, ML Kit, Sensor_Service).
5. `:llm` (OpenAiLlmClient, проверяется MockWebServer и FakeLlmClient).
6. `:ui` (Compose-экраны).
7. `:app` (манифест, Hilt, напоминания, эскалация на Android).
8. Готовность к демо.

Генераторы Kotest лежат в `core/src/testFixtures`. Базовые генераторы находятся в `Generators.kt`, генераторы отдельных областей — в отдельных файлах `gen/<Область>Arbs.kt`, чтобы параллельные задачи не правили один файл. Каждый property-тест помечается комментарием `// Feature: companion-app, Property N: ...` и выполняет не меньше 100 итераций (500 для свойств 17, 22, 40, 61, 67, 69, 72).

## Tasks

- [x] 1. Скелет проекта и документация
  - [x] 1.1 Создать многомодульный Gradle-проект
    - `settings.gradle.kts`, корневой `build.gradle.kts`, `gradle.properties`, Gradle wrapper
    - `gradle/libs.versions.toml` по фрагменту из дизайна (зафиксировать актуальные стабильные версии)
    - `build-logic/` с convention-плагинами: `jvm-core` (Kotlin JVM, kotlinx.serialization, Kotest JUnit 5, `java-test-fixtures`), `android-library` (minSdk 33, targetSdk 35), `compose`
    - Модули `:core` (JVM), `:data`, `:sensors`, `:speech`, `:llm`, `:ui`, `:app` с пустыми исходниками и пакетом `app.companion`; Android-модули зависят только от `:core`, `:app` зависит от всех
    - Пустой Kotest-тест в `:core`, чтобы `./gradlew :core:test` проходил
    - _Requirements: 6.8, 19.6_

  - [x] 1.2 Создать steering-файл и README
    - `.kiro/steering/ethics-and-dialogue.md` с `inclusion: always`, составленный из разделов 0 и 4 Документа_предметной_области
    - `README.md` с разделом «Библиотека сценариев — черновик»: проверка психологом и юристом, знающими практику Украины (УДО, служба пробации); исследования в основном из США, Канады и Европы; как собрать проект в Базовом_режиме без API_ключа
    - _Requirements: 22.1, 22.2_

- [x] 2. Модель предметной области и контент
  - [x] 2.1 Реализовать типы модели в `:core`
    - `model/`: `Level`, `Language`, `AddressForm`, `ScenarioId`, `SignId`, `Localized`, `PromptVariants`, `Scenario`, `Sign`, `Elevation`, `ReviewStatus`, `RiskFactor`, `DialogueContext`
    - `time/`: `Clock`, `Timestamp` (секунды эпохи + часовой пояс), `timeOfDay()` в формате ЧЧ:ММ
    - `lang/LanguagePack.kt`: `LanguagePack`, `LanguageLists`, `ForbiddenCategory`, `ActionEntry`, `LegalTopic`, `LegalKind`, интерфейс `LocalizationManager`
    - _Requirements: 9.1, 14.4, 19.1, 11.4_

  - [x] 2.2 Создать Библиотеку_сценариев S01–S14
    - 14 файлов `scenarios/Sxx-*.json` по разделу 3 Документа_предметной_области и примеру S02 из дизайна; тексты на uk, ru, en, формы «ты» и «вы» для uk и ru, статус `DRAFT`
    - Уровни: S01, S07, S08, S09, S13 — жёлтый; S02, S06, S10 — жёлтый с повышением до оранжевого; S03, S04, S05 — оранжевый; S11, S12 — красный с `escalation = true`; S14 — зелёный
    - Статические_подсказки сократить до 2 предложений и одного действия (ОД3); S11 использует подстановку `{helpline_number}` и имеет вариант без номера
    - S11 содержит Признак `danger_signal`
    - `scenarios/schema/scenario.schema.json`
    - _Requirements: 9.1, 9.2, 9.3, 18.7, 18.12, 18.13_

  - [x] 2.3 Создать языковые файлы `lang/uk.json`, `lang/ru.json`, `lang/en.json`
    - Все Языковые_списки по структуре `lang/ru.json` из дизайна: маркеры предположения, запрещённые выражения по 5 категориям со словоформами, действия с леммами, опоры, похвала, сигналы опасности, правовые темы, команды отклонения, фразы «почему ты так сказал?», `imperativeStarts`, перенаправления к адвокату, фразы поддержки, стоп-слова
    - Нейтральные_резервные_формулировки для типов PROMPT, QUESTION, ANSWER, RECOMMENDATION в формах «ты» и «вы»; шаблоны Базового_режима для вечернего диалога, включая вопрос «Что для тебя сейчас важно?»
    - _Requirements: 11.1, 11.6, 12.11, 12.17, 17.2, 18.8, 19.1_

  - [x] 2.4 Создать файлы конфигурации
    - `config/sign-detectors.json` (ключевые фразы на 3 языках, метки ML Kit с порогами, `loud_voices`) для всех Признаков S01–S14
    - `config/help-contacts.json` с `null` по умолчанию, `config/substitutions.json` (`helpline_number`), `config/sources.json` (источники разделов 2 и 8)
    - _Requirements: 9.1, 9.8, 18.12, 18.13_

  - [x] 2.5 Подготовить test fixtures `:core`
    - `FakeClock`, базовые генераторы в `Generators.kt`: `Arb.language()`, `Arb.level()`, `Arb.addressForm()`, `Arb.timestamps(zone)`, `Arb.scenario()`, `Arb.library()`, `Arb.languagePack()`
    - _Requirements: 9.1, 14.4_

- [x] 3. Работа с текстом и языками
  - [x] 3.1 Реализовать `TextNormalizer`, `PhraseMatcher`, `SentenceSplitter`, `PhoneNumberScanner`
    - Токенизация NFC и нижний регистр, апострофы, совпадение по последовательности токенов
    - Предложение оканчивается на «.», «!», «?» или концом текста, многоточие считается одним концом
    - _Requirements: 17.2, 17.3, 23.1_

  - [x] 3.2 Реализовать загрузку `LanguagePack` из `lang/*.json`, `HeuristicLanguageDetector` и проверку доступности языков
    - Детектор: латиница → en; `і ї є ґ` → uk; `ы э ё ъ` → ru; иначе по стоп-словам; `null`, если язык не определён
    - `LanguageAvailability.availableLanguages()` предлагает только языки с полным набором списков, текстов и полей библиотеки
    - _Requirements: 17.4, 19.1, 19.5, 19.6_

  - [ ]* 3.3 Написать property-тест неполных языков
    - **Property 60: Неполные языки не предлагаются**
    - **Validates: Requirements 19.5**

  - [ ]* 3.4 Написать unit-тесты для нормализации и подсчёта предложений
    - Апострофы, дефисы, совпадение внутри слова («пить» в «пропить»), многоточие, текст без конечной точки
    - _Requirements: 17.2, 23.1_

- [x] 4. Разбор и печать Библиотеки_сценариев
  - [x] 4.1 Реализовать `ScenarioDto`, `ScenarioParser`, `ScenarioValidator`, интерфейс `ScenarioLibrary` и простую реализацию в памяти
    - Все проверки 9.1 и 9.5–9.8, ошибки `ScenarioError` с именем файла, id и полем
    - Сортировка файлов по имени, при дубликате id побеждает первый файл
    - Маркеры предположения в Статических_подсказках не проверяются
    - _Requirements: 9.1, 9.5, 9.6, 9.7, 9.8, 9.9, 9.13_

  - [x] 4.2 Реализовать `ScenarioPrinter`
    - Имя файла `{id}.json`, pretty JSON с фиксированным порядком ключей
    - _Requirements: 9.11_

  - [x] 4.3 Реализовать загрузчик библиотеки с резервной встроенной копией
    - Задача Gradle `generateBuiltInLibrary` в `core/build.gradle.kts` генерирует `BuiltInLibrary.kt` из `scenarios/`; сборка падает, если копия не разбирается
    - `ScenarioLibraryLoader`: при отсутствии файлов или нуле загруженных Сценариев используется `BuiltInLibrary`, флаг `usedBuiltIn`
    - _Requirements: 9.3, 9.4, 9.10_

  - [ ]* 4.4 Написать property-тест обратимости печати и разбора
    - **Property 14: Обратимость печати и разбора библиотеки**
    - **Validates: Requirements 9.11, 9.12**

  - [ ]* 4.5 Написать property-тест отклонения некорректных файлов
    - **Property 15: Некорректные файлы отклоняются, корректные загружаются**
    - **Validates: Requirements 9.1, 9.5, 9.6, 9.7, 9.8**

  - [ ]* 4.6 Написать property-тест дубликатов идентификаторов
    - **Property 16: Дубликаты идентификаторов**
    - **Validates: Requirements 9.9**

- [x] 6. Признаки, выбор Сценария и ограничения частоты
  - [x] 6.1 Реализовать пакет `signs/`
    - Загрузка `SignDetectorConfig`, `KeywordSignSource` (возвращает только `SignId`, текст не хранит), `ImageLabelMapper`, `LoudnessAnalyzer`, `DangerSignalDetector`, `SignWindow` (окно 10 с)
    - Сигнал опасности добавляет Признак `danger_signal`
    - _Requirements: 5.2, 6.9, 6.12, 10.1, 18.7_

  - [x] 6.2 Реализовать `ScenarioMatcher`
    - Повышенный Уровень при повышающем Признаке, выбор по максимальному Уровню, при равенстве — наименьший id; `null` без совпадений
    - _Requirements: 10.1, 10.8, 10.9, 10.11_

  - [ ]* 6.3 Написать property-тест правила выбора Сценария
    - **Property 17: Правило выбора Сценария**
    - **Validates: Requirements 10.1, 10.11**

  - [ ]* 6.4 Написать property-тест детерминированности выбора
    - **Property 18: Детерминированность выбора**
    - **Validates: Requirements 10.8**

  - [ ]* 6.5 Написать property-тест монотонности оценки
    - **Property 19: Монотонность оценки**
    - **Validates: Requirements 10.9**

  - [x] 6.6 Реализовать `PromptRateLimiter`
    - Повтор 600 с, лимит 6 в скользящем часе, отклонение Пользователем 1800 с при команде в пределах 30 с, учитываются только завершённые произнесения, красный Уровень всегда разрешён
    - _Requirements: 10.5, 10.6, 10.10, 10.12, 10.13, 18.9_

  - [ ]* 6.7 Написать property-тест ограничений частоты
    - **Property 22: Ограничения частоты подсказок**
    - **Validates: Requirements 10.5, 10.6, 10.10, 10.12, 10.13, 18.9**

- [x] 7. Response_Filter и проверка формата
  - [x] 7.1 Реализовать `ResponseFilter` и `FallbackTexts`
    - Проверки: запрещённые выражения по категориям, неизвестные номера телефонов, чужой язык (только при уверенном определении), маркеры предположения для текстов LLM
    - `checkWithin(budget = 300 мс)`: тайм-аут даёт `Reject(Timeout)`
    - _Requirements: 11.1, 11.2, 17.1, 17.2, 17.3, 17.4, 17.5, 17.8_

  - [x] 7.2 Реализовать `FormatChecker`
    - `checkPrompt` (≤ 2 предложений, ровно одно действие по леммам, ≤ 1 опоры), `checkRecommendation` (одно действие, 1–30 слов, начинается со слова из `imperativeStarts`, называет ситуацию), `containsAction`
    - _Requirements: 12.6, 13.3, 23.1_

  - [ ]* 7.3 Написать property-тест маркеров предположения
    - **Property 24: Маркеры предположения в текстах LLM**
    - **Validates: Requirements 11.1, 11.2**

  - [ ]* 7.4 Написать property-тест полноты фильтра
    - **Property 28: Полнота фильтра**
    - **Validates: Requirements 11.8, 17.1, 17.2, 17.9, 23.5**

  - [ ]* 7.5 Написать property-тест неизвестных номеров телефонов
    - **Property 29: Неизвестные номера телефонов**
    - **Validates: Requirements 17.3**

  - [ ]* 7.6 Написать property-тест отклонения чужого языка
    - **Property 30: Чужой язык отклоняется**
    - **Validates: Requirements 17.4, 19.3**

  - [x] 7.7 Написать `ContentValidationTest` для реального контента
    - Читает `scenarios/`, `lang/`, `config/`: 14 Сценариев S01–S14 с Уровнями из 9.3, каждый в своём файле, разбор без ошибок
    - Все Нейтральные_резервные_формулировки всех языков проходят Response_Filter
    - Все Статические_подсказки проходят формат 23.1; Безопасные_действия начинаются со слова из `imperativeStarts`; нарушения выводятся списком для редактора
    - `BuiltInLibrary` совпадает с `scenarios/`; тестовый язык `xx` из фикстур становится доступным без изменения кода; разбор 500 сгенерированных файлов быстрее 2 с
    - _Requirements: 9.2, 9.3, 9.4, 17.10, 19.6, 23.1_

  - [ ]* 7.8 Написать unit-тест тайм-аута фильтра
    - Медленный `LanguageDetector`: результат `Reject(Timeout)`, непроверенный текст не возвращается
    - _Requirements: 17.5, 17.8_

- [x] 8. Абстракция языковой модели в `:core`
  - [x] 8.1 Реализовать пакет `llm/` и типы вечера, нужные запросам
    - `LlmPayload` (только поля разрешённого перечня), `CommunicationRules`, `LlmTask`, `LlmResult`, `BaseModeReason`, DTO ответов, интерфейс `LlmClient`, `PromptTemplates` (4 шаблона и общий блок правил), `LlmRequestBuilder`, `DisabledLlmClient`
    - `evening/Stage.kt` и `evening/Agenda.kt` (`AgendaItem`), которые использует `LlmRequestBuilder`
    - _Requirements: 11.3, 16.1, 16.4, 16.5, 16.8_

  - [x] 8.2 Реализовать `FakeLlmClient` в test fixtures
    - Программируемые ответы, задержки и ошибки, журнал полученных `LlmPayload`; генератор `Arb.llmBehavior()` в `gen/LlmArbs.kt`
    - _Requirements: 16.6, 23.5_

  - [ ]* 8.3 Написать property-тест разрешённого перечня полей запроса
    - **Property 51: Разрешённый перечень полей запроса**
    - **Validates: Requirements 11.3, 16.5, 16.8**

- [x] 9. Записи сессий в `:core`
  - [x] 9.1 Реализовать модели записей, `RecordCodec` и `RecordInvariants`
    - `ActiveSessionRecord`, `EveningRecord`, `TriggerEntry`, `PausePeriod`, `AgendaEntry`, `ReplacementEvent`, `EscalationEvent`, `DialogueTurn`, `SituationEntry`, `TomorrowPlanRecord`, `RecommendationRecord`, `DaySummary`, `DaySummaryRecord`, `CloseReason`, `RecordEvent`
    - Поля только из 14.2 и 14.3; `AppLogger` с методами только для кодов и чисел
    - _Requirements: 14.2, 14.3, 14.4, 14.5, 14.6, 14.7_

  - [ ]* 9.2 Написать property-тест обратимости сериализации записи
    - **Property 44: Обратимость сериализации Записи_сессии**
    - **Validates: Requirements 12.13, 13.4, 14.4, 14.6**

  - [x] 9.3 Реализовать `SessionStore`, `SessionRecorder` и `InMemorySessionStore`
    - Идемпотентный `upsert`, журнал открытой записи, `closeOpenRecordsAfterCrash`, до 3 повторов с интервалом ≥ 1 с
    - `InMemorySessionStore` с инъекцией сбоев — в test fixtures
    - _Requirements: 5.5, 14.1, 14.8, 14.9, 14.10, 15.12_

  - [ ]* 9.4 Написать property-тест идемпотентного сохранения
    - **Property 46: Идемпотентное сохранение без частичных записей**
    - **Validates: Requirements 14.1, 14.9, 15.12**

  - [ ]* 9.5 Написать property-тест восстановления после аварии
    - **Property 47: Восстановление после аварии**
    - **Validates: Requirements 5.5, 14.10**

  - [x] 9.6 Добавить поле `delivery` в `TriggerEntry` с совместимостью старых записей
    - `TriggerEntry.delivery: DeliveryMode? = null` (тип из задачи 10.8): для `SPOKEN` — речью или Тихим_уведомлением_подсказки
    - `RecordCodec` читает записи без поля `delivery` (значение по умолчанию `null`), уже сохранённые записи загружаются без ошибок; `RecordInvariants` не меняются
    - `Arb.sessionRecord()` генерирует `delivery`, чтобы Property 44 проверяла обратимость с новым полем
    - _Requirements: 10.7, 10.16, 14.4, 14.6_

  - [ ]* 9.7 Написать unit-тест чтения старых записей
    - JSON записи, сохранённой до появления `delivery`, разбирается с `delivery = null`; запись с `delivery = SILENT_NOTIFICATION` проходит обратимость
    - _Requirements: 10.16, 14.6_

- [x] 10. Escalation_Manager в `:core`
  - [x] 10.1 Реализовать пакет `escalation/` и интерфейс `VoiceOutput`
    - `VoiceOutput`, `SpeakResult`; `ContactRole`, `HelpContacts`, `VerifiedNumber`, `CuratorNotifier`, `CallLauncher`, `HelpUi`, `EscalationPolicy` (кнопки по заданным номерам, предупреждение о проверке старше 180 дней), `EscalationManager` (`onRed`, `afterSpoken`), `SupportPhraseScheduler`
    - Событие эскалации без номеров телефонов
    - _Requirements: 18.1, 18.2, 18.3, 18.4, 18.5, 18.6, 18.8, 18.10, 18.11, 18.12, 18.13_

  - [ ]* 10.2 Написать property-тест кнопок звонка и номеров помощи
    - **Property 56: Кнопки звонка и номера помощи**
    - **Validates: Requirements 18.11, 18.12, 18.13**

  - [ ]* 10.3 Написать property-тест уведомления Куратора
    - **Property 57: Уведомление Куратора только с согласием и минимальным содержимым**
    - **Validates: Requirements 18.5, 18.6**

  - [ ]* 10.4 Написать property-тест события эскалации без номеров
    - **Property 58: Событие эскалации без номеров телефонов**
    - **Validates: Requirements 18.10**

  - [ ]* 10.5 Написать property-тест расписания фраз поддержки
    - **Property 59: Расписание фраз поддержки**
    - **Validates: Requirements 18.8**

  - [x] 10.6 Реализовать `AudioOutputClassifier` и интерфейс `AudioDeviceAnswers`
    - `speech/AudioOutputClassifier.kt`: `OutputKind`, `DeviceKey` (SHA-256 строки «тип|адрес|имя»), `OutputDevice`, `DeviceAnswer`, `DeviceClass`, `RouteState` (`Private`, `NotPrivate(needsAnswer)`)
    - `classify`: проводные наушники и гарнитура, USB-гарнитура, BLE-гарнитура, слуховой аппарат — приватны по типу; `BLUETOOTH_CLASSIC` и `USB_OTHER` — приватны только с ответом `PRIVATE`, без ответа `NEEDS_ANSWER`; динамик, слуховой динамик телефона, BLE-колонка, широковещательный BLE и прочие — не приватны
    - `route`: `Private` тогда и только тогда, когда список маршрута не пуст и каждое устройство `PRIVATE`; устройства без ответа перечислены в `needsAnswer`
    - `speech/AudioDeviceAnswers.kt`: интерфейс `answers`, `set(key, displayName, answer)`, `forget(key)`; `InMemoryAudioDeviceAnswers` в test fixtures; генераторы `Arb.outputDevices()` (все `OutputKind`, пустой и смешанный маршрут, повторяющиеся ключи) и `Arb.deviceAnswers()` в `gen/AudioArbs.kt`
    - _Requirements: 8.3_

  - [ ]* 10.7 Написать property-тест классификации маршрута
    - **Property 69: Классификация маршрута: динамик и колонки никогда не приватны**
    - **Validates: Requirements 8.3**

  - [x] 10.8 Переработать `VoiceOutput` и реализовать `PromptOutput` и `PrivatePromptOutput`
    - `speech/VoiceOutput.kt`: `OutputRoute` (`PRIVATE_ONLY`, `ANY`), `TtsReadiness` (`INITIALIZING`, `READY`, `UNAVAILABLE`), `SpeakResult.RouteLost`, `speak(text, language, route)`, `readiness(language)`; `speaking` — только фактический звук речи
    - `speech/PromptOutput.kt`: `DeliveryMode`, `SilentReason`, `DeliveryResult` (`Spoken`, `SilentNotification`, `NotDelivered`) и `mode`, интерфейс `PromptOutput.deliver`, `DeliveryDecision`, `DeliveryPolicy.decide` (речь тогда и только тогда, когда маршрут `Private`, громкость больше 0 и `READY`), `fun interface SilentPromptNotifier`
    - `speech/PrivatePromptOutput.kt`: `Silent(reason)` → `silent.show(text, language)` сразу, речь не запускается; `Speak` → `speak(…, PRIVATE_ONLY)`: `Completed` → `Spoken`, `RouteLost` → `SilentNotification(ROUTE_LOST)`, `Failed` → `SilentNotification(TTS_ERROR)`, `NotStarted` → `NotDelivered`; `show == false` → `NotDelivered`; тихое уведомление не позднее 2 с, повторной речи нет
    - Test fixtures: `FakeVoiceOutput` (программируемые `SpeakResult`, флаг `speaking` только во время «речи»), `FakeSilentPromptNotifier`, `FakePromptOutput`; генератор `Arb.deliveryOutcomes()` в `gen/AudioArbs.kt`
    - Чтобы сборка проходила, минимально обновить вызовы и реализации: `TtsVoiceOutput` принимает `route` (полная логика — задача 22.4), `EveningViewModel` вызывает `speak(…, ANY)`, `RiskAgent` и `EscalationManager` — `speak(…, PRIVATE_ONLY)` до задач 10.13 и 11.11; фейки в существующих тестах получают новый параметр
    - _Requirements: 5.7, 8.1, 8.3, 8.4, 8.7, 8.8, 8.9, 10.13_

  - [ ]* 10.9 Написать property-тест решения и запасного пути доставки
    - **Property 70: Решение и запасной путь доставки дневной Подсказки**
    - **Validates: Requirements 5.7, 8.1, 8.3, 8.4, 8.7, 8.8, 8.9**

  - [x] 10.10 Реализовать `SilentPromptPolicy` и `PromptNotificationTracker`
    - `speech/SilentPromptPolicy.kt`: `RingerMode`, `DeviceAlertState`, `PromptChannel`, `PromptNotificationSpec`; `spec`: канал `PROMPTS` тогда и только тогда, когда режим звука `NORMAL` и «Не беспокоить» выключен, иначе `PROMPTS_QUIET`; заголовок и публичная версия — нейтральный заголовок Выбранного_языка; текст Подсказки только при незаблокированном устройстве
    - `speech/PromptNotificationTracker.kt`: `onPost` выдаёт новый id и `alert = true`, полный текст хранится только в памяти; `onLockChanged` перепубликует каждый ещё активный id с `alert = false` (без текста при блокировке, с полным текстом после разблокировки); закрытые уведомления снова не публикуются
    - Генераторы `Arb.deviceAlertState()` и `Arb.lockEvents()` (блокировка, выключение экрана, разблокировка, закрытие уведомления) в `gen/NotificationArbs.kt`
    - _Requirements: 8.9, 8.10, 8.11, 8.13, 8.14_

  - [ ]* 10.11 Написать property-тест содержимого и канала Тихого_уведомления_подсказки
    - **Property 71: Содержимое и канал Тихого_уведомления_подсказки**
    - **Validates: Requirements 8.9, 8.10, 8.11, 8.13**

  - [ ]* 10.12 Написать property-тест экрана блокировки и разблокировки
    - **Property 72: Экран блокировки и разблокировка**
    - **Validates: Requirements 8.11, 8.14**

  - [x] 10.13 Переработать `EscalationManager`, `SupportPhraseScheduler` и `HelpUi` для приватного вывода
    - `HelpUi.showOrangeOffer(buttons, offerText)` и `HelpUi.showSupportPhrase(text)`
    - `EscalationManager` получает `route: () -> RouteState` и вызывает `VoiceOutput` только с `PRIVATE_ONLY`; `afterSpoken` заменяется на `afterDelivered(match, delivery, ctx)`: оранжевый Уровень — предложение связаться с Куратором голосом при `RouteState.Private`, иначе `offerText` в уведомлении с Кнопкой_звонка «Куратор», не позднее 2 с после окончания речи или показа Тихого_уведомления_подсказки; зелёный и жёлтый — без предложения
    - `SupportPhraseScheduler` и `SupportPhraseOutcome`: фраза поддержки произносится при `RouteState.Private`, иначе показывается через `showSupportPhrase` без звука; при `RouteLost` та же фраза сразу показывается текстом и не произносится повторно; показ текстом считается как произнесение (не чаще 1 раза в 60 с, не более 10 раз, до Кнопки_звонка или «Мне лучше»); фразы не уходят в `SilentPromptNotifier` и `speak(…, ANY)`
    - Текст предложения связаться с Куратором — одно предложение на uk, ru, en в формах «ты» и «вы», мягкий тон без обещаний исхода; если шаблона нет в `lang/*.json`, добавить его, проверка в `ContentValidationTest` через Response_Filter
    - Чтобы сборка проходила, обновить вызов в `RiskAgent`, `EscalationTest` и минимально `HelpController` в `:ui` (показ текста — задача 26.10)
    - _Requirements: 8.3, 18.1, 18.2, 18.3, 18.8, 18.14_

  - [ ]* 10.14 Написать property-тест реплик эскалации
    - **Property 75: Реплики эскалации следуют правилу приватного вывода**
    - **Validates: Requirements 18.3, 18.8, 18.14**

- [x] 11. Risk_Agent и дневная подсказка
  - [x] 11.1 Реализовать интерфейс `SpeechEngine` и `PromptSource`
    - `dayPrompt`: LLM с тайм-аутом 3 с → фильтр, маркеры, формат → иначе Статическая_подсказка → иначе `RejectedFormat`; события замены
    - `staticPrompt`: форма обращения, подстановка `{helpline_number}` или вариант S11 без номера
    - _Requirements: 10.2, 10.4, 11.2, 11.4, 16.6, 16.7, 17.6, 17.7, 18.12, 18.13, 23.6_

  - [x] 11.2 Реализовать `RiskAgent` и `AgendaCollector`
    - Порядок по диаграмме «Дневная подсказка»: красный Уровень без LLM и без ограничителя, не позднее 2 с; остальные — не позднее 4 с; запись срабатываний (произнесено, подавлено, не произнесено, отклонено по формату)
    - Команда «Всё в порядке» в течение 30 с; расшифровка отбрасывается сразу после поиска
    - Повестка_вечера и Положительные_отклики для зелёного Уровня
    - _Requirements: 6.9, 10.2, 10.3, 10.7, 10.10, 10.11, 10.12, 10.13, 10.14, 10.15, 18.9_

  - [ ]* 11.3 Написать property-тест итога дневной подсказки
    - **Property 20: Итог дневной подсказки ниже красного Уровня**
    - **Validates: Requirements 10.2, 10.4, 10.7, 16.7, 16.11, 23.6**

  - [ ]* 11.4 Написать property-тест красного Уровня
    - **Property 21: Красный Уровень обходит LLM и запускает эскалацию**
    - **Validates: Requirements 10.3, 18.9, 23.2**

  - [ ]* 11.5 Написать property-тест Повестки_вечера
    - **Property 23: Повестка вечера отражает произнесённые подсказки**
    - **Validates: Requirements 10.14, 10.15**

  - [ ]* 11.6 Написать property-тест утечки расшифровки
    - **Property 10: Расшифровка речи не покидает Risk_Agent**
    - **Validates: Requirements 6.9, 6.12, 14.5**

  - [ ]* 11.7 Написать property-тест формы обращения
    - **Property 25: Форма обращения применяется ко всем текстам**
    - **Validates: Requirements 11.4**

  - [ ]* 11.8 Написать property-тест правила замены
    - **Property 31: Правило замены отклонённого текста**
    - **Validates: Requirements 17.6, 17.7**

  - [ ]* 11.9 Написать property-тест действий по Уровню
    - **Property 55: Действия по Уровню**
    - **Validates: Requirements 18.1, 18.2, 18.3, 18.4, 23.3**

  - [ ]* 11.10 Написать property-тест формата подсказок всей библиотеки
    - **Property 65: Формат итоговой Подсказки для всей библиотеки**
    - **Validates: Requirements 23.1**

  - [x] 11.11 Перевести `RiskAgent` на `PromptOutput.deliver`
    - Конструктор получает `PromptOutput` вместо `VoiceOutput`; Подсказки всех Уровней, включая Статическую_подсказку красного Уровня, доставляются только через `deliver`
    - `Spoken` и `SilentNotification` обрабатываются одинаково: момент окончания речи или публикации уведомления — момент завершения; `limiter.onCompleted`, запись «произнесено» с `delivery = mode`, окно команды «Всё в порядке» 30 с, Повестка_вечера и Положительные_отклики
    - `NotDelivered` (ни речь, ни уведомление за 3 с) записывается как «не произнесено», не повторяется и не учитывается в повторе Сценария и лимите в час
    - После доставки вызывается `escalation.afterDelivered(match, mode, ctx)`
    - Обновить `RiskAgentTest` под `FakePromptOutput`
    - _Requirements: 10.3, 10.5, 10.6, 10.7, 10.10, 10.13, 10.14, 10.15, 10.16, 18.1, 18.2, 18.3_

  - [ ]* 11.12 Написать property-тест засчитывания тихого уведомления
    - **Property 74: Тихое уведомление засчитывается как доставка**
    - **Validates: Requirements 10.5, 10.6, 10.7, 10.10, 10.13, 10.14, 10.15, 10.16**

- [x] 13. Согласие и состояние сессии
  - [x] 13.1 Реализовать `ConsentState` и `ConsentPolicy`
    - Проверка версии текста согласия, независимость запуска сессии от отдельных согласий, неактивная кнопка без отметки
    - _Requirements: 1.3, 1.4, 1.10, 1.11_

  - [x] 13.2 Реализовать `SessionStateMachine`
    - Состояния `Idle`, `Running`, `Paused`, `Ended`; события и эффекты из дизайна; пауза на 15/30/60 минут с сигналом; `ResumeFailed` оставляет Паузу; восстановление прежних датчиков
    - _Requirements: 1.8, 2.8, 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 3.9, 3.10, 4.8, 4.10_

  - [ ]* 13.3 Написать property-тест запуска без согласия
    - **Property 1: Без действительного согласия сессия не запускается**
    - **Validates: Requirements 1.4, 1.10, 1.11**

  - [ ]* 13.4 Написать property-тест одной записи и Пауз
    - **Property 2: Одна запись на сессию и корректные Паузы**
    - **Validates: Requirements 3.3, 3.4, 3.7, 3.9, 3.10**

  - [ ]* 13.5 Написать property-тест выхода из Паузы
    - **Property 3: Выход из Паузы восстанавливает прежние датчики**
    - **Validates: Requirements 4.8**

  - [ ]* 13.6 Написать property-тест завершающих событий
    - **Property 4: Завершающие события всегда завершают сессию**
    - **Validates: Requirements 1.8, 2.8, 3.5, 4.10**

  - [ ]* 13.7 Написать property-тест инвариантов записи
    - **Property 45: Инварианты записи**
    - **Validates: Requirements 14.7**

- [x] 14. Вспомогательные чистые компоненты
  - [x] 14.1 Реализовать `PermissionPlanner` и `IndicatorMapper`
    - _Requirements: 2.1, 2.7, 4.3, 4.7_

  - [ ]* 14.2 Написать property-тест индикатора
    - **Property 5: Индикатор отражает фактическое состояние датчиков**
    - **Validates: Requirements 4.3, 4.7**

  - [ ]* 14.3 Написать property-тест плана разрешений
    - **Property 6: План запросов разрешений**
    - **Validates: Requirements 2.1, 2.7**

  - [x] 14.4 Реализовать `FrameThrottle`, `BatteryEconomy` и `Pixelator`
    - Пикселизация 6 блоков по ширине, расширение рамки на 20 % с обрезкой по краям кадра
    - _Requirements: 5.1, 5.6, 6.1_

  - [ ]* 14.5 Написать property-тест частоты кадров
    - **Property 7: Частота кадров в границах**
    - **Validates: Requirements 5.1**

  - [ ]* 14.6 Написать property-тест гистерезиса экономии заряда
    - **Property 8: Гистерезис экономии заряда**
    - **Validates: Requirements 5.6**

  - [ ]* 14.7 Написать property-тест пикселизации
    - **Property 9: Расширение и пикселизация области лица**
    - **Validates: Requirements 6.1**

  - [x] 14.8 Реализовать `RecognizerRetryPolicy`, `RecognitionGate.mutedIntervals`, `VoiceSettings`, `ApiKeyMasker`, `RecordCipher` и `AesGcmCipher`
    - _Requirements: 7.5, 8.2, 8.5, 15.9, 16.3_

  - [ ]* 14.9 Написать property-тест перезапусков распознавания
    - **Property 11: Отказ от перезапусков распознавания**
    - **Validates: Requirements 7.5**

  - [ ]* 14.10 Написать property-тест выключения распознавания во время Подсказки
    - **Property 12: Распознавание выключено во время Подсказки**
    - **Validates: Requirements 8.2**

  - [ ]* 14.11 Написать property-тест настроек голоса
    - **Property 13: Настройки голоса в допустимых границах**
    - **Validates: Requirements 8.5**

  - [ ]* 14.12 Написать property-тест маскирования ключа
    - **Property 54: Маскирование ключа**
    - **Validates: Requirements 16.3**

  - [ ]* 14.13 Написать property-тест обратимости шифрования
    - **Property 48: Обратимость шифрования**
    - **Validates: Requirements 15.9**

  - [ ]* 14.14 Написать property-тест остановки распознавания только при речи
    - **Property 73: Распознавание останавливается только при речи**
    - **Validates: Requirements 8.2, 8.12**

- [x] 15. История, срок хранения и План_на_завтра
  - [x] 15.1 Реализовать `PatternAnalyzer`, `HistorySummaryBuilder` и `RetentionPolicy`
    - Статистика за 30 дней, паттерн при ≥ 3 срабатываниях выше зелёного за 7 дней, Сводка_истории ≤ 2000 символов без реплик Пользователя, сортировка всех коллекций
    - _Requirements: 15.8, 20.1, 20.2, 20.3, 20.4, 20.5, 20.6, 20.7_

  - [ ]* 15.2 Написать property-тест статистики и паттернов
    - **Property 61: Статистика и паттерны соответствуют эталону**
    - **Validates: Requirements 20.2, 20.4**

  - [ ]* 15.3 Написать property-тест ограничений Сводки_истории
    - **Property 62: Сводка истории ограничена и не содержит реплик**
    - **Validates: Requirements 20.3**

  - [ ]* 15.4 Написать property-тест детерминированности анализа
    - **Property 63: Детерминированность анализа истории**
    - **Validates: Requirements 20.5**

  - [ ]* 15.5 Написать property-тест списка, удаления и срока хранения
    - **Property 49: Список, удаление и срок хранения**
    - **Validates: Requirements 15.4, 15.5, 15.8, 20.6**

  - [x] 15.6 Реализовать пакет `plan/`
    - `Recommendation` (id = SHA-256 языка и нормализованного текста), `TomorrowPlan`, `PlanExclusions` (168 ч), `RecommendationChecker`, `BasePlanBuilder`, `HomePlanSelector`
    - _Requirements: 13.2, 13.3, 13.5, 13.6, 13.8, 13.9_

  - [ ]* 15.7 Написать property-тест плана Базового_режима
    - **Property 40: План Базового_режима соответствует эталону**
    - **Validates: Requirements 13.2, 13.8**

  - [ ]* 15.8 Написать property-тест исключения «не подходит»
    - **Property 41: Исключение «не подходит» на 168 часов**
    - **Validates: Requirements 13.6, 13.9**

  - [ ]* 15.9 Написать property-тест окна показа плана
    - **Property 42: Окно показа плана на главном экране**
    - **Validates: Requirements 13.5**

- [x] 16. Вечерний диалог
  - [x] 16.1 Реализовать вспомогательные компоненты вечера
    - `FeedbackBalance` (замечание только при positives ≥ 4 × (remarks + 1)), `LegalRouter`, `WhyExplainer`, `SituationAdvisor`, `BaseModeTemplates`, `RatingParser`
    - _Requirements: 11.5, 11.6, 11.7, 12.3, 12.7, 12.9, 12.10_

  - [ ]* 16.2 Написать property-тест баланса поощрений
    - **Property 26: Баланс поощрений и замечаний**
    - **Validates: Requirements 11.5**

  - [ ]* 16.3 Написать property-тест правовых вопросов
    - **Property 27: Правовые вопросы и наказание**
    - **Validates: Requirements 11.6, 11.7, 23.4**

  - [ ]* 16.4 Написать property-тест разбора оценки
    - **Property 33: Разбор оценки дня**
    - **Validates: Requirements 12.3**

  - [ ]* 16.5 Написать property-тест объяснения
    - **Property 36: Объяснение «почему ты так сказал?»**
    - **Validates: Requirements 12.9**

  - [x] 16.6 Реализовать `EveningDialogueMachine`
    - Этапы 1→6, порядок проверки ввода: сигнал опасности → правовой вопрос → «почему?» → LLM
    - Фильтр и маркеры для реплик о Сценарии, замечания через `FeedbackBalance`, не более 5 срабатываний на этапе 3 с названием и ЧЧ:ММ, паттерны в предположительной форме
    - Совет по ситуации с LLM (10 с) или `SituationAdvisor`; план через LLM или `BasePlanBuilder`
    - «Пропустить вопрос», «Завершить диалог», нераспознанная реплика, отметка «базовый режим», эффекты `SavePlan`, `AskSignature`, `SaveRecord`
    - _Requirements: 11.1, 11.2, 11.5, 12.2, 12.4, 12.5, 12.6, 12.8, 12.11, 12.12, 12.13, 12.15, 12.17, 12.18, 13.1, 13.2, 13.3, 13.4, 13.7, 20.4, 21.1, 21.4_

  - [ ]* 16.7 Написать property-тест порядка этапов
    - **Property 32: Порядок этапов вечернего диалога**
    - **Validates: Requirements 12.2, 12.12, 12.17**

  - [ ]* 16.8 Написать property-тест «сначала успехи»
    - **Property 34: Сначала успехи, затем трудности**
    - **Validates: Requirements 12.4, 12.5**

  - [ ]* 16.9 Написать property-тест совета по ситуации
    - **Property 35: Совет по описанной ситуации содержит безопасное действие**
    - **Validates: Requirements 12.6**

  - [ ]* 16.10 Написать property-тест вопроса «Что для тебя сейчас важно?»
    - **Property 37: Вопрос «Что для тебя сейчас важно?»**
    - **Validates: Requirements 12.11**

  - [ ]* 16.11 Написать property-тест сигнала опасности
    - **Property 38: Сигнал опасности прерывает разговор**
    - **Validates: Requirements 12.18, 18.7**

  - [ ]* 16.12 Написать property-тест формы Плана_на_завтра
    - **Property 39: Форма Плана_на_завтра**
    - **Validates: Requirements 13.1, 13.3**

  - [x] 16.13 Добавить тестовый набор правовых вопросов в `ContentValidationTest`
    - Файлы `lang/test-legal-questions.{uk,ru,en}.txt`; каждый вопрос даёт перенаправление к адвокату без выражений категории «юридические гарантии»
    - _Requirements: 23.4_

  - [ ]* 16.14 Написать unit-тесты вечернего диалога в Базовом_режиме
    - Полный проход; ввод «7» с повтором и кнопками; «Пропустить»; «Завершить» на этапе 3; нераспознанная реплика
    - _Requirements: 12.3, 12.12, 12.15, 12.17_

- [x] 17. Подпись Итога_дня
  - [x] 17.1 Реализовать пакет `signing/`
    - `CanonicalJson`, `DaySummaryCanonicalizer`, интерфейс `SummarySigner`, `SignatureVerifier` (SHA-256 + `SHA256withECDSA`, JCA); программный подписчик EC P-256 в test fixtures
    - _Requirements: 21.2, 21.3, 21.5_

  - [ ]* 17.2 Написать property-тест целостности подписи
    - **Property 64: Целостность подписанного Итога_дня**
    - **Validates: Requirements 21.3**

- [x] 18. Вечернее_напоминание
  - [x] 18.1 Реализовать `ReminderState`, `ReminderPolicy`, `ReminderLog` и `ReminderLogs`
    - `firstFireAt` с переходами на летнее и зимнее время, `dayToPlan`, `deadline` (23:59 или показ + 60 мин), чистый `reduce`, не больше 2 отложений
    - _Requirements: 12.1, 12.19, 12.20, 12.21, 12.22_

  - [ ]* 18.2 Написать property-тест лимита отложений
    - **Property 43: Не больше двух отложений, третье напоминание без кнопки «Отложить»**
    - **Validates: Requirements 12.1, 12.20**

  - [ ]* 18.3 Написать property-тест времени показов
    - **Property 66: Время каждого показа напоминания**
    - **Validates: Requirements 12.1, 12.19**

  - [ ]* 18.4 Написать property-тест одного итога за сутки
    - **Property 67: Ровно один итог за сутки**
    - **Validates: Requirements 12.21, 12.22**

  - [x] 18.5 Реализовать `ReminderLogStore`, `ReminderController` и `InMemoryReminderLogStore`
    - `Mutex`, `claimShow` перед показом, `nextPlanned` для таймера Sensor_Service, показ из состояния в памяти при сбое хранилища
    - _Requirements: 12.21, 12.22, 12.25_

  - [ ]* 18.6 Написать property-тест однократного показа
    - **Property 68: Каждое напоминание показывается ровно один раз**
    - **Validates: Requirements 12.25**

  - [ ]* 18.7 Написать unit-тесты сценариев напоминания
    - 21:00 → отложить → 22:00 → отложить → 23:00 без кнопки → смахнуто → «пропущен»; без действий до 23:59 → «пропущен»; диалог из приложения в 20:30 → «начат»; 23:30 с отложением на 00:30 → срок 01:30 суток D
    - _Requirements: 12.20, 12.21, 12.22_

- [x] 20. Хранилище `:data`
  - [x] 20.1 Реализовать `KeystoreAesCipher` и `KeystoreEcSigner`
    - AES-256-GCM ключ `companion_records_aes` без аутентификации пользователя; EC P-256 ключ `companion_summary_ec`, неэкспортируемый; ошибки ключа → `KEY_UNAVAILABLE`
    - _Requirements: 15.1, 15.11, 21.2, 21.5_

  - [x] 20.2 Реализовать Room и `EncryptedSessionStore`
    - `CompanionDatabase`, `RecordEntity`, `RecordDao`, `PlanMarkEntity`, `OpenRecordJournal`; открытые только служебные колонки, содержимое — шифротекст; одна транзакция на сохранение
    - _Requirements: 13.4, 13.6, 13.7, 13.10, 14.1, 14.8, 14.9, 14.10, 15.1, 15.4, 15.5, 15.12_

  - [x] 20.3 Реализовать `EncryptedReminderLogStore`
    - Таблицы `reminder_logs` и `reminder_claims` (`INSERT OR IGNORE`) в `CompanionDatabase`
    - _Requirements: 12.21, 12.25, 15.6, 15.8_

  - [x] 20.4 Реализовать `SettingsRepository`, `SecretStore` и `ConsentRepository`
    - DataStore для настроек и согласий с временем; API_ключ и контакты — AES-GCM отдельным ключом Keystore; модель по умолчанию `gpt-4o-mini`
    - _Requirements: 1.5, 1.6, 1.13, 8.6, 11.4, 16.2, 16.3, 16.10, 19.4_

  - [x] 20.5 Реализовать `RecordExporter`
    - JSON в `cacheDir/export/` через `FileProvider`, `ACTION_SEND` с `createChooser`; хеши, подписи, открытый ключ X.509; без API_ключа
    - _Requirements: 15.7_

  - [x] 20.6 Реализовать `RetentionWorker` и «Удалить все данные»
    - WorkManager раз в 24 ч и при запуске; удаление записей и журналов напоминаний старше срока; полное удаление данных, ключей и настроек
    - _Requirements: 15.6, 15.8_

  - [ ]* 20.7 Написать property-тест экспорта
    - **Property 50: Экспорт содержит только выбранное**
    - **Validates: Requirements 15.7**

  - [ ]* 20.8 Написать Robolectric и instrumented тесты `:data`
    - Транзакции Room без частичных записей, шифрование и подпись на устройстве, восстановление из `open_events`, `RetentionWorker`
    - _Requirements: 14.9, 14.10, 15.1, 15.8, 21.2_

  - [x] 20.9 Реализовать хранилище ответов об аудиоустройствах
    - `DataStoreAudioDeviceAnswers` — реализация `AudioDeviceAnswers` на DataStore: для каждого устройства только хеш-ключ `DeviceKey`, имя для показа и ответ; адрес устройства не хранится и наружу не уходит
    - `answers` как `StateFlow`, `set` из вопроса и из настроек, `forget`; ответы не входят в экспорт
    - «Удалить все данные» очищает ответы вместе с остальными данными; файл в приватной папке, исключён из резервного копирования
    - _Requirements: 8.3, 15.2, 15.6_

  - [ ]* 20.10 Написать Robolectric тесты хранилища ответов
    - Ответ сохраняется после перезапуска, `forget` удаляет устройство, «Удалить все данные» очищает ответы, в хранилище нет адреса устройства
    - _Requirements: 8.3, 15.6_

- [x] 22. Речь `:speech`
  - [x] 22.1 Реализовать `OnDeviceSpeechEngine`, `RecognitionGate` и `LanguageSupportChecker`
    - `createOnDeviceSpeechRecognizer`, `EXTRA_SEGMENTED_SESSION`, перезапуск ≤ 2 с по `RecognizerRetryPolicy`, `ERROR_NO_MATCH` и `ERROR_SPEECH_TIMEOUT` — штатное окончание
    - `cancel()` на время Подсказки и 500 мс после неё; `onRmsChanged` → поток `rms`; проверка `checkRecognitionSupport`
    - _Requirements: 5.2, 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, 8.2_

  - [x] 22.2 Реализовать `TtsVoiceOutput` и `AudioRouteMonitor`
    - Инициализация до 5 с, громкость и скорость, аудиофокус с продолжением после возврата, `ACTION_AUDIO_BECOMING_NOISY`, определение звонка через `AudioManager`; при ошибке — уведомление с текстом и вибрацией 300 мс
    - _Requirements: 5.7, 5.8, 5.9, 8.1, 8.3, 8.4, 8.5, 8.7, 8.8_

  - [ ]* 22.3 Написать instrumented тесты `:speech`
    - Офлайн-распознавание в режиме полёта, `checkRecognitionSupport`, TTS для трёх языков
    - _Requirements: 6.7, 7.1, 7.4, 8.1_

  - [x] 22.4 Переработать `TtsVoiceOutput` под маршрут вывода
    - `speak(text, language, route)`, `readiness(language)`: `UNAVAILABLE` при отсутствии голоса языка, отказе движка или инициализации дольше 5 с — до следующего запуска или смены языка; ожидание инициализации до 1 с только для `ANY`
    - `onPrivateRouteLost()`: `TextToSpeech.stop()` в пределах 1 с только для речи `PRIVATE_ONLY`, результат `RouteLost`, без продолжения и без переключения на другое устройство; речь `ANY` (вечер) отключение наушников не прерывает
    - После возврата аудиофокуса для `PRIVATE_ONLY` маршрут проверяется снова, неприватный маршрут даёт `RouteLost`; окончательная потеря или отказ в фокусе — `Failed`
    - `TtsVoiceOutput` больше не показывает уведомлений и не вибрирует: запасной путь только в `PrivatePromptOutput`
    - Обновить `TtsVoiceOutputTest` и конструктор `TtsVoiceOutput` в `AudioRouteMonitorTest` под новый контракт
    - _Requirements: 5.7, 5.9, 8.1, 8.3, 8.4, 8.7, 8.8, 8.9_

  - [x] 22.5 Переработать `AudioRouteMonitor` в `PrivateAudioRoute`
    - `AudioDeviceKinds.kind(type)` переводит константы `AudioDeviceInfo` в `OutputKind`; `DeviceKey` из `getType()`, `getAddress()`, `getProductName()`
    - `AndroidAudioRouteSource`: `getDevices(GET_DEVICES_OUTPUTS)`, `AudioDeviceCallback` и фактический маршрут `getAudioDevicesForAttributes(AudioAttributes(USAGE_ASSISTANT, CONTENT_TYPE_SPEECH))` перед каждой Подсказкой и при каждом изменении устройств
    - `StateFlow<RouteState>` через `AudioOutputClassifier` и `AudioDeviceAnswers.answers`; переход `Private → NotPrivate`, `onAudioDevicesRemoved` и `ACTION_AUDIO_BECOMING_NOISY` вызывают `onPrivateRouteLost()`
    - Новое устройство с `NEEDS_ANSWER` передаётся колбэку вопроса «Это наушники или очки?» один раз за подключение; класс Bluetooth не читается, `BLUETOOTH_CONNECT` не нужен; определение звонка через `addOnModeChangedListener` сохраняется
    - Обновить `AudioRouteMonitorTest` с фейковым источником устройств
    - _Requirements: 5.8, 8.3, 8.4_

  - [x] 22.6 Заменить `AndroidFallbackNotifier` на `AndroidSilentPromptNotifier`, `PromptChannels` и `LockStateMonitor`
    - `PromptChannels.ensure(context)`: каналы `prompts` (звук `res/raw/prompt_chime.ogg` около 0,5 с, `USAGE_NOTIFICATION`, вибрация `[0, 300]` мс) и `prompts_quiet` (без звука, вибрация `[0, 300]` мс), оба `IMPORTANCE_HIGH`; `PROMPT_VIBRATION_MS = 300`; добавить файл `prompt_chime.ogg` короче 2 с
    - `LockStateMonitor`: `locked = isKeyguardLocked() || !isInteractive()`, динамические приёмники `ACTION_SCREEN_OFF`, `ACTION_SCREEN_ON`, `ACTION_USER_PRESENT`
    - `AndroidSilentPromptNotifier` реализует `SilentPromptNotifier`: `getRingerMode()`, `getCurrentInterruptionFilter()` и `locked` → `DeviceAlertState` → `SilentPromptPolicy.spec`; `CATEGORY_REMINDER`, `VISIBILITY_PRIVATE` с нейтральной публичной версией, свой id и `setGroup("prompts")`; эффекты `PromptNotificationTracker` при блокировке и разблокировке перепубликуются по `getActiveNotifications()` с `setOnlyAlertOnce(true)` не позднее 1 с; `false`, если уведомления запрещены или канал отключён; без `setBypassDnd` и без разрешения `VIBRATE`
    - Нейтральный заголовок «Подсказка от Спутника» на uk, ru, en
    - Удалить `AndroidFallbackNotifier` и его фейк в тестах
    - _Requirements: 8.9, 8.10, 8.11, 8.13, 8.14, 10.13_

  - [ ]* 22.7 Написать Robolectric тесты тихого уведомления и маршрута
    - Выбор канала по режиму звука и «Не беспокоить», нейтральное уведомление при блокировке и полный текст после `ACTION_USER_PRESENT` без повторного сигнала, отказ публикации при запрещённых уведомлениях, `RouteLost` при `ACTION_AUDIO_BECOMING_NOISY` во время речи `PRIVATE_ONLY`
    - _Requirements: 8.4, 8.9, 8.10, 8.11, 8.13, 8.14_

- [x] 23. Датчики `:sensors`
  - [x] 23.1 Реализовать `FaceAnonymizer` и `AnonymizedFrame`
    - ML Kit Face Detection (бандлированная модель, `PERFORMANCE_MODE_FAST`, без landmarks и classification), `Pixelator`, тайм-аут 500 мс, `internal` конструктор кадра, освобождение памяти
    - _Requirements: 6.1, 6.2, 6.3, 6.5, 6.6, 6.10_

  - [x] 23.2 Реализовать `CameraController`, `BatteryMonitor` и `ImageLabelSignSource`
    - CameraX `ImageAnalysis` с `STRATEGY_KEEP_ONLY_LATEST` и `FrameThrottle`; повтор подключения каждые 60 с; режим экономии по `BatteryEconomy`; ML Kit Image Labeling → `ImageLabelMapper`
    - _Requirements: 5.1, 5.4, 5.6, 6.2, 6.7_

  - [x] 23.3 Реализовать `SensorService`, `SensorIndicator` и `ServiceActions`
    - `startForeground(camera|microphone)` до захвата; исполнение эффектов `SessionStateMachine`; индикатор с «Пауза»/«Продолжить»/«Стоп» и статусами; `deleteIntent` и `onDestroy` завершают сессию за 1 с
    - Связка датчиков с `SignWindow` и `RiskAgent`, очистка памяти при остановке
    - Таймер Вечернего_напоминания по `ReminderController.nextPlanned` во время Активной_сессии
    - _Requirements: 3.1, 3.2, 3.4, 3.5, 3.6, 4.1, 4.2, 4.3, 4.4, 4.5, 4.6, 4.7, 4.9, 4.10, 5.3, 5.5, 6.11, 12.25_

  - [ ]* 23.4 Написать instrumented тесты анонимизации
    - После пикселизации ML Kit не находит лиц; отбрасывание кадра при сбое; после остановки в `filesDir` и `cacheDir` нет изображений и аудио
    - _Requirements: 6.3, 6.4, 6.6_

  - [ ]* 23.5 Написать instrumented тесты `SensorService`
    - Индикатор ≤ 1 с до захвата, «Пауза» и «Стоп» ≤ 1 с, смахивание завершает сессию, однократный показ напоминания таймером сервиса
    - _Requirements: 4.2, 4.5, 4.6, 4.10, 12.25_

  - [x] 23.6 Подключить приватный вывод Подсказок в `SensorService`
    - `SensorServiceDependencies` получает операции приватного вывода без зависимости `:sensors` от `:speech`: создание каналов Подсказок в `onCreate` (`PromptChannels.ensure`), запуск и остановка `PrivateAudioRoute` и `LockStateMonitor` на время Активной_сессии; `LockStateMonitor` работает, пока есть активные уведомления Подсказок
    - `RiskInput` строится из `RiskAgent` с `PrivatePromptOutput`; Подсказки не идут в `VoiceOutput` напрямую
    - Обновить существующие тесты `:sensors` под новые зависимости
    - _Requirements: 8.1, 8.3, 8.4, 8.9, 8.11, 8.14_

- [x] 25. Клиент OpenAI `:llm`
  - [x] 25.1 Реализовать `OpenAiDto`, `JsonSchemas` и `OpenAiTransport`
    - `POST /v1/chat/completions`, базовый URL параметром конструктора (по умолчанию `https://api.openai.com`, в тестах — MockWebServer), `store: false`, `temperature: 0.3`, `response_format` `json_schema` со `strict: true`
    - _Requirements: 16.1, 16.10_

  - [x] 25.2 Реализовать `OpenAiLlmClient` и `LlmClientSelector`
    - Проверка ключа, согласия и сети до запроса; `withTimeout` 3 с / 10 с и `callTimeout`; 401 → `KEY_INVALID` с одним сообщением; без повторов; ошибка разбора → `BAD_FORMAT`
    - Выбор `OpenAiLlmClient` или `DisabledLlmClient`; изменение согласия действует для запросов позже 1 с
    - _Requirements: 1.13, 16.4, 16.6, 16.9, 16.11_

  - [ ]* 25.3 Написать property-тест запросов без ключа, согласия или сети
    - **Property 52: Нет запросов без ключа, согласия или сети**
    - **Validates: Requirements 16.4**

  - [ ]* 25.4 Написать property-тест ошибок без повтора
    - **Property 53: Ошибки ведут в Базовый_режим без повтора**
    - **Validates: Requirements 16.6**

  - [ ]* 25.5 Написать тесты с MockWebServer
    - Путь запроса, заголовок авторизации, модель из настроек, `store: false`, `json_schema`, 401 → `KEY_INVALID`, четыре задачи с корректными ответами
    - _Requirements: 16.1, 16.9, 16.10_

- [x] 26. Интерфейс `:ui`
  - [x] 26.1 Создать тему, навигационный граф и экраны выбора языка и согласия
    - Маршруты всех экранов с заглушками; `LanguageScreen` до согласия; `ConsentScreen` с шестью разделами, снятой отметкой и неактивной кнопкой; текст «ИИ-агент не юрист»
    - _Requirements: 1.1, 1.2, 1.3, 1.5, 1.6, 1.7, 1.10, 19.2, 19.3, 22.4_

  - [x] 26.2 Реализовать `PermissionRationaleScreen` и `HomeScreen`
    - Пояснения перед запросами, режимы с одним датчиком, переход в настройки Android; кнопка «Начать»; План_на_завтра с «не подходит» и «выполнено», Кнопка_звонка, «Рекомендаций на сегодня нет»; уведомление о прерванной сессии
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.6, 2.7, 3.1, 3.8, 5.5, 13.5, 13.6, 13.7, 13.9_

  - [x] 26.3 Реализовать `SessionScreen`
    - «Пауза», пауза на 15/30/60 минут, «Продолжить», «Стоп», статусы датчиков и сообщения о недоступных функциях
    - _Requirements: 2.8, 3.2, 3.4, 3.5, 3.6, 3.10, 7.4, 7.5_

  - [x] 26.4 Реализовать `EveningScreen` и ViewModel
    - Голосовой и текстовый режим, кнопки оценки, «Пропустить вопрос», «Завершить диалог», отметка «базовый режим», этап 6 с «Сохранить с подписью» и «Без подписи», повтор сохранения
    - _Requirements: 12.2, 12.3, 12.12, 12.14, 12.15, 12.16, 12.17, 13.10, 21.1, 21.4, 21.5_

  - [x] 26.5 Реализовать `HelpScreen`
    - Кнопки звонка по `EscalationPolicy`, «Мне лучше», сообщение «Куратор не уведомлён», фразы поддержки
    - _Requirements: 18.4, 18.6, 18.8, 18.11_

  - [x] 26.6 Реализовать `RecordsScreen` и `RecordDetailScreen`
    - Список от новых к старым или сообщение «записей нет», удаление с подтверждением, выбор и экспорт, результат проверки подписи
    - _Requirements: 15.4, 15.5, 15.7, 21.6_

  - [x] 26.7 Реализовать `SettingsScreen` и `ExactAlarmRationaleScreen`
    - Язык, форма обращения, голос, текстовый режим, срок хранения, защита входа, API_ключ в маске, модель, статус «базовый режим», согласия (переключатель куратора неактивен при `available = false`), контакты, предупреждения о номерах помощи, время напоминания с пояснением о перезагрузке, предупреждение о неточном будильнике, отзыв согласия с выбором удаления, «Удалить все данные»
    - _Requirements: 1.8, 1.9, 1.11, 1.12, 1.13, 8.5, 8.6, 11.4, 12.23, 12.24, 15.6, 16.3, 16.4, 16.9, 18.12, 18.13, 19.4_

  - [x] 26.8 Реализовать `AboutScreen`
    - Число Сценариев «черновик» и «проверено», предупреждение о черновике, «ИИ-агент не юрист»
    - _Requirements: 22.3, 22.4_

  - [ ]* 26.9 Написать Compose UI тесты
    - Согласие на трёх языках со снятой отметкой, выбор языка до согласия, «О приложении», «Рекомендаций на сегодня нет», экран пояснения точного будильника открывает `ACTION_REQUEST_SCHEDULE_EXACT_ALARM`
    - _Requirements: 1.1, 1.2, 12.23, 13.9, 19.2, 22.3, 22.4_

  - [x] 26.10 Показать фразу поддержки и предложение связаться текстом в `HelpScreen`
    - `HelpController` реализует `showSupportPhrase(text)` и `showOrangeOffer(buttons, offerText)`; состояние экрана хранит последнюю фразу поддержки и текст предложения
    - `HelpScreen` показывает последнюю фразу поддержки текстом без звука, когда она не произнесена в Приватный_аудиовывод; на оранжевом Уровне — текст предложения рядом с Кнопкой_звонка «Куратор»
    - Обновить `HelpViewModelTest`
    - _Requirements: 18.3, 18.8, 18.14_

  - [x] 26.11 Добавить в `SettingsScreen` раздел «Аудиоустройства»
    - Список устройств из `AudioDeviceAnswers` (имя для показа и ответ), переключатель «Наушники или очки / Колонка или другое», кнопка «Забыть устройство»; адрес устройства не показывается
    - Диалог «„{имя устройства}“: это наушники или очки?» с кнопками «Да, наушники или очки» и «Нет, колонка или другое», когда приложение на переднем плане
    - Тексты на uk, ru, en
    - _Requirements: 8.3_

  - [ ]* 26.12 Написать Compose UI тесты экрана помощи и раздела «Аудиоустройства»
    - Фраза поддержки текстом на экране помощи, текст предложения с кнопкой «Куратор», смена ответа и «Забыть устройство» в настройках
    - _Requirements: 8.3, 18.3, 18.14_

  - [x] 26.13 Убрать переключатель защиты входа из настроек
    - В `:ui` удалить переключатель «Защита входа» из `SettingsScreen`, соответствующие состояние и обработчик из `SettingsViewModel` и использование поля защиты входа из `SettingsValues`
    - В `:data` удалить настройку защиты входа из `SettingsRepository`, если она больше нигде не используется; иначе оставить безвредной (значение не читается и ни на что не влияет)
    - Обновить тесты `SettingsViewModel` и `SettingsRepository`, если они проверяют защиту входа
    - _Requirements: 15.3, 15.10_

- [x] 27. Сборка приложения `:app`
  - [x] 27.1 Реализовать манифест, `CompanionApplication`, `MainActivity` и Hilt-модули
    - Разрешения ровно из 2.5, `SensorService` с `camera|microphone`, `allowBackup=false`, `data_extraction_rules.xml` и `backup_rules.xml`
    - `CoreModule`, `DataModule`, `LlmModule`, `SensorsModule`; `LlmClientSelector` по умолчанию даёт `DisabledLlmClient`; `closeOpenRecordsAfterCrash` и `RetentionWorker` при запуске
    - Приватный вывод: `PromptOutput` → `PrivatePromptOutput`, `SilentPromptNotifier` → `AndroidSilentPromptNotifier`, `AudioDeviceAnswers` → `DataStoreAudioDeviceAnswers`; `AudioDeviceQuestionNotifier` (уведомление «Это наушники или очки?» с двумя кнопками) и `AudioDeviceAnswerReceiver` в манифесте с `exported="false"`, только явные `PendingIntent` приложения
    - _Requirements: 2.5, 5.5, 6.8, 8.3, 8.9, 9.10, 14.10, 15.2, 15.8, 16.4_

  - [x] 27.2 Реализовать эскалацию на Android
    - `AndroidCallLauncher` (`ACTION_DIAL`), `HelpNotifier` (канал `IMPORTANCE_HIGH`, кнопки звонка, `HelpScreen` на переднем плане), `NoOpCuratorNotifier`, `EscalationModule`
    - `HelpNotifier` показывает `offerText` оранжевого Уровня текстом в уведомлении с Кнопкой_звонка «Куратор»; фразы поддержки уведомлениями не публикуются; `EscalationManager` получает `route` от `PrivateAudioRoute`
    - _Requirements: 18.3, 18.4, 18.5, 18.6, 18.14_

  - [x] 27.3 Реализовать Вечернее_напоминание на Android
    - `EveningReminderScheduler` (точный или неточный будильник), `ReminderReceiver` (`goAsync`, системные события → `replan()`), `ReminderNotifier` (`PendingIntent.getActivity` для «Начать»), `AndroidReminderEffects`; `replan()` в `CompanionApplication.onCreate`
    - _Requirements: 12.1, 12.19, 12.20, 12.21, 12.22, 12.24, 12.25_

  - [x] 27.4 Реализовать экран недоступного ключа
    - `KeyUnavailableScreen`: при `KEY_UNAVAILABLE` из `EncryptedSessionStore` `MainActivity` вместо списка записей показывает экран «Сохранённые записи нельзя прочитать» с кнопкой «Удалить все данные» (диалог подтверждения 15.6); до подтверждения записи не удаляются
    - Тексты на uk, ru, en
    - Защита входа (`BiometricPrompt`, блокировка после 30 с в фоне) в эту версию не входит (ОД7 дизайна)
    - _Requirements: 15.6, 15.11_

  - [x] 27.5 Реализовать задачу `copyContentAssets`
    - Копирование `scenarios/`, `lang/`, `config/` в assets APK; `ScenarioLibraryLoader` и загрузка языков читают assets
    - _Requirements: 9.2, 9.4, 9.10, 19.6_

  - [ ]* 27.6 Написать Robolectric тесты напоминания
    - `ShadowAlarmManager`: точный будильник при разрешении, неточный и предупреждение без него; `TIMEZONE_CHANGED` и `TIME_SET` вызывают `replan()`; третий показ без «Отложить»
    - _Requirements: 12.1, 12.20, 12.24_

  - [ ]* 27.7 Написать smoke-тесты сборки
    - Объединённый манифест содержит ровно разрешения 2.5; правила резервного копирования; APK и `BuildConfig` без строк `sk-`; `:core`, `:sensors`, `:speech`, `:data`, `:ui` не зависят от OkHttp; наличие steering-файла и раздела README
    - _Requirements: 2.5, 6.8, 15.2, 16.2, 22.1, 22.2_

- [ ] 29. Готовность к демо
  - [x] 29.1 Добавить отладочную панель демо
    - Только в debug-сборке: кнопки, которые передают в `SignWindow` заданные наборы Признаков (например S02, S04, S11, S14), чтобы показать подсказки и эскалацию без реальной ситуации; в release-сборке панели нет
    - _Requirements: 10.1, 10.2, 10.3, 18.4_

  - [ ] 29.2 Написать сквозной instrumented тест Базового_режима без сети
    - Без API_ключа и с выключенной сетью: Признаки S02 → Статическая_подсказка через фейковый `VoiceOutput`; S11 → `HelpScreen` и кнопки; вечерний диалог проходит 6 этапов, План_на_завтра из `BasePlanBuilder`, запись сохранена и подписана; `LlmClient` не делает сетевых вызовов
    - Запускать на реальном устройстве по USB (Redmi 9 Пользователя, Android 11) или на любом устройстве Android 11–14; эмулятор по желанию
    - _Requirements: 6.7, 10.3, 12.17, 13.2, 16.4, 21.2, 23.6_

  - [ ] 29.3 Написать сквозной instrumented тест с ключом через MockWebServer
    - Hilt-модуль теста подменяет базовый URL `OpenAiTransport`; тестовый ключ и Согласие_на_OpenAI включены: дневная подсказка из LLM проходит фильтр; ответ с запрещённым выражением заменяется Статической_подсказкой; 401 переводит в Базовый_режим с одним сообщением
    - Запускать на реальном устройстве по USB (Redmi 9 Пользователя, Android 11) или на любом устройстве Android 11–14; эмулятор по желанию
    - _Requirements: 16.4, 16.6, 16.7, 16.9, 17.6, 23.5_

  - [x] 29.4 Добавить логотип в иконку приложения и в интерфейс
    - Написать `tools/make_logo_assets.py` (Pillow): пиксели из `лого ,фото и видео/LOGO.jfif` копируются в новое изображение без `info`, сохранение в PNG без `exif`, `icc_profile`, `dpi`, `pnginfo` (раздел «Логотип и реквизиты» дизайна)
    - Сгенерировать в `:app` `mipmap-{mdpi..xxxhdpi}/ic_launcher_foreground.png` (108 dp, логотип вписан в круг 66 dp), `ic_launcher.png`, `ic_launcher_round.png` (48 dp), `mipmap-anydpi-v26/ic_launcher.xml` и `ic_launcher_round.xml` с `adaptive-icon`, цвет `ic_launcher_background` по краю логотипа; в манифесте `android:icon` и `android:roundIcon`
    - Сгенерировать `:ui` `drawable-nodpi/companion_logo.png` (512×512); composable `CompanionLogo` вверху `LanguageScreen` и `AboutScreen`, строка `logo_description` на uk, ru, en
    - Добавить `лого ,фото и видео/` в `.gitignore`; исходную папку не коммитить
    - `LogoAssetsTest` (JVM в `:app`): в PNG-ресурсах логотипа только блоки `IHDR`, `PLTE`, `tRNS`, `IDAT`, `IEND`, файлов JPEG/JFIF среди ресурсов логотипа нет
    - _Requirements: 24.1, 24.2, 24.3, 24.4, 24.5_

  - [x] 29.5 Добавить реквизиты и сведения о разработке в «О приложении»
    - В `:ui` `values/strings.xml` неизменяемые строки `developer_org`, `developer_trademark`, `developer_edrpou`, `developer_duns`, `developer_email` с `translatable="false"`; в `values`, `values-ru`, `values-uk` — `about_developer_text`, `about_edrpou`, `about_duns`, `about_contact`, `about_privacy_button` с текстами из таблицы дизайна
    - `AboutScreen`: блок «Разработка» после логотипа и названия приложения, текст в `SelectionContainer`, затем кнопка «Политика конфиденциальности» (колбэк `onOpenPrivacy`, маршрут подключается в 29.6), затем существующие разделы 22.3, 22.4
    - Тексты не упоминают Web3, токены, блокчейн и обмен токенов
    - `BrandingStringsTest` (Robolectric в `:ui`): строки есть на трёх языках; русский текст совпадает с 24.6 посимвольно; в uk и en названия, номера и адрес не изменены; в строках `about_*`, `developer_*`, `consent_*`, `privacy_*` нет `web3`, `blockchain`, `блокчейн`, `токен`, `token`, `nft`
    - _Requirements: 24.6, 24.7, 24.8, 24.9, 24.10_

  - [x] 29.6 Добавить политику конфиденциальности
    - `:ui` `values/privacy_policy.xml`, `values-ru/privacy_policy.xml`, `values-uk/privacy_policy.xml`: заголовок, `privacy_version_line` и 10 разделов по Требованиям 25.5–25.14 и списку «Содержание текста» дизайна (в том числе `store: false`, экспорт, звонки через «Телефон», метрики Google ML Kit, отсутствие сервера разработчика и автоматического уведомления Куратора в этой версии); апостроф в украинском тексте экранировать или писать `ʼ`
    - `PrivacyPolicy` (`VERSION = "1.0"`, `DATE` — ISO-дата редакции, `enum Section`), `PrivacyPolicyScreen` (`LazyColumn`, заголовки разделов с `heading()`, без сети и `WebView`), маршрут `Routes.PRIVACY = "privacy"`, доступный до согласия
    - Ссылки: кнопка и строка `consent_policy_line` с версией и датой на `ConsentScreen`, кнопка `about_privacy_button` на `AboutScreen` (из 29.5), пункт `settings_privacy` в `SettingsScreen`; возврат через `popBackStack()` без пересоздания `ConsentViewModel`
    - `ConsentText.VERSION = "consent-v2+policy-" + PrivacyPolicy.VERSION`; новая Версия_политики снова показывает экран согласия через существующий `ConsentPolicy.isValid`
    - `PrivacyPolicyContentTest` (Robolectric): все разделы на трёх языках непустые, есть `46286915`, `admin@digitaltrust.living`, версия и разбираемая дата, `ConsentText.VERSION` содержит Версию_политики; Compose UI тест: переходы с экрана согласия, «О приложении» и настроек без сети, отметка согласия сохраняется после возврата
    - _Requirements: 25.1, 25.2, 25.3, 25.4, 25.5, 25.6, 25.7, 25.8, 25.9, 25.10, 25.11, 25.12, 25.13, 25.14, 25.15, 25.16, 25.17, 25.18, 25.19, 24.8_

- [ ] 31. Поддержка Android 11–12
  - [ ] 31.1 Понизить minSdk до 30 и добавить проверки версий API
    - `CompanionBuild.MIN_SDK = 30` в `build-logic`; `targetSdk` и `compileSdk` не меняются
    - Исправить каждую ошибку lint `NewApi` во всех модулях проверками версии `Build.VERSION.SDK_INT` или AndroidX-совместимостью: `ContextCompat.registerReceiver(..., ContextCompat.RECEIVER_NOT_EXPORTED)` в `LockStateMonitor` и `AndroidAudioRouteSource`; запрос разрешения на уведомления только на API 33+ (`AndroidPermissionStatus` уже это делает — проверить); точный будильник только с `canScheduleExactAlarms()` на API 31+, а на API 30 всегда `setExactAndAllowWhileIdle` без проверки и без экрана пояснения (`EveningReminderScheduler`, `ReminderAlarms`); слушатель аудиорежима `addOnModeChangedListener` на API 31+, а на API 30 — опрос `AudioManager.getMode()` раз в секунду во время Активной_сессии (`AndroidAudioRouteSource`)
    - `ManifestRulesTest` и `StartDestinationTest` остаются зелёными; `lint` с `NewApi` проходит при minSdk 30
    - Цель: отладочный APK устанавливается и запускается на Android 11
    - _Requirements: 2.1, 2.5, 2.6, 5.8, 12.23, 12.24, 12.26, Д14_

  - [ ] 31.2 Резервная проверка приватного маршрута на API 30–32
    - Чистая функция `AudioOutputClassifier.routeFromConnected(connectedOutputs, answers)` в `:core`: `Private`, если есть хотя бы один приватный выход и ни один другой внешний выход (кроме встроенного динамика и слухового динамика телефона) не `NOT_PRIVATE` и не `NEEDS_ANSWER`; встроенный динамик и слуховой динамик телефона никогда не делают маршрут приватным
    - `PrivateAudioRoute`/`AudioRouteMonitor` использует `routeFromConnected` ниже API 33, а `route` (фактический маршрут) — на API 33+
    - Unit-тесты `routeFromConnected`: пустой список, только динамик, наушники + колонка, наушники + неизвестное устройство, смешанные маршруты
    - _Requirements: 8.3, 8.4_

  - [ ] 31.3 Распознавание речи на Android 11–12 и предупреждение в согласии
    - `OnDeviceSpeechEngine` выбирает распознаватель по версии: API 33+ и API 31–32 при `SpeechRecognizer.isOnDeviceRecognitionAvailable` — `createOnDeviceSpeechRecognizer`; иначе (всегда на API 30) `createSpeechRecognizer` с `EXTRA_PREFER_OFFLINE`
    - `LanguageSupportChecker` вызывает `checkRecognitionSupport` только на API 33+; на API 30–32 возвращает `SUPPORTED`, ошибки обрабатываются перезапуском 7.3/7.5
    - `SpeechDisclosure.requiresCloudDisclosure(sdkInt) = sdkInt < 33` в `:core`; `ConsentScreen` показывает дополнительное предложение-раскрытие на API 30–32 (строки `consent_cloud_speech_disclosure` на uk, ru, en)
    - `ConsentText.VERSION = "consent-v3+policy-" + PrivacyPolicy.VERSION`; `PrivacyPolicy.VERSION = "1.1"`; тексты `privacy_policy.xml` на uk, ru, en дополнены разделом «когда данные покидают устройство» про облачное распознавание на Android 11–12 (25.9)
    - Обновить `PrivacyPolicyContentTest` (версия 1.1, `ConsentText.VERSION`) и тесты согласия (`StartDestinationTest`, тест экрана согласия: предложение-раскрытие видно только на API 30–32)
    - _Requirements: 1.14, 7.8, 7.9, 7.10, 25.7, 25.9, 25.17, 25.18, Д14_

- [ ] 30. Общая проверка — все тесты всех модулей
  - Заменяет отдельные промежуточные проверки (бывшие задачи 5, 12, 19, 21, 24 и 28)
  - Запустить unit-тесты всех модулей и сборку одной командой: `./gradlew :core:test testDebugUnitTest :app:assembleDebug` (`testDebugUnitTest` выполняется в каждом Android-модуле: `:data`, `:sensors`, `:speech`, `:llm`, `:ui`, `:app`); все тесты проходят, APK собирается
  - Ручная проверка на реальном устройстве Android 11 (Redmi 9 Пользователя) и, если доступно, на устройстве Android 13+ по короткому списку: (1) первый запуск и выбор языка; (2) согласие со снятой отметкой и неактивной кнопкой; (3) запуск сессии и Индикатор_датчиков; (4) дневная Подсказка через отладочную панель демо; (5) экран помощи красного Уровня с Кнопками_звонка; (6) вечерний диалог из 6 этапов; (7) список записей и открытие записи; (8) настройки без переключателя защиты входа; (9) «Удалить все данные» и возврат к первому запуску; (10) логотип виден как значок приложения в лаунчере, на экране выбора языка и на экране «О приложении»; (11) реквизиты и сведения о разработке на экране «О приложении» на uk, ru и en; (12) политика конфиденциальности открывается в режиме полёта с экрана согласия, из «О приложении» и из настроек, на экране согласия видна её версия; (13) дополнительное предложение-раскрытие об облачном распознавании речи на экране согласия видно только на Android 11–12 и отсутствует на Android 13+
  - Ensure all tests pass, ask the user if questions arise.

## Notes

- Задачи с `*` необязательны и могут быть пропущены для быстрого MVP. Обязательные тесты (`ContentValidationTest`, сквозные тесты 29.2 и 29.3) не помечены.
- Каждая задача ссылается на критерии требований для трассировки, а property-тесты — на номера свойств из дизайна.
- После каждой задачи проект собирается; рекомендуется коммит после каждой подзадачи на случай отключения света.
- Отдельных промежуточных проверок нет: все тесты всех модулей и ручная проверка на эмуляторе выполняются один раз в общей проверке (задача 30). Номера бывших проверок 5, 12, 19, 21, 24 и 28 не переиспользуются.
- Защита входа отпечатком или PIN-кодом не входит в версию для хакатона (Д12 требований, ОД7 дизайна); задача 27.4 покрывает только экран недоступного ключа, а задача 26.13 убирает переключатель защиты входа, добавленный в выполненной задаче 26.7.
- Приложение работает в Базовом_режиме уже после задачи 27. API_ключ нужен только для ручной проверки с живой моделью OpenAI.
- Ручной прогон демо выполняет Пользователь: (1) режим полёта, без ключа — подсказки, красный Уровень, вечерний диалог в Базовом_режиме; (2) с реальным ключом и Согласием_на_OpenAI.
- Тексты Сценариев и Языковых_списков — черновик, требуют проверки психологом и юристом (Требование 22).
- Задачи 29.4–29.6 правят `AboutScreen`, поэтому идут в разных волнах. Сквозные тесты 29.2 и 29.3 перенесены в волну после 29.6: задача 29.6 меняет `ConsentText.VERSION` и экран согласия, через который проходят сквозные тесты. Текст политики конфиденциальности — черновик и до публичного выпуска требует проверки юристом (Д13 требований).
- Задачи 9.6–9.7, 10.6–10.14, 11.11–11.12, 14.14, 20.9–20.10, 22.4–22.7, 23.6 и 26.10–26.12 переделывают уже выполненные компоненты под новое Требование 8: Подсказки звучат только в Приватный_аудиовывод, иначе приходят Тихим_уведомлением_подсказки (конфликты 8, 9, 10 дизайна). Выполненные задачи не сбрасываются; переделка идёт до сборки `:app` (задача 27).
- Группа 31 понижает minSdk до 30 (Android 11) по решению Пользователя (Д14): APK должен ставиться и работать на Android 11–14. 31.1 → 31.2 → 31.3 выполняются последовательно после 29.6 и до сквозных тестов 29.2, 29.3 и общей проверки 30, потому что 31.3 снова меняет версию текста согласия и экран согласия, через которые проходят сквозные тесты, а 31.1 понижает minSdk, нужный для запуска на Android 11.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2", "2.1", "2.2", "2.3", "2.4"] },
    { "id": 2, "tasks": ["2.5", "3.1"] },
    { "id": 3, "tasks": ["3.2", "3.4"] },
    { "id": 4, "tasks": ["3.3", "4.1", "6.1", "6.6", "7.1", "9.1"] },
    { "id": 5, "tasks": ["4.2", "6.2", "7.2", "9.3"] },
    { "id": 6, "tasks": ["4.3", "4.4", "4.5", "4.6", "6.3", "6.4", "6.5", "6.7", "7.3", "7.4", "7.5", "7.6", "7.8", "8.1", "9.2", "9.4", "9.5", "10.1"] },
    { "id": 7, "tasks": ["7.7", "8.2", "8.3", "10.2", "10.3", "10.4", "10.5", "11.1"] },
    { "id": 8, "tasks": ["11.2", "13.1", "13.2", "14.1", "14.4", "14.8", "15.1", "17.1", "18.1"] },
    { "id": 9, "tasks": ["11.3", "11.4", "11.5", "11.6", "11.7", "11.8", "11.9", "11.10", "13.3", "13.4", "13.5", "13.6", "13.7", "14.2", "14.3", "14.5", "14.6", "14.7", "14.9", "14.10", "14.11", "14.12", "14.13", "15.2", "15.3", "15.4", "15.5", "15.6", "17.2", "18.2", "18.3", "18.4", "18.5"] },
    { "id": 10, "tasks": ["15.7", "15.8", "15.9", "16.1", "18.6", "18.7"] },
    { "id": 11, "tasks": ["16.2", "16.3", "16.4", "16.5", "16.6"] },
    { "id": 12, "tasks": ["16.7", "16.8", "16.9", "16.10", "16.11", "16.12", "16.13", "16.14"] },
    { "id": 13, "tasks": ["20.1", "20.4", "22.1", "22.2", "23.1", "25.1", "26.1"] },
    { "id": 14, "tasks": ["20.2", "20.5", "20.6", "22.3", "23.2", "25.2", "26.2", "26.3", "26.4", "26.5", "26.6", "26.7", "26.8"] },
    { "id": 15, "tasks": ["20.3", "20.7", "23.3", "23.4", "25.3", "25.4", "25.5", "26.9"] },
    { "id": 16, "tasks": ["10.6", "10.10"] },
    { "id": 17, "tasks": ["10.7", "10.8", "10.11", "10.12", "20.9"] },
    { "id": 18, "tasks": ["9.6", "10.9", "10.13", "14.14", "20.10", "22.4"] },
    { "id": 19, "tasks": ["9.7", "10.14", "11.11", "22.5", "26.10", "26.11"] },
    { "id": 20, "tasks": ["11.12", "22.6", "26.12"] },
    { "id": 21, "tasks": ["22.7", "23.6", "26.13"] },
    { "id": 22, "tasks": ["20.8", "23.5", "27.1"] },
    { "id": 23, "tasks": ["27.2", "27.3", "27.5"] },
    { "id": 24, "tasks": ["27.4", "27.6", "27.7"] },
    { "id": 25, "tasks": ["29.1"] },
    { "id": 26, "tasks": ["29.4"] },
    { "id": 27, "tasks": ["29.5"] },
    { "id": 28, "tasks": ["29.6"] },
    { "id": 29, "tasks": ["31.1"] },
    { "id": 30, "tasks": ["31.2"] },
    { "id": 31, "tasks": ["31.3"] },
    { "id": 32, "tasks": ["29.2", "29.3"] }
  ]
}
```
