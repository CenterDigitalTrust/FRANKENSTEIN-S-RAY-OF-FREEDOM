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

Генераторы Kotest лежат в `core/src/testFixtures`. Базовые генераторы находятся в `Generators.kt`, генераторы отдельных областей — в отдельных файлах `gen/<Область>Arbs.kt`, чтобы параллельные задачи не правили один файл. Каждый property-тест помечается комментарием `// Feature: companion-app, Property N: ...` и выполняет не меньше 100 итераций (500 для свойств 17, 22, 40, 61, 67).

## Tasks

- [ ] 1. Скелет проекта и документация
  - [x] 1.1 Создать многомодульный Gradle-проект
    - `settings.gradle.kts`, корневой `build.gradle.kts`, `gradle.properties`, Gradle wrapper
    - `gradle/libs.versions.toml` по фрагменту из дизайна (зафиксировать актуальные стабильные версии)
    - `build-logic/` с convention-плагинами: `jvm-core` (Kotlin JVM, kotlinx.serialization, Kotest JUnit 5, `java-test-fixtures`), `android-library` (minSdk 33, targetSdk 35), `compose`
    - Модули `:core` (JVM), `:data`, `:sensors`, `:speech`, `:llm`, `:ui`, `:app` с пустыми исходниками и пакетом `app.companion`; Android-модули зависят только от `:core`, `:app` зависит от всех
    - Пустой Kotest-тест в `:core`, чтобы `./gradlew :core:test` проходил
    - _Requirements: 6.8, 19.6_

  - [ ] 1.2 Создать steering-файл и README
    - `.kiro/steering/ethics-and-dialogue.md` с `inclusion: always`, составленный из разделов 0 и 4 Документа_предметной_области
    - `README.md` с разделом «Библиотека сценариев — черновик»: проверка психологом и юристом, знающими практику Украины (УДО, служба пробации); исследования в основном из США, Канады и Европы; как собрать проект в Базовом_режиме без API_ключа
    - _Requirements: 22.1, 22.2_

- [ ] 2. Модель предметной области и контент
  - [ ] 2.1 Реализовать типы модели в `:core`
    - `model/`: `Level`, `Language`, `AddressForm`, `ScenarioId`, `SignId`, `Localized`, `PromptVariants`, `Scenario`, `Sign`, `Elevation`, `ReviewStatus`, `RiskFactor`, `DialogueContext`
    - `time/`: `Clock`, `Timestamp` (секунды эпохи + часовой пояс), `timeOfDay()` в формате ЧЧ:ММ
    - `lang/LanguagePack.kt`: `LanguagePack`, `LanguageLists`, `ForbiddenCategory`, `ActionEntry`, `LegalTopic`, `LegalKind`, интерфейс `LocalizationManager`
    - _Requirements: 9.1, 14.4, 19.1, 11.4_

  - [ ] 2.2 Создать Библиотеку_сценариев S01–S14
    - 14 файлов `scenarios/Sxx-*.json` по разделу 3 Документа_предметной_области и примеру S02 из дизайна; тексты на uk, ru, en, формы «ты» и «вы» для uk и ru, статус `DRAFT`
    - Уровни: S01, S07, S08, S09, S13 — жёлтый; S02, S06, S10 — жёлтый с повышением до оранжевого; S03, S04, S05 — оранжевый; S11, S12 — красный с `escalation = true`; S14 — зелёный
    - Статические_подсказки сократить до 2 предложений и одного действия (ОД3); S11 использует подстановку `{helpline_number}` и имеет вариант без номера
    - S11 содержит Признак `danger_signal`
    - `scenarios/schema/scenario.schema.json`
    - _Requirements: 9.1, 9.2, 9.3, 18.7, 18.12, 18.13_

  - [ ] 2.3 Создать языковые файлы `lang/uk.json`, `lang/ru.json`, `lang/en.json`
    - Все Языковые_списки по структуре `lang/ru.json` из дизайна: маркеры предположения, запрещённые выражения по 5 категориям со словоформами, действия с леммами, опоры, похвала, сигналы опасности, правовые темы, команды отклонения, фразы «почему ты так сказал?», `imperativeStarts`, перенаправления к адвокату, фразы поддержки, стоп-слова
    - Нейтральные_резервные_формулировки для типов PROMPT, QUESTION, ANSWER, RECOMMENDATION в формах «ты» и «вы»; шаблоны Базового_режима для вечернего диалога, включая вопрос «Что для тебя сейчас важно?»
    - _Requirements: 11.1, 11.6, 12.11, 12.17, 17.2, 18.8, 19.1_

  - [ ] 2.4 Создать файлы конфигурации
    - `config/sign-detectors.json` (ключевые фразы на 3 языках, метки ML Kit с порогами, `loud_voices`) для всех Признаков S01–S14
    - `config/help-contacts.json` с `null` по умолчанию, `config/substitutions.json` (`helpline_number`), `config/sources.json` (источники разделов 2 и 8)
    - _Requirements: 9.1, 9.8, 18.12, 18.13_

  - [ ] 2.5 Подготовить test fixtures `:core`
    - `FakeClock`, базовые генераторы в `Generators.kt`: `Arb.language()`, `Arb.level()`, `Arb.addressForm()`, `Arb.timestamps(zone)`, `Arb.scenario()`, `Arb.library()`, `Arb.languagePack()`
    - _Requirements: 9.1, 14.4_

- [ ] 3. Работа с текстом и языками
  - [ ] 3.1 Реализовать `TextNormalizer`, `PhraseMatcher`, `SentenceSplitter`, `PhoneNumberScanner`
    - Токенизация NFC и нижний регистр, апострофы, совпадение по последовательности токенов
    - Предложение оканчивается на «.», «!», «?» или концом текста, многоточие считается одним концом
    - _Requirements: 17.2, 17.3, 23.1_

  - [ ] 3.2 Реализовать загрузку `LanguagePack` из `lang/*.json`, `HeuristicLanguageDetector` и проверку доступности языков
    - Детектор: латиница → en; `і ї є ґ` → uk; `ы э ё ъ` → ru; иначе по стоп-словам; `null`, если язык не определён
    - `LanguageAvailability.availableLanguages()` предлагает только языки с полным набором списков, текстов и полей библиотеки
    - _Requirements: 17.4, 19.1, 19.5, 19.6_

  - [ ]* 3.3 Написать property-тест неполных языков
    - **Property 60: Неполные языки не предлагаются**
    - **Validates: Requirements 19.5**

  - [ ]* 3.4 Написать unit-тесты для нормализации и подсчёта предложений
    - Апострофы, дефисы, совпадение внутри слова («пить» в «пропить»), многоточие, текст без конечной точки
    - _Requirements: 17.2, 23.1_

- [ ] 4. Разбор и печать Библиотеки_сценариев
  - [ ] 4.1 Реализовать `ScenarioDto`, `ScenarioParser`, `ScenarioValidator`, интерфейс `ScenarioLibrary` и простую реализацию в памяти
    - Все проверки 9.1 и 9.5–9.8, ошибки `ScenarioError` с именем файла, id и полем
    - Сортировка файлов по имени, при дубликате id побеждает первый файл
    - Маркеры предположения в Статических_подсказках не проверяются
    - _Requirements: 9.1, 9.5, 9.6, 9.7, 9.8, 9.9, 9.13_

  - [ ] 4.2 Реализовать `ScenarioPrinter`
    - Имя файла `{id}.json`, pretty JSON с фиксированным порядком ключей
    - _Requirements: 9.11_

  - [ ] 4.3 Реализовать загрузчик библиотеки с резервной встроенной копией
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

- [ ] 5. Checkpoint — контент и библиотека
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 6. Признаки, выбор Сценария и ограничения частоты
  - [ ] 6.1 Реализовать пакет `signs/`
    - Загрузка `SignDetectorConfig`, `KeywordSignSource` (возвращает только `SignId`, текст не хранит), `ImageLabelMapper`, `LoudnessAnalyzer`, `DangerSignalDetector`, `SignWindow` (окно 10 с)
    - Сигнал опасности добавляет Признак `danger_signal`
    - _Requirements: 5.2, 6.9, 6.12, 10.1, 18.7_

  - [ ] 6.2 Реализовать `ScenarioMatcher`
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

  - [ ] 6.6 Реализовать `PromptRateLimiter`
    - Повтор 600 с, лимит 6 в скользящем часе, отклонение Пользователем 1800 с при команде в пределах 30 с, учитываются только завершённые произнесения, красный Уровень всегда разрешён
    - _Requirements: 10.5, 10.6, 10.10, 10.12, 10.13, 18.9_

  - [ ]* 6.7 Написать property-тест ограничений частоты
    - **Property 22: Ограничения частоты подсказок**
    - **Validates: Requirements 10.5, 10.6, 10.10, 10.12, 10.13, 18.9**

- [ ] 7. Response_Filter и проверка формата
  - [ ] 7.1 Реализовать `ResponseFilter` и `FallbackTexts`
    - Проверки: запрещённые выражения по категориям, неизвестные номера телефонов, чужой язык (только при уверенном определении), маркеры предположения для текстов LLM
    - `checkWithin(budget = 300 мс)`: тайм-аут даёт `Reject(Timeout)`
    - _Requirements: 11.1, 11.2, 17.1, 17.2, 17.3, 17.4, 17.5, 17.8_

  - [ ] 7.2 Реализовать `FormatChecker`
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

  - [ ] 7.7 Написать `ContentValidationTest` для реального контента
    - Читает `scenarios/`, `lang/`, `config/`: 14 Сценариев S01–S14 с Уровнями из 9.3, каждый в своём файле, разбор без ошибок
    - Все Нейтральные_резервные_формулировки всех языков проходят Response_Filter
    - Все Статические_подсказки проходят формат 23.1; Безопасные_действия начинаются со слова из `imperativeStarts`; нарушения выводятся списком для редактора
    - `BuiltInLibrary` совпадает с `scenarios/`; тестовый язык `xx` из фикстур становится доступным без изменения кода; разбор 500 сгенерированных файлов быстрее 2 с
    - _Requirements: 9.2, 9.3, 9.4, 17.10, 19.6, 23.1_

  - [ ]* 7.8 Написать unit-тест тайм-аута фильтра
    - Медленный `LanguageDetector`: результат `Reject(Timeout)`, непроверенный текст не возвращается
    - _Requirements: 17.5, 17.8_

- [ ] 8. Абстракция языковой модели в `:core`
  - [ ] 8.1 Реализовать пакет `llm/` и типы вечера, нужные запросам
    - `LlmPayload` (только поля разрешённого перечня), `CommunicationRules`, `LlmTask`, `LlmResult`, `BaseModeReason`, DTO ответов, интерфейс `LlmClient`, `PromptTemplates` (4 шаблона и общий блок правил), `LlmRequestBuilder`, `DisabledLlmClient`
    - `evening/Stage.kt` и `evening/Agenda.kt` (`AgendaItem`), которые использует `LlmRequestBuilder`
    - _Requirements: 11.3, 16.1, 16.4, 16.5, 16.8_

  - [ ] 8.2 Реализовать `FakeLlmClient` в test fixtures
    - Программируемые ответы, задержки и ошибки, журнал полученных `LlmPayload`; генератор `Arb.llmBehavior()` в `gen/LlmArbs.kt`
    - _Requirements: 16.6, 23.5_

  - [ ]* 8.3 Написать property-тест разрешённого перечня полей запроса
    - **Property 51: Разрешённый перечень полей запроса**
    - **Validates: Requirements 11.3, 16.5, 16.8**

- [ ] 9. Записи сессий в `:core`
  - [ ] 9.1 Реализовать модели записей, `RecordCodec` и `RecordInvariants`
    - `ActiveSessionRecord`, `EveningRecord`, `TriggerEntry`, `PausePeriod`, `AgendaEntry`, `ReplacementEvent`, `EscalationEvent`, `DialogueTurn`, `SituationEntry`, `TomorrowPlanRecord`, `RecommendationRecord`, `DaySummary`, `DaySummaryRecord`, `CloseReason`, `RecordEvent`
    - Поля только из 14.2 и 14.3; `AppLogger` с методами только для кодов и чисел
    - _Requirements: 14.2, 14.3, 14.4, 14.5, 14.6, 14.7_

  - [ ]* 9.2 Написать property-тест обратимости сериализации записи
    - **Property 44: Обратимость сериализации Записи_сессии**
    - **Validates: Requirements 12.13, 13.4, 14.4, 14.6**

  - [ ] 9.3 Реализовать `SessionStore`, `SessionRecorder` и `InMemorySessionStore`
    - Идемпотентный `upsert`, журнал открытой записи, `closeOpenRecordsAfterCrash`, до 3 повторов с интервалом ≥ 1 с
    - `InMemorySessionStore` с инъекцией сбоев — в test fixtures
    - _Requirements: 5.5, 14.1, 14.8, 14.9, 14.10, 15.12_

  - [ ]* 9.4 Написать property-тест идемпотентного сохранения
    - **Property 46: Идемпотентное сохранение без частичных записей**
    - **Validates: Requirements 14.1, 14.9, 15.12**

  - [ ]* 9.5 Написать property-тест восстановления после аварии
    - **Property 47: Восстановление после аварии**
    - **Validates: Requirements 5.5, 14.10**

- [ ] 10. Escalation_Manager в `:core`
  - [ ] 10.1 Реализовать пакет `escalation/` и интерфейс `VoiceOutput`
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

- [ ] 11. Risk_Agent и дневная подсказка
  - [ ] 11.1 Реализовать интерфейс `SpeechEngine` и `PromptSource`
    - `dayPrompt`: LLM с тайм-аутом 3 с → фильтр, маркеры, формат → иначе Статическая_подсказка → иначе `RejectedFormat`; события замены
    - `staticPrompt`: форма обращения, подстановка `{helpline_number}` или вариант S11 без номера
    - _Requirements: 10.2, 10.4, 11.2, 11.4, 16.6, 16.7, 17.6, 17.7, 18.12, 18.13, 23.6_

  - [ ] 11.2 Реализовать `RiskAgent` и `AgendaCollector`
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

- [ ] 12. Checkpoint — дневной путь в Базовом_режиме
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 13. Согласие и состояние сессии
  - [ ] 13.1 Реализовать `ConsentState` и `ConsentPolicy`
    - Проверка версии текста согласия, независимость запуска сессии от отдельных согласий, неактивная кнопка без отметки
    - _Requirements: 1.3, 1.4, 1.10, 1.11_

  - [ ] 13.2 Реализовать `SessionStateMachine`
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

- [ ] 14. Вспомогательные чистые компоненты
  - [ ] 14.1 Реализовать `PermissionPlanner` и `IndicatorMapper`
    - _Requirements: 2.1, 2.7, 4.3, 4.7_

  - [ ]* 14.2 Написать property-тест индикатора
    - **Property 5: Индикатор отражает фактическое состояние датчиков**
    - **Validates: Requirements 4.3, 4.7**

  - [ ]* 14.3 Написать property-тест плана разрешений
    - **Property 6: План запросов разрешений**
    - **Validates: Requirements 2.1, 2.7**

  - [ ] 14.4 Реализовать `FrameThrottle`, `BatteryEconomy` и `Pixelator`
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

  - [ ] 14.8 Реализовать `RecognizerRetryPolicy`, `RecognitionGate.mutedIntervals`, `VoiceSettings`, `ApiKeyMasker`, `RecordCipher` и `AesGcmCipher`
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

- [ ] 15. История, срок хранения и План_на_завтра
  - [ ] 15.1 Реализовать `PatternAnalyzer`, `HistorySummaryBuilder` и `RetentionPolicy`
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

  - [ ] 15.6 Реализовать пакет `plan/`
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

- [ ] 16. Вечерний диалог
  - [ ] 16.1 Реализовать вспомогательные компоненты вечера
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

  - [ ] 16.6 Реализовать `EveningDialogueMachine`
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

  - [ ] 16.13 Добавить тестовый набор правовых вопросов в `ContentValidationTest`
    - Файлы `lang/test-legal-questions.{uk,ru,en}.txt`; каждый вопрос даёт перенаправление к адвокату без выражений категории «юридические гарантии»
    - _Requirements: 23.4_

  - [ ]* 16.14 Написать unit-тесты вечернего диалога в Базовом_режиме
    - Полный проход; ввод «7» с повтором и кнопками; «Пропустить»; «Завершить» на этапе 3; нераспознанная реплика
    - _Requirements: 12.3, 12.12, 12.15, 12.17_

- [ ] 17. Подпись Итога_дня
  - [ ] 17.1 Реализовать пакет `signing/`
    - `CanonicalJson`, `DaySummaryCanonicalizer`, интерфейс `SummarySigner`, `SignatureVerifier` (SHA-256 + `SHA256withECDSA`, JCA); программный подписчик EC P-256 в test fixtures
    - _Requirements: 21.2, 21.3, 21.5_

  - [ ]* 17.2 Написать property-тест целостности подписи
    - **Property 64: Целостность подписанного Итога_дня**
    - **Validates: Requirements 21.3**

- [ ] 18. Вечернее_напоминание
  - [ ] 18.1 Реализовать `ReminderState`, `ReminderPolicy`, `ReminderLog` и `ReminderLogs`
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

  - [ ] 18.5 Реализовать `ReminderLogStore`, `ReminderController` и `InMemoryReminderLogStore`
    - `Mutex`, `claimShow` перед показом, `nextPlanned` для таймера Sensor_Service, показ из состояния в памяти при сбое хранилища
    - _Requirements: 12.21, 12.22, 12.25_

  - [ ]* 18.6 Написать property-тест однократного показа
    - **Property 68: Каждое напоминание показывается ровно один раз**
    - **Validates: Requirements 12.25**

  - [ ]* 18.7 Написать unit-тесты сценариев напоминания
    - 21:00 → отложить → 22:00 → отложить → 23:00 без кнопки → смахнуто → «пропущен»; без действий до 23:59 → «пропущен»; диалог из приложения в 20:30 → «начат»; 23:30 с отложением на 00:30 → срок 01:30 суток D
    - _Requirements: 12.20, 12.21, 12.22_

- [ ] 19. Checkpoint — модуль `:core` завершён
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 20. Хранилище `:data`
  - [ ] 20.1 Реализовать `KeystoreAesCipher` и `KeystoreEcSigner`
    - AES-256-GCM ключ `companion_records_aes` без аутентификации пользователя; EC P-256 ключ `companion_summary_ec`, неэкспортируемый; ошибки ключа → `KEY_UNAVAILABLE`
    - _Requirements: 15.1, 15.11, 21.2, 21.5_

  - [ ] 20.2 Реализовать Room и `EncryptedSessionStore`
    - `CompanionDatabase`, `RecordEntity`, `RecordDao`, `PlanMarkEntity`, `OpenRecordJournal`; открытые только служебные колонки, содержимое — шифротекст; одна транзакция на сохранение
    - _Requirements: 13.4, 13.6, 13.7, 13.10, 14.1, 14.8, 14.9, 14.10, 15.1, 15.4, 15.5, 15.12_

  - [ ] 20.3 Реализовать `EncryptedReminderLogStore`
    - Таблицы `reminder_logs` и `reminder_claims` (`INSERT OR IGNORE`) в `CompanionDatabase`
    - _Requirements: 12.21, 12.25, 15.6, 15.8_

  - [ ] 20.4 Реализовать `SettingsRepository`, `SecretStore` и `ConsentRepository`
    - DataStore для настроек и согласий с временем; API_ключ и контакты — AES-GCM отдельным ключом Keystore; модель по умолчанию `gpt-4o-mini`
    - _Requirements: 1.5, 1.6, 1.13, 8.6, 11.4, 16.2, 16.3, 16.10, 19.4_

  - [ ] 20.5 Реализовать `RecordExporter`
    - JSON в `cacheDir/export/` через `FileProvider`, `ACTION_SEND` с `createChooser`; хеши, подписи, открытый ключ X.509; без API_ключа
    - _Requirements: 15.7_

  - [ ] 20.6 Реализовать `RetentionWorker` и «Удалить все данные»
    - WorkManager раз в 24 ч и при запуске; удаление записей и журналов напоминаний старше срока; полное удаление данных, ключей и настроек
    - _Requirements: 15.6, 15.8_

  - [ ]* 20.7 Написать property-тест экспорта
    - **Property 50: Экспорт содержит только выбранное**
    - **Validates: Requirements 15.7**

  - [ ]* 20.8 Написать Robolectric и instrumented тесты `:data`
    - Транзакции Room без частичных записей, шифрование и подпись на устройстве, восстановление из `open_events`, `RetentionWorker`
    - _Requirements: 14.9, 14.10, 15.1, 15.8, 21.2_

- [ ] 21. Checkpoint — хранилище
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 22. Речь `:speech`
  - [ ] 22.1 Реализовать `OnDeviceSpeechEngine`, `RecognitionGate` и `LanguageSupportChecker`
    - `createOnDeviceSpeechRecognizer`, `EXTRA_SEGMENTED_SESSION`, перезапуск ≤ 2 с по `RecognizerRetryPolicy`, `ERROR_NO_MATCH` и `ERROR_SPEECH_TIMEOUT` — штатное окончание
    - `cancel()` на время Подсказки и 500 мс после неё; `onRmsChanged` → поток `rms`; проверка `checkRecognitionSupport`
    - _Requirements: 5.2, 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, 8.2_

  - [ ] 22.2 Реализовать `TtsVoiceOutput` и `AudioRouteMonitor`
    - Инициализация до 5 с, громкость и скорость, аудиофокус с продолжением после возврата, `ACTION_AUDIO_BECOMING_NOISY`, определение звонка через `AudioManager`; при ошибке — уведомление с текстом и вибрацией 300 мс
    - _Requirements: 5.7, 5.8, 5.9, 8.1, 8.3, 8.4, 8.5, 8.7, 8.8_

  - [ ]* 22.3 Написать instrumented тесты `:speech`
    - Офлайн-распознавание в режиме полёта, `checkRecognitionSupport`, TTS для трёх языков
    - _Requirements: 6.7, 7.1, 7.4, 8.1_

- [ ] 23. Датчики `:sensors`
  - [ ] 23.1 Реализовать `FaceAnonymizer` и `AnonymizedFrame`
    - ML Kit Face Detection (бандлированная модель, `PERFORMANCE_MODE_FAST`, без landmarks и classification), `Pixelator`, тайм-аут 500 мс, `internal` конструктор кадра, освобождение памяти
    - _Requirements: 6.1, 6.2, 6.3, 6.5, 6.6, 6.10_

  - [ ] 23.2 Реализовать `CameraController`, `BatteryMonitor` и `ImageLabelSignSource`
    - CameraX `ImageAnalysis` с `STRATEGY_KEEP_ONLY_LATEST` и `FrameThrottle`; повтор подключения каждые 60 с; режим экономии по `BatteryEconomy`; ML Kit Image Labeling → `ImageLabelMapper`
    - _Requirements: 5.1, 5.4, 5.6, 6.2, 6.7_

  - [ ] 23.3 Реализовать `SensorService`, `SensorIndicator` и `ServiceActions`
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

- [ ] 24. Checkpoint — речь и датчики
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 25. Клиент OpenAI `:llm`
  - [ ] 25.1 Реализовать `OpenAiDto`, `JsonSchemas` и `OpenAiTransport`
    - `POST /v1/chat/completions`, базовый URL параметром конструктора (по умолчанию `https://api.openai.com`, в тестах — MockWebServer), `store: false`, `temperature: 0.3`, `response_format` `json_schema` со `strict: true`
    - _Requirements: 16.1, 16.10_

  - [ ] 25.2 Реализовать `OpenAiLlmClient` и `LlmClientSelector`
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

- [ ] 26. Интерфейс `:ui`
  - [ ] 26.1 Создать тему, навигационный граф и экраны выбора языка и согласия
    - Маршруты всех экранов с заглушками; `LanguageScreen` до согласия; `ConsentScreen` с шестью разделами, снятой отметкой и неактивной кнопкой; текст «ИИ-агент не юрист»
    - _Requirements: 1.1, 1.2, 1.3, 1.5, 1.6, 1.7, 1.10, 19.2, 19.3, 22.4_

  - [ ] 26.2 Реализовать `PermissionRationaleScreen` и `HomeScreen`
    - Пояснения перед запросами, режимы с одним датчиком, переход в настройки Android; кнопка «Начать»; План_на_завтра с «не подходит» и «выполнено», Кнопка_звонка, «Рекомендаций на сегодня нет»; уведомление о прерванной сессии
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.6, 2.7, 3.1, 3.8, 5.5, 13.5, 13.6, 13.7, 13.9_

  - [ ] 26.3 Реализовать `SessionScreen`
    - «Пауза», пауза на 15/30/60 минут, «Продолжить», «Стоп», статусы датчиков и сообщения о недоступных функциях
    - _Requirements: 2.8, 3.2, 3.4, 3.5, 3.6, 3.10, 7.4, 7.5_

  - [ ] 26.4 Реализовать `EveningScreen` и ViewModel
    - Голосовой и текстовый режим, кнопки оценки, «Пропустить вопрос», «Завершить диалог», отметка «базовый режим», этап 6 с «Сохранить с подписью» и «Без подписи», повтор сохранения
    - _Requirements: 12.2, 12.3, 12.12, 12.14, 12.15, 12.16, 12.17, 13.10, 21.1, 21.4, 21.5_

  - [ ] 26.5 Реализовать `HelpScreen`
    - Кнопки звонка по `EscalationPolicy`, «Мне лучше», сообщение «Куратор не уведомлён», фразы поддержки
    - _Requirements: 18.4, 18.6, 18.8, 18.11_

  - [ ] 26.6 Реализовать `RecordsScreen` и `RecordDetailScreen`
    - Список от новых к старым или сообщение «записей нет», удаление с подтверждением, выбор и экспорт, результат проверки подписи
    - _Requirements: 15.4, 15.5, 15.7, 21.6_

  - [ ] 26.7 Реализовать `SettingsScreen` и `ExactAlarmRationaleScreen`
    - Язык, форма обращения, голос, текстовый режим, срок хранения, защита входа, API_ключ в маске, модель, статус «базовый режим», согласия (переключатель куратора неактивен при `available = false`), контакты, предупреждения о номерах помощи, время напоминания с пояснением о перезагрузке, предупреждение о неточном будильнике, отзыв согласия с выбором удаления, «Удалить все данные»
    - _Requirements: 1.8, 1.9, 1.11, 1.12, 1.13, 8.5, 8.6, 11.4, 12.23, 12.24, 15.6, 16.3, 16.4, 16.9, 18.12, 18.13, 19.4_

  - [ ] 26.8 Реализовать `AboutScreen`
    - Число Сценариев «черновик» и «проверено», предупреждение о черновике, «ИИ-агент не юрист»
    - _Requirements: 22.3, 22.4_

  - [ ]* 26.9 Написать Compose UI тесты
    - Согласие на трёх языках со снятой отметкой, выбор языка до согласия, «О приложении», «Рекомендаций на сегодня нет», экран пояснения точного будильника открывает `ACTION_REQUEST_SCHEDULE_EXACT_ALARM`
    - _Requirements: 1.1, 1.2, 12.23, 13.9, 19.2, 22.3, 22.4_

- [ ] 27. Сборка приложения `:app`
  - [ ] 27.1 Реализовать манифест, `CompanionApplication`, `MainActivity` и Hilt-модули
    - Разрешения ровно из 2.5, `SensorService` с `camera|microphone`, `allowBackup=false`, `data_extraction_rules.xml` и `backup_rules.xml`
    - `CoreModule`, `DataModule`, `LlmModule`, `SensorsModule`; `LlmClientSelector` по умолчанию даёт `DisabledLlmClient`; `closeOpenRecordsAfterCrash` и `RetentionWorker` при запуске
    - _Requirements: 2.5, 5.5, 6.8, 9.10, 14.10, 15.2, 15.8, 16.4_

  - [ ] 27.2 Реализовать эскалацию на Android
    - `AndroidCallLauncher` (`ACTION_DIAL`), `HelpNotifier` (канал `IMPORTANCE_HIGH`, кнопки звонка, `HelpScreen` на переднем плане), `NoOpCuratorNotifier`, `EscalationModule`
    - _Requirements: 18.3, 18.4, 18.5, 18.6_

  - [ ] 27.3 Реализовать Вечернее_напоминание на Android
    - `EveningReminderScheduler` (точный или неточный будильник), `ReminderReceiver` (`goAsync`, системные события → `replan()`), `ReminderNotifier` (`PendingIntent.getActivity` для «Начать»), `AndroidReminderEffects`; `replan()` в `CompanionApplication.onCreate`
    - _Requirements: 12.1, 12.19, 12.20, 12.21, 12.22, 12.24, 12.25_

  - [ ] 27.4 Реализовать защиту входа и экран недоступного ключа
    - `BiometricPrompt` с `BIOMETRIC_STRONG or DEVICE_CREDENTIAL`, блокировка после 30 с в фоне, экран блокировки с повтором; экран «записи нельзя прочитать» с предложением «Удалить все данные»
    - _Requirements: 15.3, 15.10, 15.11_

  - [ ] 27.5 Реализовать задачу `copyContentAssets`
    - Копирование `scenarios/`, `lang/`, `config/` в assets APK; `ScenarioLibraryLoader` и загрузка языков читают assets
    - _Requirements: 9.2, 9.4, 9.10, 19.6_

  - [ ]* 27.6 Написать Robolectric тесты напоминания
    - `ShadowAlarmManager`: точный будильник при разрешении, неточный и предупреждение без него; `TIMEZONE_CHANGED` и `TIME_SET` вызывают `replan()`; третий показ без «Отложить»
    - _Requirements: 12.1, 12.20, 12.24_

  - [ ]* 27.7 Написать smoke-тесты сборки
    - Объединённый манифест содержит ровно разрешения 2.5; правила резервного копирования; APK и `BuildConfig` без строк `sk-`; `:core`, `:sensors`, `:speech`, `:data`, `:ui` не зависят от OkHttp; наличие steering-файла и раздела README
    - _Requirements: 2.5, 6.8, 15.2, 16.2, 22.1, 22.2_

- [ ] 28. Checkpoint — приложение собирается и запускается в Базовом_режиме
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 29. Готовность к демо
  - [ ] 29.1 Добавить отладочную панель демо
    - Только в debug-сборке: кнопки, которые передают в `SignWindow` заданные наборы Признаков (например S02, S04, S11, S14), чтобы показать подсказки и эскалацию без реальной ситуации; в release-сборке панели нет
    - _Requirements: 10.1, 10.2, 10.3, 18.4_

  - [ ] 29.2 Написать сквозной instrumented тест Базового_режима без сети
    - Без API_ключа и с выключенной сетью: Признаки S02 → Статическая_подсказка через фейковый `VoiceOutput`; S11 → `HelpScreen` и кнопки; вечерний диалог проходит 6 этапов, План_на_завтра из `BasePlanBuilder`, запись сохранена и подписана; `LlmClient` не делает сетевых вызовов
    - _Requirements: 6.7, 10.3, 12.17, 13.2, 16.4, 21.2, 23.6_

  - [ ] 29.3 Написать сквозной instrumented тест с ключом через MockWebServer
    - Hilt-модуль теста подменяет базовый URL `OpenAiTransport`; тестовый ключ и Согласие_на_OpenAI включены: дневная подсказка из LLM проходит фильтр; ответ с запрещённым выражением заменяется Статической_подсказкой; 401 переводит в Базовый_режим с одним сообщением
    - _Requirements: 16.4, 16.6, 16.7, 16.9, 17.6, 23.5_

- [ ] 30. Final checkpoint — готовность к демо
  - Ensure all tests pass, ask the user if questions arise.

## Notes

- Задачи с `*` необязательны и могут быть пропущены для быстрого MVP. Обязательные тесты (`ContentValidationTest`, сквозные тесты 29.2 и 29.3) не помечены.
- Каждая задача ссылается на критерии требований для трассировки, а property-тесты — на номера свойств из дизайна.
- После каждой задачи проект собирается; рекомендуется коммит после каждой подзадачи на случай отключения света.
- Приложение работает в Базовом_режиме уже после задачи 28. API_ключ нужен только для ручной проверки с живой моделью OpenAI.
- Ручной прогон демо выполняет Пользователь: (1) режим полёта, без ключа — подсказки, красный Уровень, вечерний диалог в Базовом_режиме; (2) с реальным ключом и Согласием_на_OpenAI.
- Тексты Сценариев и Языковых_списков — черновик, требуют проверки психологом и юристом (Требование 22).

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
    { "id": 16, "tasks": ["20.8", "23.5", "27.1"] },
    { "id": 17, "tasks": ["27.2", "27.3", "27.5"] },
    { "id": 18, "tasks": ["27.4", "27.6", "27.7"] },
    { "id": 19, "tasks": ["29.1"] },
    { "id": 20, "tasks": ["29.2", "29.3"] }
  ]
}
```
