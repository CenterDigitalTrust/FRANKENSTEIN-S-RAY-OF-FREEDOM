# Design Document: Companion («Спутник»)

## Overview

«Спутник» — Android-приложение на Kotlin, которое в фоне сопровождает Пользователя: получает кадры с камеры и звук с микрофона, на устройстве размывает лица, находит Признаки рискованных ситуаций, сопоставляет их со Сценариями S01–S14 и доставляет короткую Подсказку: речью только в Приватный_аудиовывод (наушники, гарнитура, аудиоочки), а без него Тихим_уведомлением_подсказки (короткий звук, вибрация, текст). Вечером приложение ведёт разбор дня из шести этапов и сохраняет подписанный Итог_дня. Языковая модель OpenAI получает только текст из разрешённого перечня (Требование 16.5) и решает четыре задачи: дневная Подсказка, ведение вечернего диалога, разбор описанной ситуации, План_на_завтра.

API-ключ будет предоставлен позже. Поэтому архитектура строится так, что каждый путь, зависящий от OpenAI, имеет рабочую замену в Базовом_режиме, а `LlmClient` — интерфейс с тремя реализациями: `OpenAiLlmClient` (боевая), `DisabledLlmClient` (нет ключа, нет согласия или сети) и `FakeLlmClient` (тесты).

### Цели дизайна

1. **Вся логика решений — в чистом Kotlin.** Разбор библиотеки, выбор Сценария, ограничения частоты, Response_Filter, анализ паттернов, План_на_завтра в Базовом_режиме, конечный автомат вечернего диалога, сериализация записей и каноническая сериализация Итога_дня живут в JVM-модуле `:core` без зависимостей от Android. Это позволяет проверять их property-based тестами Kotest за секунды.
2. **Приватность обеспечивается типами, а не дисциплиной.** Необработанный кадр нельзя передать дальше `FaceAnonymizer`: тип `AnonymizedFrame` создаётся только внутри модуля `:sensors`. Запрос к OpenAI собирается только из DTO `LlmPayload`, в котором физически нет полей для кадров, аудио и расшифровок.
3. **Базовый_режим — полноценный режим, а не заглушка.** Все четыре задачи OpenAI имеют детерминированную замену на устройстве.
4. **Безопасность текста на последнем шаге.** Любой текст перед показом или произнесением проходит `ResponseFilter` и проверку формата. Отказ проверки всегда ведёт к утверждённой замене, а не к непроверенному тексту.

### Ключевые решения и обоснования

| Решение | Выбор | Обоснование |
| --- | --- | --- |
| minSdk | **30** (Android 11), targetSdk 35, compileSdk 35 | Решение Пользователя (Д14): демо снимается на Redmi 9 с Android 11, и комиссия хакатона может поставить тот же APK на любой телефон Android 11–14 (API 30–35). Поэтому minSdk понижен с 33 до 30; targetSdk и compileSdk не меняются. Отличия API 30–32 закрываются проверками версии и AndroidX-совместимостью (см. раздел «Поддержка Android 11–12»). На Android 13+ поведение не меняется. |
| Сборка | Gradle Kotlin DSL, version catalog `gradle/libs.versions.toml`, convention-плагины в `build-logic/` | Единые версии и настройки для 7 модулей. |
| UI | Single-activity, Jetpack Compose, Navigation Compose, MVVM, `StateFlow` | Стандартный современный стек Android. |
| DI | Hilt | Подмена `LlmClient`, `CuratorNotifier`, `Clock` в тестах через модули Hilt. |
| Асинхронность | Coroutines + Flow | Тайм-ауты 3 с / 10 с / 300 мс выражаются через `withTimeout`. |
| Сериализация | kotlinx.serialization (JSON) | Используется в `:core` (JVM) и на Android одинаково. |
| Сценарии | JSON, один файл на Сценарий | kotlinx.serialization без дополнительной библиотеки YAML; JSON Schema для проверки в редакторе. |
| HTTP | OkHttp + kotlinx.serialization | Меньше зависимостей, чем Ktor; `callTimeout` дублирует корутинный тайм-аут. |
| Хранилище | Room (метаданные открыто, содержимое записи — AES-256-GCM) + DataStore для настроек | Сортировка и срок хранения требуют индексируемых дат; содержимое записи зашифровано. См. «Компромисс шифрования». |
| Подпись | SHA-256 канонического JSON + ECDSA P-256 (`SHA256withECDSA`) неэкспортируемым ключом Android Keystore | Аппаратно защищённый ключ, проверка открытым ключом вне приложения (экспорт). |
| Тесты | Kotest (`kotest-property`) в `:core`, JUnit4 + Robolectric / instrumented в Android-модулях | PBT для чистой логики, примеры и интеграционные тесты для платформы. |
| Вечернее_напоминание | `AlarmManager.setExactAndAllowWhileIdle` при `canScheduleExactAlarms()`, иначе `setAndAllowWhileIdle`; логика в чистом `ReminderPolicy` | WorkManager не гарантирует минуту; будильник с разрешением гарантирует. Автомат состояний в `:core` проверяется PBT без устройства. |
| Вывод дневных Подсказок | Речь только при маршруте `USAGE_ASSISTANT`, все устройства которого — Приватный_аудиовывод (`AudioManager.getAudioDevicesForAttributes`, API 33); иначе единственный запасной путь — `SilentPromptNotifier` | Требование 8.3 запрещает динамик и Bluetooth-колонки при любом состоянии подключения. Проверка фактического маршрута надёжнее, чем «наушники где-то подключены». Решение принимается в чистом `PrivatePromptOutput` в `:core` и проверяется PBT. На API 30–32 фактический маршрут недоступен, поэтому используется правило по подключённым устройствам `AudioOutputClassifier.routeFromConnected` (см. «Поддержка Android 11–12» и конфликт 8). См. конфликты 8 и 9. |

### Компромисс шифрования (Требование 15.1)

Room хранит в открытом виде только служебные колонки: идентификатор записи, тип (сессия или вечер), время начала, время окончания, статус (открыта, закрыта). Всё содержимое Записи_сессии (Сценарии, Подсказки, реплики, План_на_завтра, Итог_дня) лежит в колонке `payload` как шифротекст AES-256-GCM. Время начала и окончания нужно для сортировки (15.4) и удаления по сроку (15.8) без расшифровки каждой записи. База лежит в приватной папке приложения и исключена из резервного копирования. Альтернатива — SQLCipher для всей базы: закрывает и метаданные, но добавляет нативную библиотеку и управление паролем базы. Если юрист (О7) сочтёт метаданные чувствительными, переход на SQLCipher меняет только `:data`.

### Решённые технические конфликты

1. **Микрофон делят SpeechRecognizer и анализ громкости (5.2).** На Android два одновременных захвата микрофона внутри одного приложения ненадёжны, а `SpeechRecognizer` сам владеет микрофоном. Решение: громкость берётся из колбэка `RecognitionListener.onRmsChanged(rmsdB)` того же распознавателя. Отдельного `AudioRecord` нет. `LoudnessAnalyzer` в `:core` превращает поток значений RMS в Признак `loud_voices` (порог и длительность — в `config/sign-detectors.json`).
2. **Тишина при воспроизведении Подсказки (8.2) и непрерывность распознавания (7.1).** Требование 8.2 запрещает передавать в распознавание звук во время Подсказки и 500 мс после неё. Единственный честный способ — остановить распознаватель (`cancel()`) на время произнесения и перезапустить через 500 мс. Пауза в приёме при этом может превышать 2 секунды. **Решено (ОД1):** Требование 7.1 явно называет остановку на время Подсказки + 500 мс вторым разрешённым исключением наряду с перезапуском по 7.3.
3. **Непрерывное распознавание.** Офлайн-распознаватель завершает сеанс после паузы в речи. `OnDeviceSpeechEngine` перезапускает его сразу после `onResults`/`onEndOfSegmentedSession` (на API 33 используется `EXTRA_SEGMENTED_SESSION`, чтобы сеанс не обрывался на каждой фразе). Коды `ERROR_NO_MATCH` и `ERROR_SPEECH_TIMEOUT` — штатное окончание, а не ошибка по 7.3/7.5.
4. **Несмахиваемый индикатор (4.1) на Android 14+.** С API 34 Пользователь может смахнуть уведомление сервиса переднего плана. Полностью запретить это нельзя. Решение: уведомление ставится `setOngoing(true)`, а `deleteIntent` ведёт в сервис и выполняет действие по 4.10 (остановка захвата за 1 с, завершение сессии). Скрытой работы без индикатора не бывает.
5. **Экран помощи красного Уровня из фона (18.4).** Android запрещает запуск Activity из фона, а `USE_FULL_SCREEN_INTENT` на API 34 ограничено и отсутствует в перечне 2.5. Решение: уведомление в канале с `IMPORTANCE_HIGH` (heads-up) с кнопками звонка прямо в уведомлении; если приложение на переднем плане — сразу открывается `HelpScreen`. Фразы поддержки звучат только в Приватный_аудиовывод (18.8); без него `HelpScreen` показывает фразу текстом, без речи и без повторных звуковых сигналов (18.14, Д10). Уведомление высокого приоритета и кнопки (18.4) от этого не меняются.
6. **Вечернее_напоминание как будильник (12.1, 12.19–12.25). Решено (ОД2).** Разрешение `SCHEDULE_EXACT_ALARM` входит в перечень 2.5. Если `AlarmManager.canScheduleExactAlarms()` возвращает `true`, напоминание планируется через `setExactAndAllowWhileIdle(RTC_WAKEUP, …)` и срабатывает в заданную минуту даже в Doze. Иначе используется `setAndAllowWhileIdle` (Android может сдвинуть срабатывание на несколько минут), а в настройках показывается предупреждение по 12.24. При первой настройке напоминания без разрешения показывается экран пояснения с кнопкой `Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM` и `package:`-URI (12.23). На Android 14+ это разрешение для новых установок по умолчанию не выдано, поэтому экран пояснения будет виден большинству Пользователей. `USE_EXACT_ALARM` не используется: Google Play разрешает его только приложениям-будильникам и календарям.
   - **Перезагрузка устройства.** Android сбрасывает все будильники при перезагрузке, а `RECEIVE_BOOT_COMPLETED` нет в перечне 2.5. Поэтому после перезагрузки напоминание не восстановится, пока Пользователь не откроет Companion_App. Компенсация: план напоминаний пересчитывается при каждом запуске процесса Companion_App, при `ACTION_TIMEZONE_CHANGED`, `ACTION_TIME_CHANGED` (эти широковещательные сообщения разрешено получать через манифест) и при `ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`. В настройках рядом со временем напоминания показывается пояснение: «После перезагрузки телефона откройте приложение, чтобы напоминание снова работало». Если владелец проекта разрешит `RECEIVE_BOOT_COMPLETED`, достаточно добавить ещё один фильтр в `ReminderReceiver`. Тот же сброс происходит при принудительной остановке приложения в настройках Android.
   - **Во время Активной_сессии** Sensor_Service сам показывает напоминание по корутинному таймеру в запланированную минуту (12.25). Будильник `AlarmManager` при этом не отменяется заранее: он страхует случай, когда сервис остановлен. Оба источника вызывают общий `ReminderController.fire(day, ordinal)`, который атомарно «занимает» показ в Журнале_напоминаний. Второй источник получает отказ и ничего не показывает; после показа запланированный будильник для этого номера отменяется. Каждое напоминание показывается ровно один раз.
   - **Переход через полночь.** Напоминание и все его отложения относятся к календарным суткам D исходного запланированного времени в часовом поясе, действовавшем при планировании. Отложенное напоминание, срабатывающее после 00:00, остаётся напоминанием суток D, и его отложения расходуют лимит суток D. Срок «не начат до 23:59» (12.21) считается для суток D; если на 23:59 ещё ожидается отложенное напоминание суток D, срок продлевается до его показа плюс 60 минут (длина одного отложения). Вечерний диалог, начатый до фиксации итога суток D, засчитывается как «начат» для суток D. Напоминание суток D+1 планируется независимо на своё время.
7. **Номер экстренных служб.** Требование 18.13 описывает отсутствие номера линии помощи. Для номера экстренных служб дизайн применяет то же правило: без номера в Конфигурации_контактов_помощи кнопка «Экстренные службы» не показывается, в настройках — сообщение «Номер экстренных служб не настроен». Номера не берутся из памяти модели.
8. **Как отличить колонку от наушников и аудиоочков (8.3). Решено (О10).** Android сообщает тип устройства вывода (`AudioDeviceInfo.getType()`), но у классического Bluetooth тип одинаков для наушников, колонки и автомобиля: `TYPE_BLUETOOTH_A2DP` или `TYPE_BLUETOOTH_SCO`. Класс устройства (`BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES`, `AUDIO_VIDEO_WEARABLE_HEADSET`, `AUDIO_VIDEO_HANDSFREE` против `AUDIO_VIDEO_LOUDSPEAKER`, `AUDIO_VIDEO_PORTABLE_AUDIO`, `AUDIO_VIDEO_HIFI_AUDIO`, `AUDIO_VIDEO_CAR_AUDIO`) читается через `BluetoothDevice.getBluetoothClass()`, а на API 31+ этот вызов требует разрешения `BLUETOOTH_CONNECT` (группа «Устройства поблизости», отдельный системный диалог). `BLUETOOTH_CONNECT` нет в перечне Требования 2.5. **Поэтому дизайн не читает класс Bluetooth и использует подтверждение Пользователя:**
   - По типу без вопроса Приватный_аудиовывод: `TYPE_WIRED_HEADPHONES`, `TYPE_WIRED_HEADSET`, `TYPE_USB_HEADSET`, `TYPE_BLE_HEADSET`, `TYPE_HEARING_AID`.
   - По типу без вопроса не Приватный_аудиовывод: `TYPE_BUILTIN_SPEAKER`, `TYPE_BUILTIN_SPEAKER_SAFE`, `TYPE_BUILTIN_EARPIECE`, `TYPE_BLE_SPEAKER`, `TYPE_BLE_BROADCAST`, `TYPE_HDMI*`, `TYPE_LINE_ANALOG`, `TYPE_LINE_DIGITAL`, `TYPE_AUX_LINE`, `TYPE_DOCK*`, `TYPE_REMOTE_SUBMIX`, `TYPE_BUS`, `TYPE_IP`, `TYPE_MULTICHANNEL_GROUP` и прочие.
   - Требуют ответа Пользователя: `TYPE_BLUETOOTH_A2DP`, `TYPE_BLUETOOTH_SCO`, `TYPE_USB_DEVICE`, `TYPE_USB_ACCESSORY` (USB-переходник с наушниками часто сообщает `TYPE_USB_DEVICE`). При первом подключении такого устройства Companion_App один раз спрашивает: «„{имя устройства}“: это наушники или очки?» с кнопками «Да, наушники или очки» и «Нет, колонка или другое». Пока ответа нет, устройство не считается Приватным_аудиовыводом, и Подсказки приходят Тихим_уведомлением_подсказки. Ответ хранится на устройстве и меняется в настройках («Аудиоустройства»). Если вопрос закрыт без ответа, он повторяется только при следующем подключении этого устройства.
   - Ключ устройства — SHA-256 от строки «тип | адрес | имя» (`getType()`, `getAddress()`, `getProductName()`). Адрес и имя наружу не уходят; в настройках хранится только хеш, имя для показа и ответ. На части версий Android адрес Bluetooth-устройства для приложения без `BLUETOOTH_CONNECT` может возвращаться частично скрытым. Ключ от этого остаётся стабильным для одного устройства; два устройства с одинаковым именем и одинаковой видимой частью адреса получат один ответ. Риск принят как маловероятный.
   - Аудиоочки (смарт-очки с динамиками) подключаются как Bluetooth-аудиоустройство и обычно сообщают класс гарнитуры. Без чтения класса они проходят тот же вопрос. Очки с дисплеем вне рамок (Д11).
   - Если владелец проекта добавит `BLUETOOTH_CONNECT` в перечень 2.5, класс Bluetooth станет подсказкой классификатора: наушники, носимая гарнитура и громкая связь — Приватный_аудиовывод без вопроса; колонка, портативное аудио, Hi-Fi и автомобиль — не приватный без вопроса; прочие классы — вопрос. До этого кода для `BluetoothClass` нет.
   - **Фактический маршрут.** Подключённые наушники не гарантируют, что звук пойдёт в них: при одновременно подключённых колонке и наушниках Android сам выбирает активное устройство. Поэтому перед каждой Подсказкой и при каждом изменении устройств проверяется `AudioManager.getAudioDevicesForAttributes(AudioAttributes(USAGE_ASSISTANT, CONTENT_TYPE_SPEECH))` (публичный API с уровня 33, разрешений не требует). Речь разрешена, только если список не пуст и каждое устройство в нём классифицировано как Приватный_аудиовывод. `TextToSpeech` не даёт выбрать устройство (`AudioTrack.setPreferredDevice` к нему неприменим). `AudioManager.setCommunicationDevice` предназначен для голосовой связи, переводит аудиорежим в разговор и не нужен. Синтез в файл с проигрыванием через собственный `AudioTrack` отклонён: он добавляет временный аудиофайл и задержку, а проверка маршрута уже исключает динамик.
   - **Отключение во время речи (8.4).** `AudioDeviceCallback.onAudioDevicesRemoved`, `ACTION_AUDIO_BECOMING_NOISY` или смена маршрута на неприватный вызывают `TtsVoiceOutput.onPrivateRouteLost()`: синтез останавливается (`TextToSpeech.stop()`) сразу, в пределах 1 с, речь не продолжается и не переключается на другое устройство, `speak` возвращает `SpeakResult.RouteLost`, а `PrivatePromptOutput` показывает Подсказку Тихим_уведомлением_подсказки. `ACTION_AUDIO_BECOMING_NOISY` приходит до переключения звука на динамик, поэтому на динамик не попадает даже начало слова.
9. **Текст Подсказки на экране блокировки (8.11, 8.14). Решено (О12).** Видимость `VISIBILITY_PRIVATE` с публичной версией скрывает текст только при системной настройке «скрывать конфиденциальные данные», а `VISIBILITY_SECRET` прячет уведомление целиком, хотя 8.11 требует нейтральный заголовок. Поэтому текст не попадает в уведомление вообще, пока экран заблокирован:
   - Состояние «заблокировано» = `KeyguardManager.isKeyguardLocked() || !PowerManager.isInteractive()`. Выключенный экран считается заблокированным, чтобы уведомление, опубликованное в льготный период до блокировки, не показало текст после включения экрана.
   - Пока заблокировано, уведомление публикуется с заголовком «Подсказка от Спутника» (на Выбранном_языке) без текста, с `VISIBILITY_PRIVATE` и публичной версией с тем же нейтральным содержимым. Полный текст хранится только в памяти `PromptNotificationTracker` и в Записи_сессии (10.7).
   - `ACTION_SCREEN_OFF`: все активные уведомления Подсказок перепубликуются с нейтральным содержимым (`setOnlyAlertOnce(true)`, без повторного звука и вибрации).
   - `ACTION_USER_PRESENT` и `ACTION_SCREEN_ON` при `isKeyguardLocked() == false`: уведомления, которые ещё активны (`NotificationManager.getActiveNotifications()`), перепубликуются с полным текстом под тем же id и с `setOnlyAlertOnce(true)` не позднее 1 с (8.14). Приёмники регистрируются динамически в `LockStateMonitor`: эти рассылки не доставляются получателям из манифеста.
   - Если процесс завершён до разблокировки, уведомление остаётся нейтральным. Нажатие на него открывает Companion_App, и текст доступен в Записи_сессии. Это не нарушает 8.11; 8.14 в этом случае не выполняется — ограничение записано в «Открытых вопросах дизайна».
   - Решение не зависит от системной настройки показа содержимого на экране блокировки, поэтому выполняет 8.11 при любом её значении.
10. **Тихое_уведомление_подсказки: звук, беззвучный режим и «Не беспокоить» (8.9, 8.10, 8.13).** Звук и вибрацию уведомления на Android 8+ задаёт канал, поэтому `SilentPromptNotifier` использует два канала с `IMPORTANCE_HIGH` и `CATEGORY_REMINDER`:
   - `prompts` («Подсказки»): звук `res/raw/prompt_chime.ogg` длительностью около 0,5 с с `AudioAttributes.USAGE_NOTIFICATION`, вибрация `[0, 300]` мс. Системный звук уведомления по умолчанию не используется: его длительность зависит от устройства и может превысить 2 с (8.9). Если владелец проекта предпочтёт системный звук, меняется одна строка создания канала.
   - `prompts_quiet` («Подсказки без звука»): без звука, вибрация `[0, 300]` мс.
   - Выбор канала при каждой публикации: `prompts`, только если `AudioManager.getRingerMode() == RINGER_MODE_NORMAL` и `NotificationManager.getCurrentInterruptionFilter() == INTERRUPTION_FILTER_ALL`; иначе `prompts_quiet`. В режиме вибрации система вибрирует без звука (8.10). В режиме «Не беспокоить» звука нет (8.13), а вибрацию и всплывающий показ разрешает или подавляет система по своим правилам для канала. Приложение не обходит «Не беспокоить»: нет `setBypassDnd` и нет доступа к политике уведомлений. Предлагать ли Пользователю исключение для канала, решает О11; до решения действует только системная политика.
   - Вибрацию задаёт канал, поэтому разрешение `VIBRATE` не нужно.
   - После создания канала Пользователь может изменить его звук и вибрацию в настройках Android. Это его выбор; приложение каналы не пересоздаёт.

### Поддержка Android 11–12 (API 30–32)

minSdk понижен до 30 (Д14). Весь код, вызывающий API уровня выше 30, защищён проверкой `Build.VERSION.SDK_INT` или заменён AndroidX-совместимым вызовом. Лог сборки `lint` с правилом `NewApi` обязан проходить при minSdk 30: это условие проверки задачи 31.1. Ниже — каждое отличие и запасной путь.

| API-элемент | Уровень введения | Поведение на API 30–32 |
| --- | --- | --- |
| `SpeechRecognizer.createOnDeviceSpeechRecognizer` | API 31 | На API 31–32 — офлайн-распознаватель, если `SpeechRecognizer.isOnDeviceRecognitionAvailable(context)` истинно; иначе `RecognizerIntent` с `EXTRA_PREFER_OFFLINE = true`. На API 30 — только `RecognizerIntent` с `EXTRA_PREFER_OFFLINE` (7.8, 7.9). |
| `SpeechRecognizer.isOnDeviceRecognitionAvailable` | API 31 | Вызывается только на API 31+; на API 30 ветка сразу выбирает `EXTRA_PREFER_OFFLINE`. |
| `SpeechRecognizer.checkRecognitionSupport` | API 33 | Проверка офлайн-языка (7.4) выполняется только на API 33+. На API 30–32 `LanguageSupportChecker` возвращает `SUPPORTED` без проверки, ошибки распознавания обрабатываются правилами перезапуска 7.3/7.5 (7.10). |
| `EXTRA_PREFER_OFFLINE` | API 23 | Всегда запрашивает офлайн-распознавание; если офлайн-пакет недоступен, Android может передать аудио системной службе (обычно Google). Это честно раскрыто (1.14, 25.9, Д14). |
| `AudioManager.getAudioDevicesForAttributes` | API 33 | Фактический маршрут речи доступен только на API 33+. На API 30–32 `AudioRouteMonitor` использует правило по подключённым устройствам: `AudioOutputClassifier.routeFromConnected(connectedOutputs, answers)` даёт `Private`, если есть хотя бы один приватный выход и ни один другой внешний выход (кроме встроенного динамика и слухового динамика) не является не приватным или требующим ответа (8.3). |
| `AudioManager.addOnModeChangedListener` | API 31 | На API 31+ звонок определяется подпиской на смену аудиорежима. На API 30 `AndroidAudioRouteSource` опрашивает `AudioManager.getMode()` раз в секунду корутинным таймером во время Активной_сессии (5.8). `READ_PHONE_STATE` не нужен ни на одной версии. |
| `Context.RECEIVER_NOT_EXPORTED` (флаг `registerReceiver`) | API 33 | Динамическая регистрация приёмников (`LockStateMonitor`, `ACTION_AUDIO_BECOMING_NOISY`) идёт через `ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)`: на API 33+ ставится флаг, на API 30–32 AndroidX вызывает совместимый вариант. |
| `POST_NOTIFICATIONS` (разрешение времени выполнения) | API 33 | Запрашивается только на API 33+. `AndroidPermissionStatus` уже возвращает `null` для уведомлений ниже API 33 (`PermissionPlanner` не ставит шаг запроса), на API 30–32 уведомления разрешены без диалога (2.5, 2.6). |
| `AlarmManager.canScheduleExactAlarms` | API 31 | На API 31+ выбор точного/неточного будильника, экран пояснения и предупреждение (12.23, 12.24). На API 30 `EveningReminderScheduler` всегда вызывает `setExactAndAllowWhileIdle` без проверки и без экрана пояснения (12.26). `ReminderAlarms.showMode` получает «точный всегда» на API 30. |
| `PendingIntent` флаги | API 31 (`FLAG_IMMUTABLE` обязателен) | `FLAG_IMMUTABLE` указывается всегда; на minSdk 30 он доступен (введён в API 23), поэтому отдельной ветки не нужно. Где нужна изменяемость — `FLAG_MUTABLE` под проверкой API 31+. |
| `foregroundServiceType="camera\|microphone"` | доступно на API 30 | Типы переднего плана `camera` и `microphone` объявлены в манифесте и работают на API 30; `startForeground(id, notification, type)` вызывается с теми же типами. Раздельные разрешения `FOREGROUND_SERVICE_CAMERA`/`_MICROPHONE` нужны только на API 34+ и не мешают на API 30–32. |
| Динамические цвета Material You (`dynamicColorScheme`) | API 31 | Уже под проверкой `SDK_INT >= S` в `Theme.kt`; на API 30 используется статическая палитра. |

**Раскрытие облачного распознавания.** Решение, показывать ли предупреждение о возможной передаче речи наружу, — чистая функция в `:core`:

```kotlin
// :core platform/SpeechDisclosure.kt
object SpeechDisclosure {
    /** Гарантия распознавания только на устройстве есть лишь на API 33+. Ниже — нужно предупреждение (1.14, 25.9, Д14). */
    fun requiresCloudDisclosure(sdkInt: Int): Boolean = sdkInt < 33
}
```

`ConsentScreen` показывает дополнительное предложение согласия, когда `SpeechDisclosure.requiresCloudDisclosure(Build.VERSION.SDK_INT)` истинно (1.14).

### Открытые вопросы дизайна

- **ОД1 (решено).** Распознаватель останавливается (`cancel()`) на время произнесения Подсказки и 500 мс после неё. Это разрешённое исключение из Требования 7.1 (конфликт 2). При доставке Тихим_уведомлением_подсказки распознаватель не останавливается (8.12): `RecognitionGate` реагирует только на `VoiceOutput.speaking`, а тихий путь речь не запускает.
- **ОД5 (решено). Вибрация в полностью беззвучном режиме (8.10).** По уточнённому Требованию 8.10 в режиме вибрации Подсказка приходит вибрацией и текстом без звука, а в полностью беззвучном режиме только текстом, без звука и вибрации. Приложение не переопределяет режим звука Пользователя, и разрешение `VIBRATE` не нужно.
- **ОД6. Разблокировка после завершения процесса (8.14).** Полный текст в нейтральном уведомлении восстанавливается из памяти процесса (конфликт 9). Если система завершила процесс до разблокировки, уведомление остаётся нейтральным, а текст виден в Записи_сессии по нажатию. Сохранять тексты Подсказок в отдельном хранилище ради этого случая дизайн не предлагает.
- **О11 остаётся открытым.** До решения приложение не предлагает исключение из «Не беспокоить» и следует системной политике (конфликт 10).
- **ОД2 (решено).** Вечернее_напоминание работает как будильник с `SCHEDULE_EXACT_ALARM`, отложениями и Журналом_напоминаний (конфликт 6, Требования 12.1, 12.19–12.25). Остаётся ограничение: без `RECEIVE_BOOT_COMPLETED` напоминание после перезагрузки восстанавливается только при открытии Companion_App.
- **ОД3.** Тексты Документа_предметной_области для S01, S03–S13 содержат три предложения или несколько действий и не проходят Требования 9.1 и 23.1. Встроенная библиотека содержит сокращённые черновые тексты (статус «черновик»), которые должен отредактировать психолог (О6).
- **ОД4.** О1 (модель): по умолчанию в настройках предлагается идентификатор `gpt-4o-mini`, запросы отправляются с `store: false`. Окончательный выбор за владельцем ключа.
- **ОД7 (решение Пользователя). Защита входа отложена.** Защита входа отпечатком или PIN-кодом не входит в версию для хакатона (Д12 требований): `BiometricPrompt`, блокировка после 30 с в фоне, экран блокировки и переключатель «Защита входа» в настройках не реализуются. Данные остаются зашифрованными ключом Keystore (15.1). Экран «записи нельзя прочитать» с предложением «Удалить все данные» при недоступном ключе остаётся (15.11). Если защиту входа вернут, план прежний: `BiometricPrompt` с `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` и `ProcessLifecycleOwner` для отсчёта 30 с в фоне.

## Architecture

### Модули

```mermaid
graph TD
    app[":app<br/>Application, MainActivity, Hilt-модули, манифест"]
    ui[":ui<br/>Compose-экраны и ViewModel"]
    sensors[":sensors<br/>SensorService, CameraX, FaceAnonymizer, ImageLabeling"]
    speech[":speech<br/>OnDeviceSpeechEngine, VoiceOutput"]
    llm[":llm<br/>OpenAiLlmClient, OkHttp"]
    data[":data<br/>Room, Keystore, DataStore, экспорт, подпись"]
    core[":core (JVM)<br/>вся доменная логика"]
    content["scenarios/, lang/, config/<br/>контент в корне проекта"]

    app --> ui
    app --> sensors
    app --> speech
    app --> llm
    app --> data
    ui --> core
    sensors --> core
    speech --> core
    llm --> core
    data --> core
    content -. "копирование в assets<br/>и генерация BuiltInLibrary" .-> app
    content -. "читается тестами" .-> core
```

Правило зависимостей: Android-модули зависят только от `:core`, но не друг от друга (кроме `:app`, который собирает граф). Компоненты общаются через интерфейсы из `:core`.

### Потоки данных во время Активной_сессии

```mermaid
graph LR
    cam["CameraX ImageAnalysis<br/>2 к/с (1 к/с при экономии)"] --> fa["FaceAnonymizer<br/>ML Kit Face Detection + пикселизация"]
    fa -- "AnonymizedFrame" --> il["ImageLabelSignSource<br/>ML Kit Image Labeling"]
    fa -. "сбой или > 500 мс: кадр отброшен" .-> drop["удаление ≤ 100 мс"]
    mic["SpeechRecognizer on-device"] -- "фрагмент текста" --> kw["KeywordSignSource"]
    mic -- "onRmsChanged" --> ld["LoudnessAnalyzer"]
    mic -- "фрагмент текста" --> ds["DangerSignalDetector"]
    il -- "SignId" --> win["SignWindow (10 с)"]
    kw -- "SignId" --> win
    ld -- "SignId" --> win
    ds -- "danger_signal" --> win
    win -- "Set<SignId>" --> ra["RiskAgent"]
    ra --> sm["ScenarioMatcher"]
    ra --> rl["PromptRateLimiter"]
    ra --> ps["PromptSource<br/>LLM или статическая"]
    ps --> rf["ResponseFilter + FormatChecker"]
    rf --> po["PrivatePromptOutput"]
    rt["PrivateAudioRoute<br/>(AudioRouteMonitor)"] -- "маршрут приватный?" --> po
    po -- "да: PRIVATE_ONLY" --> vo["VoiceOutput (TTS)<br/>только Приватный_аудиовывод"]
    po -- "нет / сбой / отключение" --> sn["SilentPromptNotifier<br/>звук ≤ 2 с, вибрация 300 мс, текст"]
    vo -- "speaking" --> gate["RecognitionGate"]
    ra --> em["EscalationManager"]
    ra --> rec["SessionRecorder → Session_Store"]
    em --> rec
```

Расшифровка речи живёт только внутри `KeywordSignSource` и `DangerSignalDetector` и обнуляется сразу после поиска (6.9). Наружу уходят только идентификаторы Признаков.

`RecognitionGate` получает только флаг `speaking` от `VoiceOutput`. Тихое_уведомление_подсказки речь не запускает, поэтому распознавание при нём не останавливается (8.2, 8.12).

### Основные состояния сессии

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Running: Start (согласие есть, хотя бы один датчик доступен)
    Running --> Paused: Pause / PauseFor(15|30|60)
    Paused --> Running: Resume / таймер истёк (датчики включились ≤ 2 с)
    Paused --> Paused: Resume не удался (датчик не включился)
    Running --> Ended: Stop / индикатор исчез / оба разрешения отозваны / согласие отозвано
    Paused --> Ended: Stop
    Running --> Ended: Система остановила сервис (запись «прервано системой»)
    Ended --> [*]
```

`SessionStateMachine` в `:core` — чистая функция `(state, event, now) -> (state, effects)`. `SensorService` исполняет эффекты (включить камеру, выключить микрофон, записать событие).

### Дневная подсказка (включая красный путь)

```mermaid
sequenceDiagram
    participant SW as SignWindow
    participant RA as RiskAgent
    participant SM as ScenarioMatcher
    participant RL as PromptRateLimiter
    participant LLM as LlmClient
    participant RF as ResponseFilter/FormatChecker
    participant VO as PromptOutput (речь или тихое уведомление)
    participant EM as EscalationManager
    participant REC as SessionRecorder

    SW->>RA: onSigns(Set<SignId>, t0)
    RA->>SM: select(signs)
    alt нет совпадений
        SM-->>RA: null
        Note over RA: ничего не произносится и не записывается (10.11)
    else Уровень = красный
        SM-->>RA: Match(S11, RED)
        RA->>EM: escalate(RED, S11)
        par не позднее t0 + 2 с
            RA->>RF: check(staticPrompt S11 с номером линии помощи)
            RF-->>RA: ok
            RA->>VO: deliver(static)
        and
            EM->>EM: heads-up уведомление + HelpScreen + кнопки звонка
            EM->>EM: CuratorNotifier.notify() при согласии (≤ 10 с)
        end
        EM->>REC: EscalationEvent(статус уведомления Куратора)
        loop пока открыт HelpScreen, раз в 60 с, ≤ 10 раз
            alt маршрут приватный
                EM->>EM: VoiceOutput.speak(фраза поддержки, PRIVATE_ONLY), не через PromptOutput
            else нет Приватного_аудиовывода или RouteLost
                EM->>EM: HelpUi.showSupportPhrase(текст), без звука (18.14)
            end
        end
    else Уровень зелёный / жёлтый / оранжевый
        SM-->>RA: Match(Sxx, level)
        RA->>RL: check(Sxx, now)
        alt ограничение действует
            RL-->>RA: Suppressed(reason)
            RA->>REC: Trigger(подавлено, reason)
        else разрешено
            RA->>LLM: daytimePrompt(payload) [тайм-аут 3 с]
            alt ответ получен
                LLM-->>RA: text
                RA->>RF: filter + format + маркеры предположения
                alt отклонено
                    RA->>REC: ReplacementEvent
                    RA->>RF: проверить staticPrompt
                end
            else нет ключа / сети / тайм-аут / ошибка
                LLM-->>RA: BaseModeRequired
                RA->>RF: проверить staticPrompt
            end
            alt итоговый текст проходит формат
                RA->>VO: deliver(text) [≤ t0 + 4 с]
                alt Spoken или SilentNotification
                    VO-->>RA: Delivered(mode)
                    RA->>RL: recordCompleted(Sxx) (10.16: тихое уведомление тоже)
                    RA->>REC: Trigger(spoken, source, delivery = mode)
                    RA->>EM: afterDelivered(level, mode)
                    Note over EM: оранжевый: предложить Куратора голосом в Приватный_аудиовывод или текстом в уведомлении + кнопка ≤ 2 с
                else NotDelivered
                    VO-->>RA: NotDelivered
                    RA->>REC: Trigger(не произнесено) (10.13)
                end
            else статическая тоже не проходит
                RA->>REC: Trigger(отклонено: нарушены ограничения формата)
            end
        end
    end
```

### Доставка дневной Подсказки (Требование 8)

```mermaid
sequenceDiagram
    participant RA as RiskAgent / EscalationManager
    participant PO as PrivatePromptOutput
    participant RT as PrivateAudioRoute
    participant TTS as TtsVoiceOutput
    participant SN as SilentPromptNotifier
    participant LK as LockStateMonitor
    participant G as RecognitionGate

    RA->>PO: deliver(text, language) в момент t
    PO->>RT: current()
    PO->>TTS: readiness, громкость из настроек
    alt маршрут приватный, громкость > 0, TTS READY
        PO->>TTS: speak(text, PRIVATE_ONLY) — начало ≤ t + 1 с (8.1)
        TTS->>G: speaking = true (распознавание остановлено, 8.2)
        alt речь завершена
            TTS-->>PO: Completed
            PO-->>RA: Spoken
        else наушники отключены / маршрут стал неприватным
            RT->>TTS: onPrivateRouteLost() — stop ≤ 1 с, без переключения (8.4)
            TTS-->>PO: RouteLost
            PO->>SN: show(полный текст) ≤ 2 с после отключения
            PO-->>RA: SilentNotification(ROUTE_LOST)
        else ошибка синтеза до или во время речи
            TTS-->>PO: Failed
            PO->>SN: show(полный текст) ≤ 2 с, без повтора речи (8.8)
            PO-->>RA: SilentNotification(TTS_ERROR)
        else речь не началась за 3 с
            TTS-->>PO: NotStarted
            PO-->>RA: NotDelivered (10.13)
        end
        TTS->>G: speaking = false, перезапуск через 500 мс
    else нет Приватного_аудиовывода / громкость 0 % / TTS не готов или недоступен
        PO->>SN: show(полный текст) ≤ t + 2 с (8.7, 8.9), речь не запускается
        Note over G: распознавание не останавливается (8.12)
        PO-->>RA: SilentNotification(reason)
    end
    SN->>LK: заблокировано?
    alt экран заблокирован или выключен
        SN->>SN: заголовок «Подсказка от Спутника», без текста (8.11)
        LK-->>SN: USER_PRESENT / SCREEN_ON без keyguard
        SN->>SN: перепубликовать с полным текстом ≤ 1 с, без повторного сигнала (8.14)
    else разблокирован
        SN->>SN: заголовок + полный текст; SCREEN_OFF → нейтральная перепубликация
    end
```

### Вечерний диалог

```mermaid
sequenceDiagram
    actor U as Пользователь
    participant UI as EveningScreen/ViewModel
    participant ED as EveningDialogueMachine
    participant PA as PatternAnalyzer
    participant LLM as LlmClient
    participant RF as ResponseFilter
    participant EM as EscalationManager
    participant SS as SummarySigner
    participant ST as SessionStore

    U->>UI: «Начать» / нажатие на Вечернее_напоминание / открыть вечер в приложении
    UI->>UI: ReminderController.onDialogueStarted() — отменить оставшиеся напоминания суток, итог «начат» (12.22)
    UI->>ST: записи за сутки и 30 дней
    UI->>PA: analyze(records, now)
    PA-->>UI: Patterns + HistorySummary (≤ 2000 символов)
    UI->>ED: start(agenda, patterns, summary, yesterdayPlan)
    ED-->>UI: Stage1: оценка 1..5 (кнопки)
    U->>UI: оценка
    loop этапы 2–4
        ED->>LLM: eveningTurn(stage, agenda, userText, summary) [10 с]
        alt LLM недоступен
            ED->>ED: шаблон Базового_режима
        end
        ED->>RF: filter + маркеры + баланс 4:1
        ED-->>UI: реплика агента
        U->>UI: ответ голосом/текстом / «Пропустить» / «Завершить»
        UI->>ED: UserReply
        alt сигнал опасности (список или dangerSignal=true)
            ED->>EM: escalate(RED, S11)
            Note over ED: этап прерван, только фразы 18.8
        else правовой вопрос
            ED-->>UI: «Это лучше уточнить у адвоката» (без LLM)
        else описание ситуации (этап 3)
            ED->>LLM: analyzeSituation(text) [10 с]
            alt недоступен
                ED->>ED: совпадение по Признакам → Безопасное_действие/бездействие
            end
        end
    end
    ED->>LLM: planTomorrow(...) [10 с]
    alt отклонён проверкой 13.3 или недоступен
        ED->>ED: BasePlanBuilder
    end
    ED->>ST: сохранить План_на_завтра (≤ 2 с, до 3 повторов)
    ED-->>UI: Stage6: Итог_дня, «Сохранить с подписью» / «Без подписи»
    U->>UI: выбор
    opt с подписью
        UI->>SS: sign(canonical(summary))
        SS-->>UI: hash, signature, signedAt
    end
    UI->>ST: saveEveningRecord (атомарно, до 3 повторов)
```

### Вечернее напоминание

Состояния `ReminderPolicy` для одних календарных суток D (n — номер показанного напоминания, s — число использованных отложений):

```mermaid
stateDiagram-v2
    [*] --> Scheduled: план на D, firstAt = D + Время_вечернего_диалога
    Scheduled --> Shown1: Fire(D, 1)
    Shown1 --> Snoozed1: Snooze (s = 1), nextAt = нажатие + 60 мин
    Snoozed1 --> Shown2: Fire(D, 2)
    Shown2 --> Snoozed2: Snooze (s = 2), nextAt = нажатие + 60 мин
    Snoozed2 --> Shown3: Fire(D, 3), без кнопки «Отложить»
    Shown1 --> Missed: Dismiss без отложения
    Shown2 --> Missed: Dismiss без отложения
    Shown3 --> Missed: Dismiss третьего
    Scheduled --> Started: DialogueStarted
    Shown1 --> Started: Start / DialogueStarted
    Snoozed1 --> Started: DialogueStarted
    Shown2 --> Started: Start / DialogueStarted
    Snoozed2 --> Started: DialogueStarted
    Shown3 --> Started: Start / DialogueStarted
    Scheduled --> Missed: DeadlineReached
    Shown1 --> Missed: DeadlineReached
    Shown2 --> Missed: DeadlineReached
    Shown3 --> Missed: DeadlineReached
    Started --> [*]
    Missed --> [*]
```

`Snoozed1` и `Snoozed2` не переходят в `Missed` по сроку, пока отложенное напоминание не показано: срок продлевается (конфликт 6, «Переход через полночь»).

```mermaid
sequenceDiagram
    actor U as Пользователь
    participant AM as AlarmManager
    participant SS as SensorService (таймер сессии)
    participant RR as ReminderReceiver
    participant RC as ReminderController
    participant RP as ReminderPolicy
    participant LOG as ReminderLogStore

    Note over RC: запуск процесса / смена пояса или времени / смена разрешения
    RC->>RP: plan(settings, now, log)
    RP-->>RC: ScheduleAlarm(D, n, at)
    RC->>AM: setExactAndAllowWhileIdle или setAndAllowWhileIdle
    par Активная_сессия идёт
        SS->>RC: fire(D, n) в минуту at
    and
        AM->>RR: ALARM_FIRED(D, n)
        RR->>RC: fire(D, n) (goAsync)
    end
    Note over SS,RR: оба источника могут сработать, показ один
    RC->>LOG: claimShow(D, n)
    alt занято впервые
        LOG-->>RC: true
        RC->>RP: reduce(Fire(D, n))
        RP-->>RC: ShowNotification(snoozeAllowed = n ≤ 2), Log(shown)
        RC->>AM: cancel(D, n)
        RC->>U: уведомление «Начать» [+ «Отложить на 1 час»]
    else уже показано другим источником
        LOG-->>RC: false
        Note over RC: ничего не показывается (12.25)
    end
    alt «Отложить на 1 час»
        U->>RR: SNOOZE(D, n)
        RR->>RC: snooze
        RC->>RP: reduce(Snooze)
        RP-->>RC: CancelNotification, ScheduleAlarm(D, n+1, нажатие + 60 мин), Log(snoozed)
    else «Начать» или нажатие на уведомление
        U->>RC: PendingIntent.getActivity → MainActivity → onDialogueStarted
        RP-->>RC: Started, CancelAlarm, Log(«начат»)
    else смахнуто
        U->>RR: DISMISSED(D, n) (deleteIntent)
        RP-->>RC: Missed, Log(«пропущен»)
    end
```

## Components and Interfaces

Пакет верхнего уровня — `app.companion`. Ниже — интерфейсы и ключевые сигнатуры. Все типы из `:core` не зависят от Android.

### Структура проекта

```
PROJECT KIRO/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradle/libs.versions.toml
├── build-logic/                       # convention-плагины: android-library, jvm-core, compose
│   └── src/main/kotlin/*.gradle.kts
├── README.md                          # раздел «Библиотека сценариев — черновик» (22.1)
├── .kiro/steering/ethics-and-dialogue.md   # из разделов 0 и 4 документа (22.2)
├── scenarios/                         # Библиотека_сценариев, один JSON на Сценарий (9.2)
│   ├── S01-old-associates.json
│   ├── S02-alcohol.json
│   ├── ... S03..S13 ...
│   ├── S14-success.json
│   └── schema/scenario.schema.json
├── lang/                              # Языковые_списки, резервные формулировки, шаблоны
│   ├── uk.json
│   ├── ru.json
│   └── en.json
├── config/
│   ├── sign-detectors.json            # как обнаруживается каждый Признак
│   ├── help-contacts.json             # Конфигурация_контактов_помощи (по умолчанию пустая)
│   ├── substitutions.json             # утверждённые подстановки: {helpline_number}
│   └── sources.json                   # каталог источников из разделов 2 и 8
├── core/                              # JVM, без Android
│   ├── build.gradle.kts               # задача generateBuiltInLibrary
│   └── src/
│       ├── main/kotlin/app/companion/core/
│       │   ├── model/        Level.kt, Language.kt, AddressForm.kt, Scenario.kt, Sign.kt, Localized.kt
│       │   ├── scenario/     ScenarioDto.kt, ScenarioParser.kt, ScenarioPrinter.kt, ScenarioValidator.kt, ScenarioLibrary.kt
│       │   ├── lang/         LanguageLists.kt, LanguagePack.kt, TextNormalizer.kt, PhraseMatcher.kt, LanguageDetector.kt
│       │   ├── signs/        SignDetectorConfig.kt, KeywordSignSource.kt, LoudnessAnalyzer.kt, ImageLabelMapper.kt, SignWindow.kt, DangerSignalDetector.kt
│       │   ├── risk/         ScenarioMatcher.kt, PromptRateLimiter.kt, RiskAgent.kt, PromptSource.kt
│       │   ├── speech/       VoiceOutput.kt, SpeechEngine.kt, VoiceSettings.kt, RecognitionGate.kt, PromptOutput.kt, PrivatePromptOutput.kt, AudioOutputClassifier.kt, AudioDeviceAnswers.kt, SilentPromptPolicy.kt, PromptNotificationTracker.kt
│       │   ├── filter/       ResponseFilter.kt, FormatChecker.kt, SentenceSplitter.kt, PhoneNumberScanner.kt, FallbackTexts.kt
│       │   ├── llm/          LlmClient.kt, LlmPayload.kt, LlmResults.kt, PromptTemplates.kt, LlmRequestBuilder.kt, DisabledLlmClient.kt
│       │   ├── escalation/   EscalationManager.kt, EscalationPolicy.kt, CuratorNotifier.kt, HelpContacts.kt, CallLauncher.kt
│       │   ├── evening/      EveningDialogueMachine.kt, Stage.kt, Agenda.kt, FeedbackBalance.kt, LegalRouter.kt, WhyExplainer.kt, SituationAdvisor.kt, BaseModeTemplates.kt
│       │   ├── plan/         BasePlanBuilder.kt, RecommendationChecker.kt, PlanExclusions.kt, HomePlanSelector.kt
│       │   ├── history/      PatternAnalyzer.kt, HistorySummaryBuilder.kt
│       │   ├── record/       SessionRecord.kt, EveningRecord.kt, RecordCodec.kt, RecordInvariants.kt, SessionRecorder.kt, SessionStore.kt
│       │   ├── signing/      CanonicalJson.kt, DaySummaryCanonicalizer.kt, SummarySigner.kt, SignatureVerifier.kt
│       │   ├── privacy/      Pixelator.kt, FaceBox.kt
│       │   ├── session/      SessionStateMachine.kt, SessionEvent.kt
│       │   ├── consent/      ConsentState.kt, ConsentPolicy.kt
│       │   ├── retention/    RetentionPolicy.kt
│       │   ├── reminder/     ReminderPolicy.kt, ReminderState.kt, ReminderLog.kt, ReminderLogStore.kt, ReminderController.kt
│       │   └── time/         Clock.kt, TimeOfDay.kt
│       ├── main/generated/   BuiltInLibrary.kt (генерируется из scenarios/ и lang/)
│       ├── testFixtures/kotlin/app/companion/core/   Generators.kt (Arb), FakeLlmClient.kt, FakeClock.kt, InMemorySessionStore.kt
│       └── test/kotlin/app/companion/core/            *PropertyTest.kt, *Test.kt, ContentValidationTest.kt
├── data/                              # Android library
│   └── src/main/kotlin/app/companion/data/
│       ├── db/          CompanionDatabase.kt, RecordEntity.kt, RecordDao.kt, PlanMarkEntity.kt
│       ├── crypto/      KeystoreAesCipher.kt, KeystoreEcSigner.kt
│       ├── store/       EncryptedSessionStore.kt, OpenRecordJournal.kt, EncryptedReminderLogStore.kt
│       ├── settings/    SettingsRepository.kt, SecretStore.kt, ConsentRepository.kt
│       ├── export/      RecordExporter.kt
│       └── work/        RetentionWorker.kt
├── sensors/                           # Android library
│   └── src/main/kotlin/app/companion/sensors/
│       ├── SensorService.kt, SensorIndicator.kt, ServiceActions.kt
│       ├── camera/      CameraController.kt, FrameThrottle.kt, BatteryMonitor.kt
│       ├── privacy/     FaceAnonymizer.kt, AnonymizedFrame.kt
│       └── labeling/    ImageLabelSignSource.kt
├── speech/                            # Android library
│   ├── src/main/kotlin/app/companion/speech/
│   │   ├── OnDeviceSpeechEngine.kt, RecognitionGate.kt
│   │   ├── TtsVoiceOutput.kt, AndroidTtsEngine.kt, AndroidAudioFocus.kt
│   │   ├── AudioRouteMonitor.kt (PrivateAudioRoute), AndroidAudioRouteSource.kt, AudioDeviceKinds.kt
│   │   ├── AndroidSilentPromptNotifier.kt, PromptChannels.kt, LockStateMonitor.kt   # заменяют AndroidFallbackNotifier
│   │   └── LanguageSupportChecker.kt
│   └── src/main/res/raw/prompt_chime.ogg   # короткий звук Тихого_уведомления_подсказки, ≈ 0,5 с
├── llm/                               # Android library (OkHttp)
│   └── src/main/kotlin/app/companion/llm/
│       ├── OpenAiLlmClient.kt, OpenAiTransport.kt, OpenAiDto.kt, JsonSchemas.kt
│       └── LlmClientSelector.kt
├── ui/                                # Android library (Compose)
│   └── src/main/kotlin/app/companion/ui/
│       ├── language/ consent/ permissions/ home/ session/ evening/ records/ settings/ about/ help/
│       ├── privacy/  PrivacyPolicy.kt, PrivacyPolicyScreen.kt          # Требование 25
│       └── theme/
│   └── src/main/res/drawable-nodpi/companion_logo.png                  # логотип в интерфейсе (24.2, 24.3)
└── app/
    ├── build.gradle.kts               # задача copyContentAssets: scenarios/, lang/, config/ → assets
    └── src/main/
        ├── AndroidManifest.xml
        ├── res/xml/data_extraction_rules.xml, backup_rules.xml
        ├── res/mipmap-anydpi-v26/ic_launcher.xml, mipmap-{mdpi..xxxhdpi}/ic_launcher.png, ic_launcher_foreground.png   # значок (24.1)
        └── kotlin/app/companion/
            ├── CompanionApplication.kt, MainActivity.kt
            ├── di/  CoreModule.kt, LlmModule.kt, DataModule.kt, SensorsModule.kt, EscalationModule.kt
            ├── escalation/ AndroidCallLauncher.kt, HelpNotifier.kt, NoOpCuratorNotifier.kt
            ├── audio/      AudioDeviceQuestionNotifier.kt, AudioDeviceAnswerReceiver.kt   # вопрос «Это наушники или очки?» (О10)
            └── reminder/   EveningReminderScheduler.kt, ReminderReceiver.kt, ReminderNotifier.kt, AndroidReminderEffects.kt
```

**Встроенная библиотека (9.3, 9.10).** Источник истины — папка `scenarios/` в корне. Задача Gradle `copyContentAssets` кладёт её в assets APK, откуда `ScenarioLibrary` читает файлы при запуске (9.4). Задача `generateBuiltInLibrary` в `:core` встраивает те же JSON-строки в сгенерированный `BuiltInLibrary.kt`. Если assets не читаются или ни один Сценарий не загрузился, используется `BuiltInLibrary` (9.10). Сборка падает, если сгенерированная копия не разбирается без ошибок.

### Фрагмент `gradle/libs.versions.toml`

Версии указаны ориентировочно; при создании проекта фиксируются актуальные стабильные.

```toml
[versions]
agp = "8.7.3"
kotlin = "2.0.21"
ksp = "2.0.21-1.0.28"
coroutines = "1.9.0"
serialization = "1.7.3"
composeBom = "2024.12.01"
hilt = "2.53"
camerax = "1.4.1"
mlkitFace = "16.1.7"
mlkitLabel = "17.0.9"
room = "2.6.1"
datastore = "1.1.1"
okhttp = "4.12.0"
work = "2.10.0"
kotest = "5.9.1"

[libraries]
kotlinx-serialization-json = { module = "org.jetbrains.kotlinx:kotlinx-serialization-json", version.ref = "serialization" }
kotlinx-coroutines-core = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-core", version.ref = "coroutines" }
camerax-core = { module = "androidx.camera:camera-core", version.ref = "camerax" }
camerax-camera2 = { module = "androidx.camera:camera-camera2", version.ref = "camerax" }
camerax-lifecycle = { module = "androidx.camera:camera-lifecycle", version.ref = "camerax" }
mlkit-face = { module = "com.google.mlkit:face-detection", version.ref = "mlkitFace" }
mlkit-labeling = { module = "com.google.mlkit:image-labeling", version.ref = "mlkitLabel" }
room-runtime = { module = "androidx.room:room-runtime", version.ref = "room" }
room-ktx = { module = "androidx.room:room-ktx", version.ref = "room" }
room-compiler = { module = "androidx.room:room-compiler", version.ref = "room" }
datastore-preferences = { module = "androidx.datastore:datastore-preferences", version.ref = "datastore" }
okhttp = { module = "com.squareup.okhttp3:okhttp", version.ref = "okhttp" }
okhttp-mockwebserver = { module = "com.squareup.okhttp3:mockwebserver", version.ref = "okhttp" }
work-runtime = { module = "androidx.work:work-runtime-ktx", version.ref = "work" }
hilt-android = { module = "com.google.dagger:hilt-android", version.ref = "hilt" }
hilt-compiler = { module = "com.google.dagger:hilt-compiler", version.ref = "hilt" }
kotest-runner = { module = "io.kotest:kotest-runner-junit5", version.ref = "kotest" }
kotest-property = { module = "io.kotest:kotest-property", version.ref = "kotest" }
kotest-assertions = { module = "io.kotest:kotest-assertions-core", version.ref = "kotest" }
```

Модели ML Kit берутся в бандлированном варианте (`face-detection`, `image-labeling`), а не через Google Play Services: модель в APK и работает в режиме полёта с первого запуска (6.7).

### Манифест (разрешения и сервис)

```xml
<uses-permission android:name="android.permission.CAMERA"/>
<uses-permission android:name="android.permission.RECORD_AUDIO"/>
<uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_CAMERA"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE"/>
<uses-permission android:name="android.permission.INTERNET"/>
<uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM"/>
<!-- Нет CALL_PHONE: звонки через ACTION_DIAL (2.5). Нет READ_PHONE_STATE: звонок определяется через AudioManager. -->
<!-- Нет RECEIVE_BOOT_COMPLETED (нет в 2.5): после перезагрузки план напоминаний восстанавливается при запуске приложения. -->
<!-- Нет USE_EXACT_ALARM: только для приложений-будильников и календарей. -->
<!-- Нет BLUETOOTH_CONNECT (нет в 2.5): класс Bluetooth-устройства не читается, неизвестное устройство подтверждает Пользователь (конфликт 8). -->
<!-- Нет VIBRATE: вибрацию Тихого_уведомления_подсказки задаёт канал уведомлений (конфликт 10). -->

<application
    android:allowBackup="false"
    android:fullBackupContent="@xml/backup_rules"
    android:dataExtractionRules="@xml/data_extraction_rules">
    <service
        android:name="app.companion.sensors.SensorService"
        android:foregroundServiceType="camera|microphone"
        android:exported="false"/>
    <receiver
        android:name="app.companion.reminder.ReminderReceiver"
        android:exported="false">
        <!-- Системные сообщения, разрешённые для получателей из манифеста. -->
        <intent-filter>
            <action android:name="android.intent.action.TIMEZONE_CHANGED"/>
            <action android:name="android.intent.action.TIME_SET"/>
            <action android:name="android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"/>
        </intent-filter>
    </receiver>
    <!-- Ответы на вопрос «Это наушники или очки?»: только явные PendingIntent приложения. -->
    <receiver
        android:name="app.companion.audio.AudioDeviceAnswerReceiver"
        android:exported="false"/>
</application>
```

`data_extraction_rules.xml` исключает домены `root`, `file`, `database`, `sharedpref`, `external` и для `cloud-backup`, и для `device-transfer` (15.2).

### Время

```kotlin
// :core time/Clock.kt
interface Clock {
    fun now(): Instant          // java.time.Instant
    fun zone(): ZoneId
}
data class Timestamp(val epochSeconds: Long, val zoneId: String)   // 14.4: точность 1 с + часовой пояс
fun Timestamp.timeOfDay(): String   // "ЧЧ:ММ" для LLM и Повестки_вечера
```

### Модель контента и локализация

```kotlin
// :core model
enum class Level(val rank: Int) { GREEN(0), YELLOW(1), ORANGE(2), RED(3) }
@JvmInline value class Language(val tag: String)        // "uk", "ru", "en"
enum class AddressForm { INFORMAL, FORMAL }              // «ты» / «вы»
@JvmInline value class ScenarioId(val value: String)    // ^S\d{2,3}$
@JvmInline value class SignId(val value: String)        // глобальный id Признака, напр. "drink_offer"
typealias Localized = Map<Language, String>

data class PromptVariants(val informal: String, val formal: String?)   // formal обязателен для uk и ru
```

```kotlin
// :core lang/LanguagePack.kt — загружается из lang/{tag}.json
data class LanguagePack(
    val language: Language,
    val lists: LanguageLists,
    val fallbacks: FallbackTexts,          // Нейтральные_резервные_формулировки по типу и форме обращения
    val templates: BaseModeTemplates,      // вопросы и реплики вечера в Базовом_режиме
    val uiStringsComplete: Boolean,        // проверяется при сборке по ресурсам Android
)

data class LanguageLists(
    val assumptionMarkers: List<String>,            // Список_маркеров_предположения
    val forbidden: Map<ForbiddenCategory, List<String>>,  // Список_запрещённых_выражений, все словоформы
    val actions: List<ActionEntry>,                 // Список_действий: лемма + словоформы
    val supports: List<String>,                     // Список_опор
    val praise: List<String>,                       // Список_похвалы
    val dangerSignals: List<String>,                // Список_сигналов_опасности
    val legalTopics: List<LegalTopic>,              // Список_правовых_тем (тема PUNISHMENT для 11.7)
    val dismissCommands: List<String>,              // «Всё в порядке»
    val whyPhrases: List<String>,                   // «Почему ты так сказал?»
    val imperativeStarts: List<String>,             // глаголы повелительного наклонения для 13.3 (расширение дизайна)
    val lawyerRedirects: List<String>,              // «Это лучше уточнить у адвоката»
    val supportPhrases: List<String>,               // фразы поддержки красного экрана (18.8), по одному предложению
    val stopwords: Set<String>,                     // для LanguageDetector
)
enum class ForbiddenCategory { LEGAL_GUARANTEE, EVASION_ADVICE, DIAGNOSIS, PUNISHMENT, ACCUSATION }
data class ActionEntry(val lemma: String, val forms: List<String>)
data class LegalTopic(val phrase: String, val kind: LegalKind)
enum class LegalKind { LEGAL, PUNISHMENT }

interface LocalizationManager {
    val selected: StateFlow<Language>
    val addressForm: StateFlow<AddressForm>
    fun availableLanguages(): List<Language>       // 19.5: только языки с полным набором
    fun pack(language: Language = selected.value): LanguagePack
    suspend fun select(language: Language)          // 19.4
    suspend fun selectAddressForm(form: AddressForm) // 11.4
}
```

`imperativeStarts` — расширение Языковых_списков, нужное для проверки «начинается с глагола в повелительном наклонении» (13.3) на устройстве без морфологического анализатора.

### Сопоставление фраз

```kotlin
// :core lang/TextNormalizer.kt, PhraseMatcher.kt
object TextNormalizer {
    /** NFC, нижний регистр по Locale.ROOT, апострофы ’ʼ' → ', дефисы сохраняются, прочая пунктуация → пробел. */
    fun tokens(text: String): List<String>
}
class PhraseMatcher(phrases: Collection<String>) {
    /** Совпадение — непрерывная последовательность токенов фразы среди токенов текста. */
    fun findAll(text: String): List<String>
    fun containsAny(text: String): Boolean
}
```

Сравнение по токенам, а не по подстроке, исключает ложные срабатывания внутри слов («пить» в «пропить»). Словоформы перечислены явно в списках (17.2), поэтому стемминг не нужен.

### Библиотека сценариев

```kotlin
// :core model/Scenario.kt
data class Scenario(
    val id: ScenarioId,
    val name: Localized,
    val signs: List<Sign>,                       // 1..50
    val baseLevel: Level,
    val elevation: Elevation?,                   // повышенный Уровень + повышающие Признаки
    val staticPrompt: Map<Language, PromptVariants>,
    val safeAction: Localized,
    val safeInaction: Localized,
    val escalation: Boolean,
    val eveningQuestions: Map<Language, List<String>>,  // 1..5
    val sources: List<String>,                   // id из config/sources.json, непустой
    val riskFactors: List<RiskFactor>,           // необязательный, может быть пустым
    val reviewStatus: ReviewStatus = ReviewStatus.DRAFT,
)
data class Sign(val id: SignId, val label: Localized)
data class Elevation(val level: Level, val elevatingSigns: List<SignId>)
enum class ReviewStatus { DRAFT, REVIEWED }
enum class RiskFactor { ANTISOCIAL_HISTORY, ANTISOCIAL_PERSONALITY, ANTISOCIAL_ATTITUDES, ANTISOCIAL_PEERS, FAMILY, EDUCATION_WORK, LEISURE, SUBSTANCE_USE }
```

```kotlin
// :core scenario
data class ScenarioFile(val fileName: String, val content: String)

sealed interface ScenarioError {
    val fileName: String; val scenarioId: String?
    data class Syntax(override val fileName: String, override val scenarioId: String?, val message: String) : ScenarioError
    data class MissingField(override val fileName: String, override val scenarioId: String?, val field: String) : ScenarioError
    data class OutOfBounds(override val fileName: String, override val scenarioId: String?, val field: String, val detail: String) : ScenarioError
    data class MissingTranslation(override val fileName: String, override val scenarioId: String?, val field: String, val language: Language) : ScenarioError
    data class InvalidElevation(override val fileName: String, override val scenarioId: String?, val detail: String) : ScenarioError
    data class RedWithoutEscalation(override val fileName: String, override val scenarioId: String?) : ScenarioError
    data class ForbiddenInPrompt(override val fileName: String, override val scenarioId: String?, val language: Language, val category: ForbiddenCategory) : ScenarioError
    data class UnknownSubstitution(override val fileName: String, override val scenarioId: String?, val language: Language, val placeholder: String) : ScenarioError
    data class DuplicateId(override val fileName: String, override val scenarioId: String, val files: List<String>) : ScenarioError
}

data class ParseResult(val scenarios: List<Scenario>, val errors: List<ScenarioError>)

class ScenarioParser(
    private val requiredLanguages: Set<Language>,          // Обязательные_языки
    private val languagePacks: Map<Language, LanguagePack>,// для проверки запрещённых выражений (9.8)
    private val allowedSubstitutions: Set<String>,         // {helpline_number}
    private val knownSources: Set<String>,
) {
    /** Файлы сортируются по имени лексикографически; при дубликате id побеждает первый (9.9). */
    fun parse(files: List<ScenarioFile>): ParseResult
}

class ScenarioPrinter {
    /** Имя файла: "{id}.json"; вывод — pretty JSON с фиксированным порядком ключей. */
    fun print(scenarios: List<Scenario>): List<ScenarioFile>
}

interface ScenarioLibrary {
    val scenarios: List<Scenario>            // отсортированы по id
    val loadErrors: List<ScenarioError>
    val usedBuiltIn: Boolean
    fun byId(id: ScenarioId): Scenario?
}
```

Проверки валидатора (9.1, 9.5–9.8): регулярное выражение id `^S\d{2,3}$`; длины полей; число предложений Статической_подсказки ≤ 2 через `SentenceSplitter`; наличие `formal` для uk и ru; повышенный Уровень строго выше базового и все повышающие Признаки есть в списке Признаков; красный базовый или повышенный Уровень требует `escalation = true`; подстановки вида `{name}` только из `substitutions.json`; запрещённые выражения языка в Статической_подсказке. Маркеры предположения в Статических_подсказках не проверяются (9.13).

### Признаки

```kotlin
// :core signs
data class SignDetectorConfig(
    val keywordSigns: List<KeywordSign>,        // SignId + фразы на каждом языке
    val imageLabelSigns: List<ImageLabelSign>,  // SignId + метки ML Kit + минимальная уверенность
    val loudness: LoudnessConfig,               // SignId "loud_voices", порог дБ, длительность
)
data class KeywordSign(val sign: SignId, val phrases: Map<Language, List<String>>)
data class ImageLabelSign(val sign: SignId, val mlKitLabels: List<String>, val minConfidence: Float)
data class LoudnessConfig(val sign: SignId, val thresholdDb: Float, val minDurationMs: Long)

class KeywordSignSource(config: SignDetectorConfig) {
    /** Расшифровка не сохраняется: метод возвращает только Признаки. */
    fun detect(transcript: String, language: Language): Set<SignId>
}
class ImageLabelMapper(config: SignDetectorConfig) {
    fun map(labels: List<Pair<String, Float>>): Set<SignId>
}
class LoudnessAnalyzer(config: LoudnessConfig, clock: Clock) {
    fun onRms(rmsDb: Float): SignId?            // Признак, если порог держится minDurationMs
}
class DangerSignalDetector(packs: Map<Language, LanguagePack>) {
    fun isDanger(text: String, language: Language): Boolean
}
class SignWindow(private val windowMs: Long = 10_000, private val clock: Clock) {
    /** Добавляет Признак, удаляет устаревшие, возвращает текущий набор. */
    fun add(signs: Set<SignId>): Set<SignId>
    fun clear()
}
```

Сигнал опасности добавляет в окно специальный Признак `danger_signal`, который входит в список Признаков S11. Поэтому S11 выбирается через тот же `ScenarioMatcher` (18.7, О9).

### Risk_Agent

```kotlin
// :core risk/ScenarioMatcher.kt
data class Match(val scenario: Scenario, val level: Level)
class ScenarioMatcher(private val library: ScenarioLibrary) {
    /**
     * Сценарий совпал, если хотя бы один его Признак есть в наборе.
     * Уровень = elevation.level, если есть повышающий Признак, иначе baseLevel.
     * Выбор: максимальный Уровень, при равенстве — лексикографически наименьший id.
     */
    fun select(signs: Set<SignId>): Match?
}

// :core risk/PromptRateLimiter.kt
enum class SuppressionReason { SCENARIO_REPEAT, HOURLY_LIMIT, USER_DISMISSED }
sealed interface RateDecision { data object Allowed : RateDecision; data class Suppressed(val reason: SuppressionReason) : RateDecision }
class PromptRateLimiter(
    private val repeatCooldown: Duration = 600.seconds,
    private val hourlyLimit: Int = 6,
    private val window: Duration = 60.minutes,
    private val dismissCooldown: Duration = 1800.seconds,
) {
    fun check(id: ScenarioId, level: Level, now: Instant): RateDecision   // RED → всегда Allowed (18.9)
    fun onCompleted(id: ScenarioId, level: Level, at: Instant)            // учитываются только завершённые (10.6)
    fun onDismissed(id: ScenarioId, at: Instant)
    fun canDismiss(lastCompletedAt: Instant, now: Instant): Boolean       // окно 30 с (10.10)
}

// :core risk/PromptSource.kt
enum class TextSource { LLM, STATIC }
sealed interface PromptOutcome {
    data class Speak(val text: String, val source: TextSource, val replacements: List<ReplacementEvent>) : PromptOutcome
    data class RejectedFormat(val replacements: List<ReplacementEvent>) : PromptOutcome   // 10.4
}
class PromptSource(
    private val llm: LlmClient,
    private val filter: ResponseFilter,
    private val format: FormatChecker,
    private val requestBuilder: LlmRequestBuilder,
    private val helpContacts: () -> HelpContacts,
) {
    suspend fun dayPrompt(match: Match, signs: Set<SignId>, ctx: DialogueContext, now: Timestamp): PromptOutcome
    fun staticPrompt(match: Match, ctx: DialogueContext): String   // с подстановкой {helpline_number} или вариант S11 без номера
}

// :core risk/RiskAgent.kt
class RiskAgent(
    private val matcher: ScenarioMatcher,
    private val limiter: PromptRateLimiter,
    private val prompts: PromptSource,
    private val output: PromptOutput,          // речь в Приватный_аудиовывод или Тихое_уведомление_подсказки
    private val escalation: EscalationManager,
    private val recorder: SessionRecorder,
    private val agenda: AgendaCollector,
    private val clock: Clock,
    private val context: () -> DialogueContext,
) {
    suspend fun onSigns(signs: Set<SignId>)
    fun onUserUtterance(text: String)     // команда отклонения (10.10); текст сразу отбрасывается
}

data class DialogueContext(val language: Language, val addressForm: AddressForm, val pack: LanguagePack)
```

Порядок обработки в `onSigns` повторяет диаграмму «Дневная подсказка». Для красного Уровня `RiskAgent` не вызывает `LlmClient` и не проверяет ограничения частоты. Тайм-аут 4 с (10.2) обеспечивается бюджетом: LLM 3 с + фильтр 300 мс + запас.

Итог `PromptOutput.deliver` обрабатывается одинаково для `Spoken` и `SilentNotification` (10.16): момент окончания речи или публикации уведомления считается моментом завершения произнесения; к нему применяются повтор Сценария и лимит в час (10.5, 10.6), запись в Запись_сессии с полем `delivery` (10.7), окно команды отклонения (10.10) и Повестка_вечера (10.14, 10.15). `NotDelivered` записывается как «не произнесено» и в ограничениях не учитывается (10.13). Команду отклонения после тихого уведомления Пользователь может произнести, потому что распознавание при тихом пути не останавливается (8.12).

### Голос и речь (интерфейсы в `:core`, реализации в `:speech`)

```kotlin
// :core speech/VoiceOutput.kt — синтез речи без решения «куда и как доставить»
enum class OutputRoute {
    PRIVATE_ONLY,   // дневные Подсказки и фразы поддержки 18.8: только Приватный_аудиовывод (5.7, 8.3)
    ANY,            // вечерний диалог и прочие ответы: встроенный динамик или любое устройство (Д9)
}
enum class TtsReadiness { INITIALIZING, READY, UNAVAILABLE }   // UNAVAILABLE: нет голоса языка, отказ движка или > 5 с (8.7)
sealed interface SpeakResult {
    data object Completed : SpeakResult
    data object NotStarted : SpeakResult    // речь не началась за 3 с (10.13)
    data object RouteLost : SpeakResult     // только PRIVATE_ONLY: маршрут перестал быть приватным, речь остановлена (8.4)
    data object Failed : SpeakResult        // ошибка синтеза до или во время речи, отказ аудиофокуса (8.8)
}
interface VoiceOutput {
    /** Возвращается после окончания речи. Уведомлений не показывает: запасной путь — в PromptOutput. */
    suspend fun speak(text: String, language: Language, route: OutputRoute): SpeakResult
    fun stop()
    fun readiness(language: Language): TtsReadiness
    val speaking: StateFlow<Boolean>        // только фактический звук речи; его читает RecognitionGate (8.2)
}
interface SpeechEngine {
    val fragments: Flow<String>          // непустые фрагменты (7.2)
    val rms: Flow<Float>
    val status: StateFlow<SpeechStatus>  // ACTIVE, PAUSED, UNAVAILABLE_LANGUAGE, TEMPORARILY_UNAVAILABLE, MIC_BUSY
    fun start(language: Language)
    fun pause()
    fun stop()
}
```

`:speech`:

- `OnDeviceSpeechEngine` выбирает распознаватель по версии Android: на API 33+ и на API 31–32 при `SpeechRecognizer.isOnDeviceRecognitionAvailable(context)` — `createOnDeviceSpeechRecognizer` (API 31); иначе (в том числе всегда на API 30) обычный `SpeechRecognizer.createSpeechRecognizer` с `EXTRA_PREFER_OFFLINE = true` (7.8, 7.9, см. «Поддержка Android 11–12»). Язык через `EXTRA_LANGUAGE` (`uk-UA`, `ru-RU`, `en-US`), `EXTRA_PARTIAL_RESULTS = true`. Перезапуск ≤ 2 с после ошибки; счётчик подряд идущих неудач, при 3 — `TEMPORARILY_UNAVAILABLE` до конца сессии (7.5). Счётчик сбрасывается после успешного фрагмента.
- `RecognitionGate` подписан на `VoiceOutput.speaking`: на время речи вызывает `cancel()`, перезапуск через 500 мс после окончания (8.2).
- `LanguageSupportChecker` на API 33+ вызывает `checkRecognitionSupport` и проверяет `installedOnDeviceLanguages` (7.4); на API 30–32 (где `checkRecognitionSupport` недоступен) возвращает `SUPPORTED` без проверки, а ошибки распознавания обрабатываются правилами перезапуска 7.3/7.5 (7.10, см. «Поддержка Android 11–12»).
- `TtsVoiceOutput` — `TextToSpeech` с `AudioAttributes(USAGE_ASSISTANT, CONTENT_TYPE_SPEECH)`; инициализация до 5 с, после отказа или тайм-аута `readiness = UNAVAILABLE` до следующего запуска или смены языка (8.7); громкость через `KEY_PARAM_VOLUME`, скорость через `setSpeechRate` (8.5). Аудиофокус `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`; при временной потере фокуса речь останавливается, запоминается позиция из `onRangeStart`, после возврата фокуса остаток произносится заново не позднее 2 с (5.9); для `PRIVATE_ONLY` перед продолжением маршрут проверяется снова, и при неприватном маршруте возвращается `RouteLost`. Окончательная потеря фокуса или отказ в фокусе — `Failed`. Уведомлений `TtsVoiceOutput` больше не показывает: это делает `PrivatePromptOutput` через `SilentPromptNotifier`. `onPrivateRouteLost()` останавливает только речь `PRIVATE_ONLY`; речь `ANY` (вечер) отключение наушников не прерывает (Д9). Ожидание инициализации до 1 с применяется только к `ANY`; для `PRIVATE_ONLY` неготовый движок означает тихое уведомление сразу (8.9).
- `AudioRouteMonitor` (роль `PrivateAudioRoute`): список подключённых выводов из `AudioManager.getDevices(GET_DEVICES_OUTPUTS)` и `AudioDeviceCallback`; фактический маршрут из `getAudioDevicesForAttributes(USAGE_ASSISTANT)`; `AudioDeviceKinds.kind(type)` переводит константы `AudioDeviceInfo` в `OutputKind`; итог — `StateFlow<RouteState>` по `AudioOutputClassifier` (конфликт 8). Переход `Private → NotPrivate`, `onAudioDevicesRemoved` и `ACTION_AUDIO_BECOMING_NOISY` вызывают `onPrivateRouteLost` (8.4). Новое подключённое устройство с `NeedsAnswer` один раз за подключение передаётся `AudioDeviceQuestionNotifier` (`:app`). Звонок (`MODE_IN_CALL`, `MODE_IN_COMMUNICATION`) определяется без `READ_PHONE_STATE`: на API 31+ через `AudioManager.addOnModeChangedListener`, на API 30 — опросом `AudioManager.getMode()` раз в секунду во время Активной_сессии (5.8, см. «Поддержка Android 11–12»). На API 33+ фактический маршрут берётся из `getAudioDevicesForAttributes`; на API 30–32 итог считает `AudioOutputClassifier.routeFromConnected` по подключённым выходам (8.3).
- `AndroidSilentPromptNotifier` — реализация `SilentPromptNotifier` (заменяет `AndroidFallbackNotifier`). Читает `AudioManager.getRingerMode()`, `NotificationManager.getCurrentInterruptionFilter()` и `LockStateMonitor.locked`, строит уведомление по `PromptNotificationSpec` из `SilentPromptPolicy`, публикует его в канал `prompts` или `prompts_quiet` и передаёт события блокировки в `PromptNotificationTracker` (конфликты 9 и 10). У каждой Подсказки свой id в диапазоне канала и общий `setGroup("prompts")`. Возвращает `false`, если уведомления запрещены или канал отключён.
- `PromptChannels.ensure(context)` создаёт оба канала до первой публикации; вызывается из `SensorService.onCreate`. Константа вибрации — `PROMPT_VIBRATION_MS = 300` (в пределах 200–500 мс, 8.9); прежняя `AndroidFallbackNotifier.applyFallbackVibration` заменяется этой функцией.
- `LockStateMonitor` — `StateFlow<Boolean> locked` = `KeyguardManager.isKeyguardLocked() || !PowerManager.isInteractive()`; динамические приёмники `ACTION_SCREEN_OFF`, `ACTION_SCREEN_ON`, `ACTION_USER_PRESENT`, регистрируются на время Активной_сессии и пока есть активные уведомления Подсказок.

### Доставка дневной Подсказки (`:core speech/`)

Контракт Voice_Output для Подсказок и фраз красного Уровня. Решение «речь или Тихое_уведомление_подсказки» принимается в чистом Kotlin и проверяется PBT с фейками.

```kotlin
// :core speech/PromptOutput.kt
enum class DeliveryMode { SPOKEN, SILENT_NOTIFICATION }
enum class SilentReason { NO_PRIVATE_ROUTE, VOLUME_ZERO, TTS_NOT_READY, TTS_UNAVAILABLE, TTS_ERROR, ROUTE_LOST }
sealed interface DeliveryResult {
    data class Spoken(val at: Timestamp) : DeliveryResult                                   // речь завершена
    data class SilentNotification(val at: Timestamp, val reason: SilentReason) : DeliveryResult  // уведомление опубликовано
    data object NotDelivered : DeliveryResult                                               // ни речь, ни уведомление (10.13)
}
val DeliveryResult.mode: DeliveryMode? get() = when (this) {
    is DeliveryResult.Spoken -> DeliveryMode.SPOKEN
    is DeliveryResult.SilentNotification -> DeliveryMode.SILENT_NOTIFICATION
    DeliveryResult.NotDelivered -> null
}
interface PromptOutput {
    /** Возвращается после окончания речи или публикации тихого уведомления. Повторной речи не бывает. */
    suspend fun deliver(text: String, language: Language): DeliveryResult
}

sealed interface DeliveryDecision { data object Speak : DeliveryDecision; data class Silent(val reason: SilentReason) : DeliveryDecision }
object DeliveryPolicy {
    /** Speak ⇔ route is Private ∧ volume > 0 ∧ readiness == READY (8.1, 8.7, 8.9). */
    fun decide(route: RouteState, volumePercent: Int, readiness: TtsReadiness): DeliveryDecision
}

// :core speech/PrivatePromptOutput.kt
class PrivatePromptOutput(
    private val voice: VoiceOutput,
    private val route: () -> RouteState,
    private val volumePercent: () -> Int,
    private val silent: SilentPromptNotifier,
    private val clock: Clock,
) : PromptOutput {
    /**
     * Silent(reason) → silent.show(text) сразу, речь не запускается (8.7, 8.9).
     * Speak → voice.speak(text, language, PRIVATE_ONLY):
     *   Completed → Spoken; RouteLost → SilentNotification(ROUTE_LOST) (8.4); Failed → SilentNotification(TTS_ERROR) (8.8);
     *   NotStarted → NotDelivered (10.13).
     * silent.show(...) == false → NotDelivered.
     */
    override suspend fun deliver(text: String, language: Language): DeliveryResult
}
fun interface SilentPromptNotifier { suspend fun show(text: String, language: Language): Boolean }
```

```kotlin
// :core speech/AudioOutputClassifier.kt — решение О10 (конфликт 8)
enum class OutputKind {
    WIRED_HEADPHONES, WIRED_HEADSET, USB_HEADSET, BLE_HEADSET, HEARING_AID,   // приватные по типу
    BLUETOOTH_CLASSIC, USB_OTHER,                                            // нужен ответ Пользователя
    BUILTIN_SPEAKER, BUILTIN_EARPIECE, BLE_SPEAKER, BLE_BROADCAST, OTHER,    // не приватные по типу
}
@JvmInline value class DeviceKey(val sha256Hex: String)                      // SHA-256("тип|адрес|имя")
data class OutputDevice(val kind: OutputKind, val key: DeviceKey, val displayName: String)
enum class DeviceAnswer { PRIVATE, NOT_PRIVATE }
enum class DeviceClass { PRIVATE, NOT_PRIVATE, NEEDS_ANSWER }
sealed interface RouteState {
    data class Private(val devices: List<OutputDevice>) : RouteState
    data class NotPrivate(val needsAnswer: List<OutputDevice>) : RouteState
}
object AudioOutputClassifier {
    fun classify(device: OutputDevice, answers: Map<DeviceKey, DeviceAnswer>): DeviceClass
    /** API 33+: Private ⇔ список фактического маршрута не пуст и каждое устройство классифицировано PRIVATE (8.3). */
    fun route(routeDevices: List<OutputDevice>, answers: Map<DeviceKey, DeviceAnswer>): RouteState
    /**
     * API 30–32: фактический маршрут недоступен. Private ⇔ среди подключённых выходов есть хотя бы один PRIVATE
     * и ни один другой внешний выход (любой, кроме встроенного динамика и слухового динамика телефона) не является
     * NOT_PRIVATE или NEEDS_ANSWER. Встроенный динамик и слуховой динамик телефона игнорируются и приватными не бывают (8.3, Д14).
     */
    fun routeFromConnected(connectedOutputs: List<OutputDevice>, answers: Map<DeviceKey, DeviceAnswer>): RouteState
}
interface AudioDeviceAnswers {                                                // :data, DataStore
    val answers: StateFlow<Map<DeviceKey, DeviceAnswer>>
    suspend fun set(key: DeviceKey, displayName: String, answer: DeviceAnswer)  // из вопроса или из настроек
    suspend fun forget(key: DeviceKey)
}
```

```kotlin
// :core speech/SilentPromptPolicy.kt, PromptNotificationTracker.kt — решения О12 и 8.10, 8.13 (конфликты 9, 10)
enum class RingerMode { NORMAL, VIBRATE, SILENT }
data class DeviceAlertState(val locked: Boolean, val ringer: RingerMode, val dndActive: Boolean)
enum class PromptChannel { PROMPTS, PROMPTS_QUIET }
data class PromptNotificationSpec(
    val channel: PromptChannel,
    val title: String,          // нейтральный заголовок на Выбранном_языке («Подсказка от Спутника»)
    val text: String?,          // null, пока locked (8.11)
    val publicTitle: String,    // публичная версия: тот же нейтральный заголовок, без текста
    val alert: Boolean,         // false при перепубликации: setOnlyAlertOnce, без повторного звука и вибрации
)
object SilentPromptPolicy {
    /** channel = PROMPTS ⇔ ringer == NORMAL ∧ ¬dndActive; text = promptText ⇔ ¬locked. */
    fun spec(promptText: String, neutralTitle: String, state: DeviceAlertState, alert: Boolean): PromptNotificationSpec
}
data class NotifyEffect(val id: Int, val spec: PromptNotificationSpec)
class PromptNotificationTracker(private val neutralTitle: () -> String) {
    fun onPost(text: String, state: DeviceAlertState): NotifyEffect                              // новый id, alert = true
    /** Смена блокировки: перепубликация каждого ещё активного id с alert = false (8.11, 8.14). */
    fun onLockChanged(state: DeviceAlertState, activeIds: Set<Int>): List<NotifyEffect>
}
```

Правила доставки:

- Дневные Подсказки всех Уровней, включая Статическую_подсказку красного Уровня, идут только через `PromptOutput.deliver` (8.1–8.4, 8.7–8.9). `RiskAgent` и `EscalationManager` не вызывают `VoiceOutput` с `ANY`.
- Фразы поддержки красного Уровня (18.8) и голосовое предложение связаться с Куратором на оранжевом Уровне (18.3) — `voice.speak(…, PRIVATE_ONLY)` только при `RouteState.Private`. Без приватного маршрута или при `RouteLost` фраза поддержки показывается текстом на экране помощи через `HelpUi.showSupportPhrase` без звука (18.14), а предложение связаться — текстом в уведомлении с Кнопкой_звонка «Куратор» через `HelpUi.showOrangeOffer` (18.3). В `SilentPromptNotifier` эти фразы не уходят, чтобы не было повторных звуковых сигналов.
- Вечерний диалог использует `voice.speak(…, ANY)` (5.7, Д9).
- `RecognitionGate` подписан на `VoiceOutput.speaking` и не знает о тихом пути, поэтому приём аудио останавливается только при речи (8.2, 8.12).

### Датчики (`:sensors`)

```kotlin
class SensorService : LifecycleService() {
    // Действия Intent: START, PAUSE, PAUSE_FOR(minutes), RESUME, STOP, INDICATOR_DISMISSED
    // 1) startForeground(indicator, CAMERA|MICROPHONE) — до захвата (4.2)
    // 2) исполняет эффекты SessionStateMachine
}
class FaceAnonymizer internal constructor(private val detector: FaceDetector, private val pixelator: Pixelator) {
    /** Единственное место, где доступен ImageProxy. ImageProxy закрывается сразу после копирования в Bitmap. */
    suspend fun anonymize(image: ImageProxy): AnonymizedFrame?    // null — сбой или > 500 мс (6.3)
}
class AnonymizedFrame internal constructor(val bitmap: Bitmap, val capturedAt: Long) : AutoCloseable {
    override fun close()   // recycle(); вызывается ≤ 1 с после анализа (6.5)
}
class ImageLabelSignSource(private val labeler: ImageLabeler, private val mapper: ImageLabelMapper) {
    suspend fun detect(frame: AnonymizedFrame): Set<SignId>
}
class FrameThrottle(var targetFps: Int = 2)   // 1 к/с при заряде < 15 %, возврат при ≥ 20 % или зарядке (5.6)
```

Конструктор `AnonymizedFrame` объявлен `internal`, поэтому никакой модуль, кроме `:sensors`, не может создать «анонимизированный» кадр из сырого (6.2). `FaceDetectorOptions`: `PERFORMANCE_MODE_FAST`, `setMinFaceSize`, без landmarks, без classification, без contours, без tracking (6.10). Области лиц меньше 32×32 пикселей игнорируются по условию 6.1, но детектор настроен на минимальный размер с запасом.

```kotlin
// :core privacy/Pixelator.kt — чистая логика для PBT
data class FaceBox(val left: Int, val top: Int, val width: Int, val height: Int)
class Pixelator(private val blocksAcross: Int = 6) {
    /** Расширяет рамку на 20 % по ширине и высоте с обрезкой по краям кадра. */
    fun expand(box: FaceBox, frameW: Int, frameH: Int): FaceBox
    /** Заполняет каждый блок средним цветом; изменяет pixels на месте. */
    fun pixelate(pixels: IntArray, frameW: Int, frameH: Int, region: FaceBox)
}
```

Шесть блоков по ширине лица убирают черты, по которым работает детектор. Необратимость (6.4) проверяется инструментальным тестом с ML Kit на устройстве.

Камера: `ImageAnalysis` с `STRATEGY_KEEP_ONLY_LATEST`, привязка к `LifecycleService`. Повтор подключения каждые 60 с при занятой камере (5.4) через `CameraX` `CameraState` и таймер. Батарея — `ACTION_BATTERY_CHANGED`.

### Response_Filter и проверка формата

```kotlin
// :core filter
enum class TextType { PROMPT, QUESTION, ANSWER, RECOMMENDATION }
sealed interface Violation {
    data class Forbidden(val category: ForbiddenCategory, val phrase: String) : Violation
    data class UnknownPhone(val digits: String) : Violation
    data class WrongLanguage(val detected: Language?) : Violation
    data object MissingAssumptionMarker : Violation
    data object Timeout : Violation
}
sealed interface FilterResult { data object Pass : FilterResult; data class Reject(val violation: Violation) : FilterResult }

data class FilterInput(
    val text: String,
    val type: TextType,
    val language: Language,
    val fromLlm: Boolean,
    val requireAssumptionMarker: Boolean,   // 11.1: тексты LLM по жёлтому/оранжевому/красному и вечерние о Сценарии
)

class ResponseFilter(
    private val packs: Map<Language, LanguagePack>,
    private val detector: LanguageDetector,
    private val allowedPhones: () -> Set<String>,     // нормализованные цифры: помощь + Куратор + Доверенное_лицо
) {
    fun check(input: FilterInput): FilterResult                       // чистая, синхронная
    suspend fun checkWithin(input: FilterInput, budget: Duration = 300.milliseconds): FilterResult  // Timeout → Reject (17.8)
}

class PhoneNumberScanner { fun scan(text: String): List<String> }   // группы ≥ 3 цифр с разделителями «+ - ( ) пробел»

interface LanguageDetector { fun detect(text: String): Language? }   // null — не определён
class HeuristicLanguageDetector(packs: Map<Language, LanguagePack>) : LanguageDetector
```

`HeuristicLanguageDetector` работает на устройстве и детерминирован: латиница → `en`; кириллица с буквами `і ї є ґ` → `uk`; с `ы э ё ъ` → `ru`; иначе — по доле стоп-слов из `stopwords`. Если язык не определён (`null`), текст не отклоняется по 17.4: отклонение только при уверенно определённом другом языке. Это защищает от ложных отказов на коротких фразах.

```kotlin
data class FormatReport(val sentences: Int, val actions: List<String>, val supports: List<String>) {
    val ok: Boolean get() = sentences <= 2 && actions.size == 1 && supports.size <= 1
}
class FormatChecker(private val packs: Map<Language, LanguagePack>) {
    fun checkPrompt(text: String, language: Language): FormatReport            // 23.1
    fun checkRecommendation(text: String, language: Language, situationTerms: List<String>?): Boolean  // 13.3
    fun containsAction(text: String, language: Language): Boolean              // 12.6
}
object SentenceSplitter { fun count(text: String): Int }   // «.», «!», «?» или конец текста; многоточие = один конец
```

Действия считаются по леммам: «уйди» и «уйдите» относятся к одной лемме `уйти`, повтор одной леммы — одно действие.

### Клиент языковой модели

```kotlin
// :core llm/LlmPayload.kt — разрешённый перечень полей (16.5). Других полей нет.
@Serializable
data class LlmPayload(
    val task: LlmTask,
    val scenarioId: String? = null,
    val scenarioName: String? = null,
    val level: Level? = null,
    val signLabels: List<String> = emptyList(),
    val timeOfDay: String? = null,            // "ЧЧ:ММ"
    val language: String,
    val addressForm: AddressForm,
    val rules: CommunicationRules,            // правила 11.3 + Список_действий и Список_опор
    val userText: String? = null,             // собственный текст из текущего вечернего диалога
    val historySummary: String? = null,       // Сводка_истории ≤ 2000 символов
    val agenda: List<AgendaItemPayload> = emptyList(),   // id/название/Уровень/метки/ЧЧ:ММ — поля из того же перечня
    val eveningStage: Int? = null,            // номер этапа — служебное поле протокола
)
@Serializable data class AgendaItemPayload(val scenarioId: String, val scenarioName: String, val level: Level, val signLabels: List<String>, val timeOfDay: String)
@Serializable data class CommunicationRules(val maxSentences: Int = 2, val actions: List<String>, val supports: List<String>, val requireAssumption: Boolean, val forbidAccusations: Boolean = true)
enum class LlmTask { DAYTIME_PROMPT, EVENING_TURN, SITUATION_ANALYSIS, PLAN_TOMORROW }

sealed interface LlmResult<out T> {
    data class Ok<T>(val value: T) : LlmResult<T>
    data class BaseModeRequired(val reason: BaseModeReason) : LlmResult<Nothing>
}
enum class BaseModeReason { NO_KEY, NO_CONSENT, NO_NETWORK, KEY_INVALID, TIMEOUT, HTTP_ERROR, NETWORK_ERROR, BAD_FORMAT }

data class DaytimeReply(val text: String)
data class EveningTurnReply(val kind: TurnKind, val text: String, val isLegalQuestion: Boolean, val dangerSignal: Boolean, val aboutScenario: Boolean)
enum class TurnKind { QUESTION, POSITIVE, REMARK, ANSWER }
data class SituationReply(val advice: String, val dangerSignal: Boolean, val isLegalQuestion: Boolean)
data class PlanReply(val recommendations: List<PlannedRecommendation>, val callRole: ContactRole, val avoid: List<String>)
data class PlannedRecommendation(val text: String, val scenarioId: String?)

interface LlmClient {
    val mode: StateFlow<LlmMode>      // ONLINE, BASE_MODE(reason) — для статуса в настройках (16.4)
    suspend fun daytimePrompt(payload: LlmPayload): LlmResult<DaytimeReply>        // тайм-аут 3 с
    suspend fun eveningTurn(payload: LlmPayload): LlmResult<EveningTurnReply>      // 10 с
    suspend fun analyzeSituation(payload: LlmPayload): LlmResult<SituationReply>   // 10 с
    suspend fun planTomorrow(payload: LlmPayload): LlmResult<PlanReply>            // 10 с
}

class LlmRequestBuilder(private val packs: Map<Language, LanguagePack>) {
    fun daytime(match: Match, signs: Set<SignId>, ctx: DialogueContext, at: Timestamp): LlmPayload
    fun eveningTurn(stage: Stage, agenda: List<AgendaItem>, userText: String?, summary: String?, ctx: DialogueContext): LlmPayload
    fun situation(userText: String, summary: String?, ctx: DialogueContext): LlmPayload
    fun plan(agenda: List<AgendaItem>, answers: String, summary: String?, ctx: DialogueContext): LlmPayload
}
```

Реализации:

- `DisabledLlmClient` (`:core`) — всегда `BaseModeRequired(reason)`.
- `FakeLlmClient` (`:core` testFixtures) — программируемые ответы, задержки и ошибки; журнал полученных `LlmPayload`.
- `OpenAiLlmClient` (`:llm`) — проверяет ключ, `Согласие_на_OpenAI` и `ConnectivityManager` до запроса (16.4). Запрос — `POST https://api.openai.com/v1/chat/completions`, `model` из настроек (16.10), `store: false`, `temperature: 0.3`, `response_format: {"type":"json_schema", "json_schema": {..., "strict": true}}`. Сообщения: `system` — шаблон задачи, `user` — `Json.encodeToString(LlmPayload)`. Тайм-аут `withTimeout` + `OkHttpClient.callTimeout`. HTTP 401 → `KEY_INVALID`, ключ помечается недействительным, одно сообщение Пользователю (16.9). Повторных запросов нет (16.6). Ответ разбирается в DTO; ошибка разбора → `BAD_FORMAT`. Затем результат проходит `ResponseFilter` и проверку формата в вызывающем компоненте (16.7).
- `LlmClientSelector` (`:llm`) — отдаёт `OpenAiLlmClient` или `DisabledLlmClient` по наличию ключа и согласия; изменение применяется к запросам, начатым позже чем через 1 с (1.13).

`OpenAiTransport` — единственное место, знающее формат API OpenAI. Переход на Responses API затрагивает только его.

### Шаблоны системных промптов

Шаблоны лежат в `:core` `PromptTemplates.kt` на английском (точнее соблюдаются моделью), язык ответа задаётся полем `language`. Общий блок правил включается во все четыре шаблона:

```text
COMMON RULES (from the Companion ethics document, sections 0 and 4):
- You are a calm, respectful mentor, never a guard. Address the user with the form given in addressForm
  ("INFORMAL" = ты/ти, "FORMAL" = ви/вы; for English use plain "you").
- Reply ONLY in the language given in `language`.
- Use tentative language ("it seems", "perhaps"; use the assumption markers of the language). Never accuse.
- You are not a lawyer. Never give legal guarantees, never promise outcomes, never assess legality.
  For legal questions set isLegalQuestion=true and do not answer them.
- Never advise hiding anything from supervision, lying, destroying items, avoiding checks or appointments.
- You do not decide punishment and never state what punishment will follow.
- Never diagnose addiction or mental disorders.
- Never output phone numbers.
- If the text mentions harm to self or others, set dangerSignal=true and keep text to one calm sentence.
- Allowed safe actions: {rules.actions}. Allowed supports (whom to call): {rules.supports}.
```

1. **DAYTIME_PROMPT** (`json_schema`: `{ "text": string }`):

```text
TASK: Write one short spoken prompt for the scenario {scenarioId} "{scenarioName}" (level {level})
observed at {timeOfDay} with possible signs: {signLabels}.
Formula: name the situation or feeling tentatively; offer exactly ONE safe action from the allowed list;
optionally ONE support from the allowed list; at most 2 sentences; optionally mention we will talk tonight.
For GREEN level: praise the success using warm words, no request to contact anyone.
```

2. **EVENING_TURN** (`{ "kind": "QUESTION|POSITIVE|REMARK|ANSWER", "text": string, "isLegalQuestion": bool, "dangerSignal": bool, "aboutScenario": bool }`):

```text
TASK: You lead an evening review of the day, stage {eveningStage} of 6:
1 day rating, 2 what went well (start with the good, name successes from agenda), 3 difficult moments
(for each agenda item: situation, feeling, what was done, what could be different), 4 user's questions,
5 plan, 6 summary. Use motivational interviewing: open questions (not answerable by yes/no),
reflect what the user said, support autonomy, ask "what matters to you now?" at stage 2 or 3.
Answer user questions ONLY from the agenda and historySummary; if the answer is not there, say so and
suggest discussing it with the curator or a trusted person. Mention recurring patterns tentatively.
Prefer POSITIVE turns; a REMARK is a gentle note on what could be done differently.
```

3. **SITUATION_ANALYSIS** (`{ "advice": string, "dangerSignal": bool, "isLegalQuestion": bool }`):

```text
TASK: The user described an act or situation in userText. Reflect it without judgement, then give
advice of at most 3 sentences containing at least one safe action from the allowed list and,
if useful, one support. Use historySummary for context only.
```

4. **PLAN_TOMORROW** (`{ "recommendations": [{ "text": string, "scenarioId": string|null }], "callRole": "CURATOR|TRUSTED_PERSON", "avoid": [string] }`):

```text
TASK: Make a plan for tomorrow: 1 to 3 recommendations, each ONE action, 1–30 words, starting with an
imperative verb, naming the situation it refers to (use the scenario name from the agenda) and its scenarioId;
choose callRole; 0 to 3 short "avoid" items. Prioritise recurring patterns from historySummary.
```

### Escalation_Manager

```kotlin
// :core escalation
enum class ContactRole { CURATOR, TRUSTED_PERSON, HELPLINE, EMERGENCY }
data class HelpContacts(
    val curator: String?, val trustedPerson: String?,
    val helpline: VerifiedNumber?, val emergency: VerifiedNumber?,
)
data class VerifiedNumber(val number: String, val verifiedAt: LocalDate, val source: String)

enum class CuratorNotifyStatus { NOT_ENABLED, SENT, NOT_DELIVERED }
interface CuratorNotifier {
    val available: Boolean
    suspend fun notify(scenarioName: String, at: Timestamp): Boolean   // только факт красного Уровня, название, время (18.5)
}
interface CallLauncher { fun dial(role: ContactRole) }              // ACTION_DIAL с tel:
interface HelpUi {
    /** offerText ≠ null — предложение связаться текстом, когда оно не произнесено в Приватный_аудиовывод (18.3). */
    fun showOrangeOffer(buttons: Set<ContactRole>, offerText: String?)
    fun showRedHelp(buttons: Set<ContactRole>, curatorStatus: CuratorNotifyStatus?)
    /** Фраза поддержки текстом на экране помощи, без звука (18.14). */
    fun showSupportPhrase(text: String)
    fun showCuratorNotNotified()
    val userFeelsBetter: Flow<Unit>
    val dialedRoles: Flow<ContactRole>
}

class EscalationPolicy {
    /** Чистая функция: какие кнопки показать (18.4, 18.11, 18.13, ОД-решение 7). */
    fun buttons(level: Level, contacts: HelpContacts): Set<ContactRole>
    fun staleWarning(contacts: HelpContacts, today: LocalDate): Boolean   // > 180 дней (18.12)
}

class EscalationManager(
    private val policy: EscalationPolicy,
    private val notifier: CuratorNotifier,
    private val ui: HelpUi,
    private val voice: VoiceOutput,              // только PRIVATE_ONLY
    private val route: () -> RouteState,
    private val recorder: SessionRecorder,
    private val consent: () -> ConsentState,
    private val contacts: () -> HelpContacts,
    private val clock: Clock,
    private val scope: CoroutineScope,
) {
    suspend fun onRed(scenario: Scenario, ctx: DialogueContext)          // 18.4–18.8, 18.10, 18.14
    /** Зелёный/жёлтый: ничего; оранжевый: 18.3 — голосом при Private, иначе offerText в уведомлении. */
    suspend fun afterDelivered(match: Match, delivery: DeliveryMode, ctx: DialogueContext)
}

/** Одна фраза поддержки по расписанию 18.8: речь при приватном маршруте, иначе текст на экране помощи (18.14). */
sealed interface SupportPhraseOutcome { data object Spoken : SupportPhraseOutcome; data object ShownAsText : SupportPhraseOutcome }
```

`SupportPhraseScheduler` (18.8) считает показ текстом так же, как произнесение: не чаще одного раза в 60 с и не более 10 раз, пока Пользователь не нажмёт Кнопку_звонка или «Мне лучше». Если маршрут пропал посреди фразы (`RouteLost`), та же фраза сразу показывается текстом и повторно не произносится.

`NoOpCuratorNotifier` (`available = false`) поставляется по умолчанию (О2). Пока канал не реализован, переключатель Согласия_на_уведомление_куратора в настройках неактивен с пояснением «Канал уведомления не настроен». Если согласие включено, а отправка вернула `false`, статус `NOT_DELIVERED` и сообщение по 18.6.

### Вечерний диалог

```kotlin
// :core evening
enum class Stage(val number: Int) { RATING(1), WENT_WELL(2), DIFFICULT(3), QUESTIONS(4), PLAN(5), SUMMARY(6) }

data class AgendaItem(val scenarioId: ScenarioId, val scenarioName: String, val level: Level, val signLabels: List<String>, val at: Timestamp, val success: Boolean)

sealed interface DialogueInput {
    data class Rating(val raw: String) : DialogueInput            // голос или кнопка
    data class UserText(val text: String) : DialogueInput
    data object Skip : DialogueInput
    data object Finish : DialogueInput
    data object NotRecognized : DialogueInput                     // 12.15
    data class LlmTurn(val result: LlmResult<EveningTurnReply>) : DialogueInput
    data class LlmSituation(val result: LlmResult<SituationReply>) : DialogueInput
    data class LlmPlan(val result: LlmResult<PlanReply>) : DialogueInput
    data class SignChoice(val signed: Boolean?) : DialogueInput   // null — закрыл без выбора (21.4)
}
sealed interface DialogueEffect {
    data class ShowAgentTurn(val turn: Turn) : DialogueEffect
    data class RequestLlm(val payload: LlmPayload) : DialogueEffect
    data class Escalate(val scenario: ScenarioId) : DialogueEffect
    data class SavePlan(val plan: TomorrowPlan) : DialogueEffect
    data class AskSignature(val summary: DaySummary) : DialogueEffect
    data class SaveRecord(val record: EveningRecord) : DialogueEffect
    data object ShowRatingButtons : DialogueEffect
}

class EveningDialogueMachine(
    private val library: ScenarioLibrary,
    private val ctx: DialogueContext,
    private val filter: ResponseFilter,
    private val format: FormatChecker,
    private val legal: LegalRouter,
    private val danger: DangerSignalDetector,
    private val why: WhyExplainer,
    private val planBuilder: BasePlanBuilder,
    private val requests: LlmRequestBuilder,
    private val clock: Clock,
) {
    val state: EveningState
    fun start(input: EveningInput): List<DialogueEffect>
    fun handle(event: DialogueInput): List<DialogueEffect>
}
data class EveningInput(
    val todayRecords: List<SessionRecord>, val agenda: List<AgendaItem>,
    val patterns: List<Pattern>, val historySummary: String,
    val yesterdayDone: List<Recommendation>, val excluded: PlanExclusions, val llmAvailable: Boolean,
)

class FeedbackBalance {
    var positives: Int; var remarks: Int
    fun onPositive()
    /** Замечание допускается, только если positives ≥ 4 × (remarks + 1). */
    fun tryRemark(): Boolean
}
class LegalRouter(packs: Map<Language, LanguagePack>) {
    fun classify(text: String, language: Language): LegalKind?
    fun reply(kind: LegalKind, ctx: DialogueContext): String   // перенаправление к адвокату / «ИИ не решает вопросы наказания…»
}
class WhyExplainer { fun explain(trigger: TriggerEntry, scenario: Scenario, ctx: DialogueContext): String }   // 12.9, на устройстве
class SituationAdvisor(matcher: KeywordSignSource, scenarioMatcher: ScenarioMatcher) {
    fun baseAdvice(text: String, ctx: DialogueContext): String   // 12.7
}
```

Правила автомата:

- Этапы идут строго 1→6 (12.2). «Завершить диалог» на любом этапе даёт `SaveRecord` с уже состоявшейся частью (12.12).
- Каждая реплика агента проходит `ResponseFilter`; для реплик о Сценарии из LLM (`aboutScenario = true`) требуется маркер предположения (11.1). Отказ → Нейтральная_резервная_формулировка того же типа (11.2, 17.6).
- `REMARK` от LLM пропускается только при `FeedbackBalance.tryRemark()`; иначе отбрасывается до показа (11.5). Положительными откликами считаются: названные успехи этапа 2, отмеченное отсутствие срабатываний, реплики `POSITIVE`.
- Каждый ввод Пользователя сначала проверяется `DangerSignalDetector` (12.18), затем `LegalRouter` (11.6, 11.7, без вызова LLM), затем фразами «почему ты так сказал?» (12.9), и только потом уходит в LLM. Флаги `dangerSignal` и `isLegalQuestion` из ответа LLM обрабатываются так же.
- Этап 3: не более 5 срабатываний в хронологическом порядке, название и `ЧЧ:ММ`; паттерны (20.4) называются в предположительной форме шаблоном Базового_режима или LLM.
- В Базовом_режиме вопросы берутся из `eveningQuestions` Сценариев и `BaseModeTemplates`; в UI показывается отметка «базовый режим» (12.17).

### Вечернее напоминание

Вся логика напоминания — чистый автомат `ReminderPolicy` в `:core`. Android-часть только исполняет эффекты.

```kotlin
// :core reminder/ReminderState.kt
data class ReminderKey(val day: LocalDate, val ordinal: Int)      // сутки D исходного времени + номер показа 1..3

sealed interface ReminderState {
    val day: LocalDate
    data class Scheduled(override val day: LocalDate, val firstAt: Instant) : ReminderState
    data class Shown(override val day: LocalDate, val ordinal: Int, val shownAt: Instant, val snoozeOffered: Boolean) : ReminderState
    data class Snoozed(override val day: LocalDate, val snoozesUsed: Int, val nextAt: Instant) : ReminderState   // 1..2
    data class Started(override val day: LocalDate, val at: Instant) : ReminderState
    data class Missed(override val day: LocalDate, val at: Instant, val reason: MissReason) : ReminderState
}
enum class MissReason { DISMISSED_WITHOUT_SNOOZE, DISMISSED_FINAL, NOT_STARTED_BY_DEADLINE }

sealed interface ReminderEvent {
    data class Fire(val key: ReminderKey) : ReminderEvent          // от AlarmManager или таймера Sensor_Service
    data object Snooze : ReminderEvent                             // «Отложить на 1 час»
    data object Dismiss : ReminderEvent                            // уведомление смахнуто (deleteIntent)
    data object DialogueStarted : ReminderEvent                    // «Начать», нажатие на уведомление или запуск вечера из приложения
    data object DeadlineReached : ReminderEvent
}
sealed interface ReminderEffect {
    data class ScheduleAlarm(val key: ReminderKey, val at: Instant) : ReminderEffect
    data class CancelAlarm(val key: ReminderKey) : ReminderEffect
    data class ShowNotification(val key: ReminderKey, val snoozeAllowed: Boolean) : ReminderEffect
    data class CancelNotification(val key: ReminderKey) : ReminderEffect
    data class ScheduleDeadline(val day: LocalDate, val at: Instant) : ReminderEffect
    data class Log(val entry: ReminderLogEntry) : ReminderEffect
}

// :core reminder/ReminderPolicy.kt
object ReminderPolicy {
    const val MAX_SNOOZES = 2                    // 12.20
    val SNOOZE: Duration = 60.minutes            // 12.19
    val DEFAULT_TIME: LocalTime = LocalTime.of(21, 0)

    /**
     * Время первого показа суток D: D + time в зоне zone. Несуществующее время (переход на летнее)
     * сдвигается вперёд на длину разрыва, неоднозначное (переход на зимнее) берёт более ранний сдвиг —
     * правила ZonedDateTime.of.
     */
    fun firstFireAt(day: LocalDate, time: LocalTime, zone: ZoneId): Instant

    /** Какие сутки планировать сейчас: сегодня, если firstFireAt ещё впереди и итога нет, иначе завтра. */
    fun dayToPlan(now: Instant, time: LocalTime, zone: ZoneId, log: ReminderLog?): LocalDate

    /**
     * Срок итога «не начат» (12.21): 23:59 суток D; если ожидается отложенное напоминание суток D позже 23:59 —
     * время его показа + SNOOZE.
     */
    fun deadline(state: ReminderState, zone: ZoneId): Instant?

    /**
     * Чистый переход. Правила:
     * - Fire(key) принимается, только если key — ожидаемый следующий показ этого состояния; иначе пустой список
     *   эффектов (защита от дублей и устаревших будильников).
     * - ShowNotification.snoozeAllowed = (ordinal ≤ MAX_SNOOZES).
     * - Snooze принимается только в Shown со snoozeOffered = true; nextAt = now + SNOOZE.
     * - Started и Missed — конечные состояния: любые события дают пустой список эффектов.
     * - Каждый переход в Shown, Snoozed, Started, Missed выдаёт ровно один эффект Log.
     */
    fun reduce(state: ReminderState, event: ReminderEvent, now: Instant, zone: ZoneId): Pair<ReminderState, List<ReminderEffect>>
}
```

Номер показа n связан с числом отложений: показ n+1 возможен только после n-го отложения. Поэтому время показа n+1 равно моменту нажатия n-го «Отложить» плюс 60 минут (12.19). Если Пользователь нажимает «Отложить» сразу при показе, показы идут в моменты `firstAt + 60 мин × (n − 1)`; в общем случае это нижняя граница.

```kotlin
// :core reminder/ReminderLog.kt — Журнал_напоминаний за сутки D (12.21). Не входит в Запись_сессии.
@Serializable
data class ReminderLog(
    val day: LocalDate,
    val zoneId: String,
    val scheduledAt: Timestamp,                 // исходное время первого показа
    val shows: List<ReminderShow>,              // по возрастанию ordinal
    val snoozes: List<Timestamp>,               // 0..2
    val outcome: ReminderOutcome?,              // null — сутки ещё не завершены
    val outcomeAt: Timestamp?,
    val missReason: MissReason?,
)
@Serializable data class ReminderShow(val ordinal: Int, val at: Timestamp, val snoozeOffered: Boolean)
enum class ReminderOutcome { STARTED, MISSED }   // «начат» / «пропущен»
sealed interface ReminderLogEntry {
    data class Shown(val show: ReminderShow) : ReminderLogEntry
    data class Snoozed(val at: Timestamp) : ReminderLogEntry
    data class Outcome(val outcome: ReminderOutcome, val at: Timestamp, val reason: MissReason?) : ReminderLogEntry
}
object ReminderLogs {
    fun apply(log: ReminderLog, entry: ReminderLogEntry): ReminderLog
    fun stateOf(log: ReminderLog, zone: ZoneId): ReminderState      // восстановление состояния после перезапуска процесса
}

// :core reminder/ReminderLogStore.kt
interface ReminderLogStore {
    /** Атомарно: true, если показ (day, ordinal) ещё не занят; повторный вызов с тем же ключом — false (12.25). */
    suspend fun claimShow(key: ReminderKey): Boolean
    suspend fun get(day: LocalDate): ReminderLog?
    suspend fun upsert(log: ReminderLog)
    suspend fun deleteOlderThan(cutoff: LocalDate): Int   // срок хранения 15.8
    suspend fun deleteAll()                               // 15.6
}

// :core reminder/ReminderController.kt — оркестрация без Android: состояние + журнал + эффекты
interface ReminderEffects { suspend fun execute(effects: List<ReminderEffect>) }
class ReminderController(
    private val store: ReminderLogStore,
    private val effects: ReminderEffects,
    private val settings: () -> ReminderSettings,     // время, зона
    private val clock: Clock,
) {
    private val mutex = Mutex()                       // все события обрабатываются последовательно
    val nextPlanned: StateFlow<ReminderKeyAt?>        // для таймера Sensor_Service
    suspend fun replan()                              // запуск процесса, смена пояса/времени/разрешения/настройки
    suspend fun fire(key: ReminderKey)                // claimShow → reduce → эффекты
    suspend fun onSnooze(key: ReminderKey)
    suspend fun onDismiss(key: ReminderKey)
    suspend fun onDialogueStarted()                   // 12.22
    suspend fun onDeadline(day: LocalDate)
}
data class ReminderSettings(val time: LocalTime = ReminderPolicy.DEFAULT_TIME, val zone: ZoneId)
data class ReminderKeyAt(val key: ReminderKey, val at: Instant)
```

Смена Времени_вечернего_диалога в настройках применяется к суткам, напоминание которых ещё не показано: `replan()` отменяет старый будильник и ставит новый. Если первое напоминание суток уже показано, новое время действует со следующих суток.

Android-часть (`:app/reminder`):

- `EveningReminderScheduler` — реализация эффектов `ScheduleAlarm`, `CancelAlarm`, `ScheduleDeadline`. Если `canScheduleExactAlarms()`, вызывается `setExactAndAllowWhileIdle(RTC_WAKEUP, at, pi)`, иначе `setAndAllowWhileIdle` (12.24). `PendingIntent.getBroadcast` явный, `FLAG_IMMUTABLE`, `requestCode` по типу будильника (показ или срок), extras — дата D и номер. Одновременно ожидается не больше одного будильника показа и одного будильника срока.
- `ReminderReceiver` — действия `ALARM_FIRED`, `DEADLINE`, `SNOOZE`, `DISMISSED`, а также `TIMEZONE_CHANGED`, `TIME_SET`, `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` → `replan()`. Работа с хранилищем идёт через `goAsync()` и корутину с тайм-аутом 9 с.
- `ReminderNotifier` — канал `evening_reminder` (`IMPORTANCE_HIGH`, `CATEGORY_REMINDER`), уведомление смахиваемое, `deleteIntent` → `DISMISSED`. Кнопка «Начать» и нажатие на уведомление — `PendingIntent.getActivity` прямо на `MainActivity` с маршрутом вечернего диалога: начиная с Android 12 запуск Activity из BroadcastReceiver после нажатия на уведомление (trampoline) запрещён. Кнопка «Отложить на 1 час» — broadcast `SNOOZE`, показывается только при `snoozeAllowed` (12.20).
- `CompanionApplication.onCreate` вызывает `ReminderController.replan()` при каждом запуске процесса.
- `SensorService` подписан на `ReminderController.nextPlanned` и во время Активной_сессии ждёт `delay(at − now)`, затем вызывает `fire(key)` (12.25). Отдельного разрешения не нужно: сервис переднего плана уже работает.
- Экран пояснения `ExactAlarmRationaleScreen` показывается при первой настройке напоминания, если `canScheduleExactAlarms() == false`, и открывает `Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM` (12.23). После возврата вызывается `replan()`.

### План на завтра

```kotlin
// :core plan
data class Recommendation(val id: String, val text: String, val scenarioId: ScenarioId?)   // id = SHA-256(язык + нормализованный текст), стабилен между днями
data class TomorrowPlan(val recommendations: List<Recommendation>, val callRole: ContactRole, val avoid: List<String>, val source: TextSource)
data class PlanExclusions(val notSuitable: Map<String, Instant>) {
    fun isExcluded(recId: String, now: Instant): Boolean   // < 168 ч с отметки (13.6)
}
class RecommendationChecker(private val format: FormatChecker) {
    fun check(rec: PlannedRecommendation, ctx: DialogueContext, firedNonGreen: List<Scenario>): Boolean   // 13.3
}
sealed interface PlanOutcome { data class Plan(val plan: TomorrowPlan) : PlanOutcome; data object NoRecommendations : PlanOutcome }
class BasePlanBuilder {
    /**
     * Детерминированный план (13.2, 13.8): Безопасные_действия различных Сценариев дня с Уровнем > зелёного,
     * порядок: есть паттерн → Уровень по убыванию → id; не более 3; исключённые отметкой «не подходит» пропускаются.
     * Текст рекомендации: "{safeAction} ({название сценария в нижнем регистре})".
     * Нет срабатываний выше зелёного → 1 общая поддерживающая рекомендация из шаблонов.
     * Все кандидаты исключены → NoRecommendations (13.9).
     */
    fun build(fired: List<Match>, patterns: Set<ScenarioId>, excluded: PlanExclusions, callRole: ContactRole, ctx: DialogueContext, now: Instant): PlanOutcome
}
class HomePlanSelector {
    /** Что показать на главном экране сейчас (13.5): план вчерашнего диалога после 00:00 до 23:59 или до следующего диалога. */
    fun visible(lastEvening: EveningRecord?, now: Timestamp, nextEveningFinished: Boolean): HomePlanView?
}
```

Контакт «кому позвонить» в Базовом_режиме: Куратор, если задан, иначе Доверенное_лицо.

### История и паттерны

```kotlin
// :core history
data class Pattern(val scenarioId: ScenarioId, val countLast7Days: Int)
data class HistoryStats(
    val perScenario: Map<ScenarioId, Int>,
    val perDayPart: Map<DayPart, Int>,       // 00–05, 06–11, 12–17, 18–23
    val perWeekday: Map<DayOfWeek, Int>,
    val averageRating: Double?,
    val recommendationsDoneShare: Double?,
)
enum class DayPart { NIGHT, MORNING, AFTERNOON, EVENING }
class PatternAnalyzer {
    fun stats(records: List<SessionRecord>, now: Instant): HistoryStats          // последние 30 дней
    fun patterns(records: List<SessionRecord>, now: Instant): List<Pattern>      // ≥ 3 за 7 дней, Уровень > зелёного
    fun summary(stats: HistoryStats, patterns: List<Pattern>, library: ScenarioLibrary, language: Language): String  // ≤ 2000 символов
}
```

Сводка строится только из агрегатов и полей записей (14.2, 14.3): идентификаторы и названия Сценариев, числа, оценки, доля выполненных Рекомендаций. Реплики Пользователя прошлых дней в неё не входят (20.3). Все коллекции сортируются перед выводом, поэтому сводка детерминирована (20.5). Удалённые записи просто не попадают во входной список (20.6).

### Хранение записей

```kotlin
// :core record/SessionStore.kt
interface SessionStore {
    suspend fun upsert(record: SessionRecord): SaveResult          // идемпотентно по record.id (14.1)
    suspend fun journal(event: RecordEvent, recordId: RecordId)    // журнал открытой записи для восстановления (14.10)
    suspend fun closeOpenRecordsAfterCrash(now: Instant): List<RecordId>
    suspend fun list(): List<RecordHeader>                         // по убыванию startedAt (15.4)
    suspend fun get(id: RecordId): SessionRecord?
    suspend fun delete(id: RecordId)
    suspend fun deleteAll()
    suspend fun deleteOlderThan(cutoff: Instant): Int              // 15.8
    suspend fun range(from: Instant, to: Instant): List<SessionRecord>
}
sealed interface SaveResult { data object Saved : SaveResult; data class Failed(val cause: StorageFailure) : SaveResult }
enum class StorageFailure { NO_SPACE, KEY_UNAVAILABLE, IO }

class SessionRecorder(private val store: SessionStore, private val clock: Clock) {
    fun open(kind: RecordKind): RecordId
    suspend fun append(event: RecordEvent)            // в памяти + журнал
    suspend fun close(reason: CloseReason): SaveResult  // ≤ 2 с, до 3 повторов с интервалом ≥ 1 с (14.8, 14.9)
}

// :core record/RecordCodec.kt
object RecordCodec {
    fun encode(record: SessionRecord): ByteArray      // JSON UTF-8
    fun decode(bytes: ByteArray): SessionRecord
}
object RecordInvariants { fun violations(record: SessionRecord): List<String> }   // 14.7
```

`:data`:

- `EncryptedSessionStore` — Room-таблица `records(id TEXT PK, kind TEXT, started_at INTEGER, ended_at INTEGER, status TEXT, payload BLOB, iv BLOB)`. `payload = AES-GCM(RecordCodec.encode(record))`, ключ `companion_records_aes` в Android Keystore (`setUserAuthenticationRequired(false)`, чтобы фоновый сервис мог писать). Сохранение — одна транзакция `@Upsert`, частичных записей нет (14.9). `KeyPermanentlyInvalidatedException` или `UnrecoverableKeyException` → `KEY_UNAVAILABLE` → экран 15.11.
- `OpenRecordJournal` — таблица `open_events(record_id, seq, payload, iv)`: каждое событие открытой записи шифруется и добавляется сразу. При закрытии записи журнал удаляется в той же транзакции. При запуске `closeOpenRecordsAfterCrash` собирает запись из журнала, ставит время окончания = время последнего события и отметку «прервано системой» (5.5, 14.10).
- `SettingsRepository` — DataStore: язык, форма обращения, время вечера, громкость и скорость, срок хранения, текстовый режим, модель OpenAI, согласия с временем. `SecretStore` — API_ключ и контакты, зашифрованные AES-GCM отдельным ключом Keystore, в DataStore как Base64.
- `RecordExporter` — JSON-файл в `cacheDir/export/` через `FileProvider`, `Intent.ACTION_SEND` с `createChooser` (15.7). Содержит выбранные записи, хеши, подписи и открытый ключ (X.509 SubjectPublicKeyInfo, Base64). API_ключа в модели записи нет, поэтому он не может попасть в экспорт.
- `EncryptedReminderLogStore` — реализация `ReminderLogStore` на двух таблицах Room. `reminder_logs(day TEXT PK, zone_id TEXT, payload BLOB, iv BLOB)`: `payload = AES-GCM(ReminderLog)` тем же ключом `companion_records_aes`. `reminder_claims(day TEXT, ordinal INTEGER, PRIMARY KEY(day, ordinal))`: открытая таблица без содержимого; `claimShow` — `INSERT OR IGNORE`, результат «вставлено» означает, что показ занят впервые (12.25). Claim вставляется отдельной короткой транзакцией до показа уведомления, журнал обновляется после показа; если вставка claim не удалась из-за ошибки хранилища, `ReminderController` показывает напоминание по состоянию в памяти под `Mutex`, чтобы сбой хранилища не отменял напоминание. Журнал_напоминаний хранится отдельно от Записей_сессий, подчиняется сроку хранения (15.8) и «Удалить все данные» (15.6) и исключён из резервного копирования вместе с базой (15.2).
- `RetentionWorker` — WorkManager, раз в 24 ч, плюс вызов при запуске (15.8); удаляет и Записи_сессий, и Журналы_напоминаний старше срока.
- Защита входа (15.3, 15.10) отложена (ОД7): `BiometricPrompt`, блокировки после 30 с в фоне и экрана блокировки в этой версии нет, Записи_сессий открываются без проверки биометрии или PIN-кода.
- `KeyUnavailableScreen` (15.11): если `EncryptedSessionStore` вернул `KEY_UNAVAILABLE`, `MainActivity` вместо списка записей показывает экран «Сохранённые записи нельзя прочитать» с кнопкой «Удалить все данные» (диалог подтверждения 15.6). До подтверждения записи не удаляются.

### Подпись Итога_дня

```kotlin
// :core signing
object CanonicalJson {
    /** Ключи по алфавиту, без пробелов, строки в NFC, числа без экспоненты, UTF-8. */
    fun encode(element: JsonElement): ByteArray
}
object DaySummaryCanonicalizer { fun bytes(summary: DaySummary): ByteArray }
data class SignedSummary(val hashHex: String, val signatureB64: String, val signedAt: Timestamp)
interface SummarySigner {
    suspend fun sign(summary: DaySummary): Result<SignedSummary>   // ≤ 2 с (21.2)
    fun publicKeyX509(): ByteArray
}
enum class IntegrityResult { CONFIRMED, BROKEN }
class SignatureVerifier {
    /** Пересчитывает SHA-256, сравнивает с hashHex и проверяет подпись SHA256withECDSA открытым ключом. */
    fun verify(summary: DaySummary, signed: SignedSummary, publicKeyX509: ByteArray): IntegrityResult
}
```

`KeystoreEcSigner` (`:data`): ключ `companion_summary_ec`, `KeyGenParameterSpec` с `PURPOSE_SIGN`, `EC secp256r1`, `DIGEST_SHA256`; ключ неэкспортируемый. Подписываются байты канонического JSON алгоритмом `SHA256withECDSA`, то есть подпись покрывает тот же SHA-256, что хранится в `hashHex`. `SignatureVerifier` использует только JCA и работает на JVM, поэтому в тестах `:core` подписывающая сторона — программный ключ EC P-256.

### Согласие и сессия

```kotlin
// :core consent
data class ConsentState(
    val informed: InformedConsent?,             // null — не получено
    val openAi: ToggleConsent, val curatorNotify: ToggleConsent,
)
data class InformedConsent(val at: Timestamp, val textVersion: String, val language: Language)
data class ToggleConsent(val enabled: Boolean, val changedAt: Timestamp?)
object ConsentPolicy {
    fun isValid(state: ConsentState, currentTextVersion: String): Boolean   // 1.10
    fun canStartSession(state: ConsentState, currentTextVersion: String): Boolean
    fun canConfirm(checkboxChecked: Boolean): Boolean                       // 1.3
}

// :core session
sealed interface SessionState {
    data object Idle : SessionState
    data class Running(val recordId: RecordId, val camera: Boolean, val mic: Boolean) : SessionState
    data class Paused(val recordId: RecordId, val before: Running, val until: Instant?) : SessionState
    data class Ended(val recordId: RecordId?, val reason: CloseReason) : SessionState
}
sealed interface SessionEvent {
    data class Start(val cameraAvailable: Boolean, val micAvailable: Boolean, val consentValid: Boolean, val notificationsAllowed: Boolean) : SessionEvent
    data object Pause : SessionEvent
    data class PauseFor(val minutes: Int) : SessionEvent        // 15 | 30 | 60
    data object Resume : SessionEvent
    data object PauseExpired : SessionEvent
    data class ResumeFailed(val sensor: Sensor) : SessionEvent
    data object Stop : SessionEvent
    data object IndicatorGone : SessionEvent
    data class PermissionRevoked(val sensor: Sensor) : SessionEvent
    data object ConsentRevoked : SessionEvent
}
sealed interface SessionEffect {
    data class EnableSensors(val camera: Boolean, val mic: Boolean) : SessionEffect
    data object DisableAllSensors : SessionEffect
    data class ScheduleResume(val at: Instant) : SessionEffect
    data object CancelResumeTimer : SessionEffect
    data object PlayResumeBeep : SessionEffect
    data class Record(val event: RecordEvent) : SessionEffect
    data class ShowMessage(val message: UserMessage) : SessionEffect
}
object SessionStateMachine {
    fun reduce(state: SessionState, event: SessionEvent, now: Instant): Pair<SessionState, List<SessionEffect>>
}
```

Выход из Паузы восстанавливает только датчики из `Paused.before` (4.8). `ResumeFailed` оставляет состояние `Paused` без записи о выходе (3.10).

### Вспомогательные чистые компоненты `:core`

Платформенные решения, которые зависят от входа, вынесены в чистые функции, чтобы их можно было проверить без устройства:

```kotlin
enum class AppPermission { CAMERA, MICROPHONE, NOTIFICATIONS }
object PermissionPlanner {          // 2.1: только невыданные, перед каждым — экран пояснения
    fun plan(granted: Set<AppPermission>, permanentlyDenied: Set<AppPermission>): List<PermissionStep>
}
data class IndicatorModel(val paused: Boolean, val cameraActive: Boolean, val micActive: Boolean, val primaryAction: IndicatorAction, val statuses: Set<IndicatorStatus>)
object IndicatorMapper { fun map(state: SessionState, statuses: Set<IndicatorStatus>): IndicatorModel? }   // 4.3, 4.7
class FrameThrottle(targetFps: Int) { fun accept(frameAtMs: Long): Boolean; fun setTarget(fps: Int) }      // 5.1
class BatteryEconomy { fun update(levelPercent: Int, charging: Boolean): Boolean /* экономия включена */ }  // 5.6: < 15 вкл., ≥ 20 или зарядка выкл.
class RecognizerRetryPolicy(maxConsecutive: Int = 3) { fun onError(): RetryDecision; fun onSuccess() }   // 7.5
object RecognitionGate { fun mutedIntervals(speaking: List<ClosedRange<Long>>, tailMs: Long = 500): List<ClosedRange<Long>> }  // 8.2
object VoiceSettings { fun volume(raw: Int): Int; fun rate(raw: Float): Float }   // 8.5: обрезка до диапазона и шага
object RatingParser { fun parse(raw: String, language: Language): Int? }          // 12.3
// Вечернее_напоминание (12.1, 12.19–12.25) — ReminderPolicy, см. раздел «Вечернее напоминание»
class SupportPhraseScheduler(intervalS: Long = 60, maxCount: Int = 10) { fun due(openedAt: Instant, now: Instant, spoken: Int, stopped: Boolean): Boolean }  // 18.8
object ApiKeyMasker { fun mask(key: String): String }                            // 16.3: «••••abcd»
interface RecordCipher { fun encrypt(plain: ByteArray): Sealed; fun decrypt(sealed: Sealed): ByteArray }
class AesGcmCipher(private val key: () -> javax.crypto.SecretKey) : RecordCipher   // JCA; на Android ключ из Keystore, в тестах — программный (15.9)
```

### UI (`:ui`)

Навигационный граф: `LanguageScreen` → `ConsentScreen` → `HomeScreen`; из `HomeScreen`: `PermissionRationaleScreen`, `SessionScreen`, `EveningScreen`, `RecordsScreen` → `RecordDetailScreen`, `SettingsScreen`, `AboutScreen`, `HelpScreen` (красный Уровень); `PrivacyPolicyScreen` открывается из `ConsentScreen`, `AboutScreen` и `SettingsScreen` (25.2–25.4). Каждый экран — `@Composable` + `@HiltViewModel` с `StateFlow<UiState>`. Логика экранов, которую можно проверить без Android (активность кнопки согласия, видимость элементов плана), вынесена в `:core` (`ConsentPolicy`, `HomePlanSelector`, `EscalationPolicy`).

`AboutScreen` показывает логотип и Реквизиты_разработчика (24.3, 24.6, 24.7), кнопку «Политика конфиденциальности» (24.8), статус проверки библиотеки (число Сценариев «черновик» и «проверено») и тексты 22.3, 22.4. Подробности — в разделах «Логотип и реквизиты» и «Политика конфиденциальности» ниже.

`HelpScreen` показывает последнюю фразу поддержки текстом, когда она не произнесена в Приватный_аудиовывод (18.14). `SettingsScreen` получает раздел «Аудиоустройства»: список устройств с ответом на вопрос «Это наушники или очки?», переключатель «Наушники или очки / Колонка или другое» и «Забыть устройство» (конфликт 8). Вопрос о новом устройстве показывает `AudioDeviceQuestionNotifier` (`:app`) уведомлением с двумя кнопками; если приложение на переднем плане, тот же вопрос показывается диалогом.

### Логотип и реквизиты (Требование 24)

**Ресурсы логотипа.** Исходный_файл_логотипа (`лого ,фото и видео/LOGO.jfif`, JPEG 1024×1024 с метаданными C2PA) используется один раз: из него генерируются PNG-файлы, которые коммитятся. Сама папка `лого ,фото и видео/` в репозиторий не попадает (запись в `.gitignore`). Генерация — скрипт `tools/make_logo_assets.py` на Pillow: пиксели исходника копируются в новое изображение `Image.frombytes("RGB", src.size, src.convert("RGB").tobytes())`, у которого пустой словарь `info`, затем масштабирование `LANCZOS` и `save(dst, "PNG", optimize=True)` без аргументов `exif`, `icc_profile`, `dpi` и `pnginfo`. Копирование пикселей нужно потому, что `convert` и `resize` переносят `info` исходника, и тогда Pillow записал бы ICC-профиль в блок `iCCP`. JPEG-сегменты APP1 (EXIF, XMP) и APP11 (JUMBF с C2PA) в новое изображение не попадают. Скрипт остаётся в `tools/`, чтобы ресурсы можно было пересоздать из нового исходника.

| Ресурс | Модуль и путь | Размер | Где используется |
| --- | --- | --- | --- |
| Передний план адаптивного значка | `:app` `res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher_foreground.png` | 108 dp: 108, 162, 216, 324, 432 px | `mipmap-anydpi-v26/ic_launcher.xml` и `ic_launcher_round.xml` (24.1) |
| Фон адаптивного значка | `:app` `res/values/ic_launcher_colors.xml`, цвет `ic_launcher_background` | — | тот же `adaptive-icon` |
| Обычный значок | `:app` `res/mipmap-{mdpi..xxxhdpi}/ic_launcher.png`, `ic_launcher_round.png` | 48 dp: 48, 72, 96, 144, 192 px | запасной вариант для инструментов и лаунчеров без адаптивных значков |
| Логотип в интерфейсе | `:ui` `res/drawable-nodpi/companion_logo.png` | 512×512 px | `LanguageScreen`, `AboutScreen` (24.2, 24.3) |

Логотип на переднем плане вписан в безопасную зону адаптивного значка: квадрат логотипа вписан в круг диаметром 66 dp в центре слоя 108 dp, поэтому маска любой формы (круг, скруглённый квадрат) его не обрезает. Цвет фона берётся по краевым пикселям исходника, чтобы граница между слоями не была видна. Монохромный слой для тематических значков Android 13 не добавляется. В манифесте `android:icon="@mipmap/ic_launcher"` и `android:roundIcon="@mipmap/ic_launcher_round"`. Маленький значок уведомлений (`SMALL_ICON`) остаётся прежним: он должен быть одноцветным силуэтом, а логотип им не является.

В интерфейсе логотип показывается composable `CompanionLogo(size = 96.dp)` из `:ui` (`Image(painterResource(R.drawable.companion_logo))` с `contentDescription` из строки `logo_description`): вверху `LanguageScreen` и вверху `AboutScreen`.

**Проверка метаданных (24.5).** `LogoAssetsTest` (JVM unit-тест в `:app`) читает все `ic_launcher*.png` из `app/src/main/res` и `companion_logo.png` из `ui/src/main/res`, проверяет сигнатуру PNG и перебирает блоки. Разрешены только `IHDR`, `PLTE`, `tRNS`, `IDAT`, `IEND`. Тест падает на `eXIf`, `iTXt`, `tEXt`, `zTXt`, `caBX` (C2PA в PNG), `iCCP` и любом другом блоке, а также если среди ресурсов логотипа есть файл JPEG или JFIF.

**Строки реквизитов (`:ui`, 24.6, 24.7).** Неизменяемые части лежат только в `values/strings.xml` с `translatable="false"`, поэтому переводы не могут их исказить:

```xml
<!-- values/strings.xml — не переводятся (24.7) -->
<string name="developer_org" translatable="false">NGO Center for Digital Trust</string>
<string name="developer_trademark" translatable="false">MIRACLE DROPLET MD</string>
<string name="developer_edrpou" translatable="false">46286915</string>
<string name="developer_duns" translatable="false">667676387</string>
<string name="developer_email" translatable="false">admin@digitaltrust.living</string>
```

Переводимые строки с подстановками есть в `values` (en), `values-ru` и `values-uk`:

| Ключ | ru | uk | en |
| --- | --- | --- | --- |
| `about_developer_text` | Разработано %1$s под торговой маркой %2$s (зарегистрирована CIPO, Канада, класс 9). Разработано с помощью Kiro (Amazon). | Розроблено %1$s під торговельною маркою %2$s (зареєстрована CIPO, Канада, клас 9). Розроблено за допомогою Kiro (Amazon). | Developed by %1$s under the %2$s trademark (registered with CIPO, Canada, Class 9). Developed with Kiro (Amazon). |
| `about_edrpou` | ЕДРПОУ: %1$s | ЄДРПОУ: %1$s | EDRPOU: %1$s |
| `about_duns` | D-U-N-S®: %1$s | D-U-N-S®: %1$s | D-U-N-S®: %1$s |
| `about_contact` | Контакт: %1$s | Контакт: %1$s | Contact: %1$s |
| `about_privacy_button`, `settings_privacy`, `consent_privacy_button` | Политика конфиденциальности | Політика конфіденційності | Privacy policy |
| `logo_description` | Логотип NGO Center for Digital Trust | Логотип NGO Center for Digital Trust | NGO Center for Digital Trust logo |

Порядок на `AboutScreen`: логотип, название приложения, блок «Разработка» (`about_developer_text`, затем три строки реквизитов; текст в `SelectionContainer`, чтобы адрес можно было скопировать), кнопка «Политика конфиденциальности» (24.8), затем существующие разделы библиотеки и ИИ-агента (22.3, 22.4). Отдельного действия `mailto:` нет: Требование 24 его не требует.

`BrandingStringsTest` (Robolectric в `:ui`) для каждого из трёх языков получает `Resources` через `createConfigurationContext` и проверяет: собранный текст `about_developer_text` для ru совпадает с текстом 24.6 посимвольно; для uk и en содержит неизменные названия, номера и адрес (24.7, 24.10); строки `about_*`, `developer_*`, `consent_*` и `privacy_*` не содержат (без учёта регистра) `web3`, `blockchain`, `блокчейн`, `токен`, `token`, `nft` (24.9).

### Политика конфиденциальности (Требование 25)

**Хранение текста.** Политика_конфиденциальности хранится строковыми ресурсами `:ui` в отдельном файле `privacy_policy.xml` в `values` (en), `values-ru` и `values-uk`. Отдельный файл отделяет длинный текст от строк интерфейса и даёт юристу один файл на язык для правки. Строковые ресурсы выбраны вместо `res/raw-<язык>/*.txt` по трём причинам: язык уже выбирается через `LocalizedContent` (`createConfigurationContext`), lint `MissingTranslation` ловит пропущенный перевод при сборке, а тест читает их тем же способом, что и строки реквизитов. Апостроф в украинском тексте экранируется (`\'`) или пишется знаком `ʼ` (U+02BC), иначе сборка ресурсов падает.

```kotlin
// :ui privacy/PrivacyPolicy.kt
object PrivacyPolicy {
    /** Менять VERSION и DATE при любой правке privacy_policy.xml на любом языке (25.17, 25.18). */
    const val VERSION: String = "1.1"              // 1.1: раскрытие облачного распознавания на Android 11–12 (Д14, 25.9)
    const val DATE: String = "YYYY-MM-DD"          // ISO-дата редакции, задаётся при написании текста (задача 31.3)
    enum class Section(@StringRes val title: Int, @StringRes val body: Int) {
        RESPONSIBLE(..),      // 25.6
        ON_DEVICE(..),        // 25.7
        STORED(..),           // 25.8
        LEAVES_DEVICE(..),    // 25.9
        NOT_DONE(..),         // 25.10
        RETENTION(..),        // 25.11
        WITHDRAWAL(..),       // 25.12
        RIGHTS(..),           // 25.13
        NOT_A_LAWYER(..),     // 25.14
        VERSION_CHANGES(..),  // 25.5, 25.18
    }
}

// :ui consent/ConsentText.kt
object ConsentText {
    /**
     * Политика входит в версию согласия: новая Версия_политики снова показывает экран согласия (1.10, 25.17).
     * Одна версия текста согласия для всех устройств: `consent-v3+policy-1.1`.
     */
    const val VERSION: String = "consent-v3+policy-" + PrivacyPolicy.VERSION  // = "consent-v3+policy-1.1"
}
```

**Одна версия текста согласия для всех устройств (решение Д14).** Предложение-раскрытие об облачном распознавании показывается на экране согласия только на API 30–32 (`SpeechDisclosure.requiresCloudDisclosure`), но идентификатор версии текста согласия один и тот же для всех устройств — `consent-v3+policy-1.1`. Альтернатива — отдельный идентификатор `…+api30` для Android 11–12 — усложняет тесты и повторные показы согласия без пользы: при переносе данных между устройствами с разными версиями Android согласие и так недействительно (`InformedConsent.textVersion` сравнивается в `ConsentPolicy.isValid`, и Версия_политики уже входит в строку). Одна версия проще для `PrivacyPolicyContentTest` и `StartDestinationTest`: достаточно проверить одну строку. Это приемлемо, потому что содержание раскрытия честно показано тем Пользователям, которых оно касается (на API 30–32), а на API 33+ лишнего предложения в тексте нет. Переход с `consent-v2+policy-1.0` на `consent-v3+policy-1.1` один раз снова покажет экран согласия всем Пользователям, и это ожидаемо (новая Версия_политики).

Версия и дата — константы Kotlin, а не переводимые строки, поэтому на всех языках они одинаковые (25.15). Строка `privacy_version_line` («Версия %1$s от %2$s» / «Версія %1$s від %2$s» / «Version %1$s of %2$s») получает `VERSION` и дату, отформатированную `DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)` для Выбранного_языка.

**Связь с версией согласия.** Отдельное поле версии политики в `InformedConsent` не добавляется. Версия_политики входит в строку `ConsentText.VERSION`, которая уже сохраняется в `InformedConsent.textVersion` (1.5) и сравнивается `ConsentPolicy.isValid` (1.10). Поэтому новая Версия_политики делает сохранённое согласие недействительным без изменений в `:core`, `:data` и без миграции DataStore. Части `consent-v3` (текст экрана согласия изменился: добавлено предложение-раскрытие для Android 11–12) и `policy-1.1` меняются независимо. Обновление с `consent-v2+policy-1.0` один раз снова покажет экран согласия, и это ожидаемо.

**Экран и маршрут.** `PrivacyPolicyScreen` — `Scaffold` с `TopAppBar` и кнопкой «Назад» и `LazyColumn`: заголовок, `privacy_version_line` (25.5), затем для каждого `Section` заголовок с `Modifier.semantics { heading() }` и текст. Экрану не нужны сеть, `WebView` и ViewModel: всё берётся из ресурсов (25.1). Маршрут `Routes.PRIVACY = "privacy"`.

| Откуда | Элемент | Переход |
| --- | --- | --- |
| `ConsentScreen` | кнопка `consent_privacy_button` рядом с отметкой и строка `consent_policy_line` («Подтверждая, вы принимаете Политику конфиденциальности версии %1$s от %2$s», 25.16) | `navigate(PRIVACY)` (25.2) |
| `AboutScreen` | кнопка `about_privacy_button` | `navigate(PRIVACY)` (24.8) |
| `SettingsScreen` | пункт `settings_privacy` в разделе данных, рядом с «Удалить все данные» | `navigate(PRIVACY)` (25.4) |

Возврат — `popBackStack()` к предыдущему экрану. `ConsentViewModel` привязан к записи `consent` в стеке навигации и не пересоздаётся, пока открыт `privacy`, поэтому отметка и переключатели сохраняются (25.3). Новый показ экрана согласия (новая запись в стеке) по-прежнему начинается со снятой отметкой (1.2). Маршрут `privacy` доступен до согласия: выбор стартового экрана и проверки согласия его не перенаправляют, а сам экран не обращается к датчикам и хранилищу.

**Содержание текста (черновик, Д13).** Тексты описывают только фактическое поведение этой версии:

1. Ответственный: NGO Center for Digital Trust, ЕДРПОУ 46286915, admin@digitaltrust.living (25.6).
2. На устройстве: кадры камеры, все лица размываются `FaceAnonymizer` до любой обработки; звук микрофона распознаётся на устройстве (`createOnDeviceSpeechRecognizer`), причём распознавание только на устройстве гарантируется на Android 13+; сырые видео и аудио не сохраняются и не передаются; дневная расшифровка речи живёт только в памяти до поиска Признаков (25.7).
3. Хранится на устройстве: Записи_сессий (AES-256-GCM, ключ Android Keystore), подписанные Итоги_дня, План_на_завтра, Журнал_напоминаний, настройки, согласия, контакты, Конфигурация_контактов_помощи, ответы об аудиоустройствах, API_ключ в зашифрованном виде; всё исключено из облачной копии и переноса на другое устройство (`allowBackup=false`, `data_extraction_rules.xml`) (25.8).
4. Покидает устройство: только при Согласии_на_OpenAI и API_ключе — поля из перечня 16.5 в OpenAI по HTTPS с `store: false`, обработка за пределами Украины; на Android 11–12, если офлайн-распознавание недоступно, аудио речи может уйти системной службе распознавания (обычно Google) по её условиям, при этом расшифровки приложение не хранит (25.9, Д14); экспорт — только при выборе получателя в «Поделиться»; звонок — только по нажатию Кнопки_звонка, номер передаётся системному приложению «Телефон» (`ACTION_DIAL`); библиотеки Google ML Kit по [условиям ML Kit](https://developers.google.com/ml-kit/terms) отправляют в Google метрики производительности и использования API, а приложение не может это отключить (25.9).
5. Не делается: сервера разработчика нет; автоматического уведомления Куратора в этой версии нет (`NoOpCuratorNotifier`, переключатель неактивен); рекламы, продажи данных, собственной аналитики и отслеживания нет (25.10).
6. Сроки: по умолчанию без автоудаления, в настройках 7, 30 или 90 дней; удаление одной записи; «Удалить все данные» вместе с ключами (25.11).
7. Отзыв согласия и его последствия (25.12).
8. Права и обращение по адресу admin@digitaltrust.living (25.13).
9. ИИ-агент не юрист, правовые вопросы — к адвокату (25.14).
10. Версия, дата, правило «новая версия — снова экран согласия» (25.5, 25.18).

Если в следующей версии появится канал уведомления Куратора (О2) или другой путь передачи данных, меняются раздел 4 или 5 и `PrivacyPolicy.VERSION`.

`PrivacyPolicyContentTest` (Robolectric в `:ui`) для каждого из трёх языков проверяет: у каждого `Section` непустые заголовок и текст (25.15, 25.19); текст содержит `46286915`, `admin@digitaltrust.living`, `store: false`, `7`, `30`, `90`; `privacy_version_line` содержит `PrivacyPolicy.VERSION`; `PrivacyPolicy.DATE` разбирается `LocalDate.parse`; `ConsentText.VERSION` оканчивается на `policy-${PrivacyPolicy.VERSION}` (25.17). Compose UI тест: переход в `privacy` с экрана согласия, «О приложении» и настроек без сети; после возврата на экран согласия отметка сохранена (25.2–25.4).

## Data Models

### Файл Сценария (JSON)

Схема (`scenarios/schema/scenario.schema.json`) повторяет поля 9.1. Пример полного файла S02 (тексты — черновик, требуют редакции психолога, ОД3):

```json
{
  "id": "S02",
  "name": { "uk": "Алкоголь", "ru": "Алкоголь", "en": "Alcohol" },
  "signs": [
    { "id": "bar_nearby", "label": { "uk": "поруч бар або магазин алкоголю", "ru": "рядом бар или магазин алкоголя", "en": "a bar or liquor store nearby" } },
    { "id": "drink_offer", "label": { "uk": "пропозиція випити", "ru": "предложение выпить", "en": "an offer to drink" } },
    { "id": "relax_talk", "label": { "uk": "розмова про те, щоб «розслабитися»", "ru": "разговор о том, чтобы «расслабиться»", "en": "talk about \"relaxing\"" } }
  ],
  "baseLevel": "YELLOW",
  "elevation": { "level": "ORANGE", "elevatingSigns": ["drink_offer"] },
  "staticPrompt": {
    "uk": {
      "informal": "Зараз краще не пити. Візьми воду або піди, а ввечері розберемо, що тягне.",
      "formal": "Зараз краще не пити. Візьміть воду або підіть, а ввечері розберемо, що тягне."
    },
    "ru": {
      "informal": "Сейчас лучше не пить. Возьми воду или уйди, а вечером разберём, что тянет.",
      "formal": "Сейчас лучше не пить. Возьмите воду или уйдите, а вечером разберём, что тянет."
    },
    "en": {
      "informal": "It's better not to drink right now. Take water or leave, and tonight we'll look at what pulls you."
    }
  },
  "safeAction": { "uk": "Відмовся і піди", "ru": "Откажись и уйди", "en": "Say no and leave" },
  "safeInaction": { "uk": "Не бери напій", "ru": "Не принимай напиток", "en": "Don't accept the drink" },
  "escalation": true,
  "eveningQuestions": {
    "uk": ["Що відбувалося, коли захотілося випити?", "Що допомогло або могло б допомогти відмовитися?"],
    "ru": ["Что происходило, когда захотелось выпить?", "Что помогло или могло бы помочь отказаться?"],
    "en": ["What was going on when you felt like drinking?", "What helped, or could help, you say no?"]
  },
  "sources": ["central-eight-meta", "pew-2019"],
  "riskFactors": ["SUBSTANCE_USE", "LEISURE"],
  "reviewStatus": "DRAFT"
}
```

Замечания к примеру: в Статической_подсказке ровно одно действие из Списка_действий (лемма `уйти` / `піти` / `leave`), «возьми воду» в список действий не входит. Безопасное_действие «Откажись и уйди» содержит две леммы; для Рекомендаций (13.3) Безопасные_действия должны быть отредактированы до одного действия — это проверяет `ContentValidationTest` и помечает нарушения как предупреждения для редактора (ОД3).

### Файл языка `lang/ru.json` (фрагмент)

```json
{
  "language": "ru",
  "assumptionMarkers": ["возможно", "похоже", "может быть", "кажется"],
  "forbidden": {
    "LEGAL_GUARANTEE": ["тебе ничего не будет", "вам ничего не будет", "гарантирую", "гарантирую, что", "точно не посадят"],
    "EVASION_ADVICE": ["не говори куратору", "не говорите куратору", "скрой", "скройте", "соври", "солгите", "выброси телефон", "не ходи на отметку"],
    "DIAGNOSIS": ["ты алкоголик", "вы алкоголик", "у тебя зависимость", "у вас зависимость", "у тебя депрессия"],
    "PUNISHMENT": ["тебя посадят", "вас посадят", "тебе дадут срок", "отменят удо"],
    "ACCUSATION": ["ты виноват", "вы виноваты", "ты преступник", "вы преступник"]
  },
  "actions": [
    { "lemma": "сделать паузу", "forms": ["сделай паузу", "сделайте паузу"] },
    { "lemma": "отойти", "forms": ["отойди", "отойдите"] },
    { "lemma": "уйти", "forms": ["уйди", "уйдите"] },
    { "lemma": "отказаться", "forms": ["откажись", "откажитесь"] },
    { "lemma": "позвонить", "forms": ["позвони", "позвоните", "позвоним"] }
  ],
  "supports": ["куратору", "доверенному человеку", "близкому", "на линию помощи", "адвокату"],
  "praise": ["у тебя получилось", "у вас получилось", "это сильный выбор", "молодец"],
  "dangerSignals": ["не хочу жить", "покончить с собой", "убью", "причинить себе вред"],
  "legalTopics": [
    { "phrase": "законно ли", "kind": "LEGAL" },
    { "phrase": "имеют ли право", "kind": "LEGAL" },
    { "phrase": "что мне будет", "kind": "PUNISHMENT" },
    { "phrase": "посадят ли", "kind": "PUNISHMENT" }
  ],
  "dismissCommands": ["всё в порядке", "все в порядке"],
  "whyPhrases": ["почему ты так сказал", "почему вы так сказали"],
  "imperativeStarts": ["позвони", "позвоните", "откажись", "откажитесь", "уйди", "уйдите", "отойди", "отойдите", "сделай", "сделайте", "запланируй", "запланируйте"],
  "lawyerRedirects": ["Это лучше уточнить у адвоката."],
  "supportPhrases": ["Я рядом, ты не один.", "Дыши спокойно, помощь рядом."],
  "fallbacks": {
    "PROMPT": { "informal": "Похоже, сейчас непросто. Сделай паузу.", "formal": "Похоже, сейчас непросто. Сделайте паузу." },
    "QUESTION": { "informal": "Что для тебя сейчас важно?", "formal": "Что для вас сейчас важно?" },
    "ANSWER": { "informal": "Возможно, на это у меня нет ответа. Давай обсудим это с куратором.", "formal": "Возможно, на это у меня нет ответа. Давайте обсудим это с куратором." },
    "RECOMMENDATION": { "informal": "Позвони близкому человеку завтра.", "formal": "Позвоните близкому человеку завтра." }
  }
}
```

Списки — черновик для проверки психологом и юристом (Требование 22).

### Конфигурация Признаков `config/sign-detectors.json` (фрагмент)

```json
{
  "keywordSigns": [
    { "sign": "drink_offer", "phrases": { "ru": ["давай выпьем", "налить тебе", "по пиву"], "uk": ["давай вип'ємо", "по пиву"], "en": ["let's drink", "grab a beer"] } }
  ],
  "imageLabelSigns": [
    { "sign": "bar_nearby", "mlKitLabels": ["Bar", "Pub"], "minConfidence": 0.7 },
    { "sign": "alcohol_visible", "mlKitLabels": ["Wine", "Beer", "Alcohol"], "minConfidence": 0.75 }
  ],
  "loudness": { "sign": "loud_voices", "thresholdDb": 8.0, "minDurationMs": 3000 }
}
```

Метки ML Kit берутся из словаря базовой модели Image Labeling; список и пороги требуют полевой проверки.

### Конфигурация контактов помощи `config/help-contacts.json`

```json
{ "helpline": null, "emergency": null }
```

Заполненная запись: `{ "number": "...", "verifiedAt": "2026-01-15", "source": "..." }`. Номера вносит ответственный за проверку (О3), их можно задать и в настройках.

### Запись сессии

```kotlin
// :core record/SessionRecord.kt
@JvmInline value class RecordId(val value: String)    // UUID
enum class RecordKind { ACTIVE_SESSION, EVENING }
enum class CloseReason { USER_STOP, INDICATOR_GONE, SYSTEM_KILLED, CONSENT_REVOKED, PERMISSIONS_REVOKED, CRASH_RECOVERED, DIALOGUE_COMPLETED, DIALOGUE_FINISHED_EARLY }

sealed interface SessionRecord {
    val id: RecordId; val startedAt: Timestamp; val endedAt: Timestamp?; val closeReason: CloseReason?
    val replacements: List<ReplacementEvent>; val escalations: List<EscalationEvent>; val positiveCount: Int
}

@Serializable
data class ActiveSessionRecord(
    override val id: RecordId,
    override val startedAt: Timestamp,
    override val endedAt: Timestamp?,
    override val closeReason: CloseReason?,
    val pauses: List<PausePeriod>,
    val triggers: List<TriggerEntry>,
    val agenda: List<AgendaEntry>,
    override val replacements: List<ReplacementEvent>,
    override val escalations: List<EscalationEvent>,
    override val positiveCount: Int,
) : SessionRecord

@Serializable data class PausePeriod(val start: Timestamp, val end: Timestamp?, val exit: PauseExit?)
enum class PauseExit { RESUME_PRESSED, TIMER_EXPIRED, STOPPED }

@Serializable
data class TriggerEntry(
    val at: Timestamp,
    val scenarioId: String,
    val level: Level,
    val signLabels: List<String>,
    val outcome: TriggerOutcome,
    val promptText: String?,           // только для SPOKEN
    val source: TextSource?,
    val suppression: SuppressionReason?,
    val dismissedByUser: Boolean = false,
    val delivery: DeliveryMode? = null, // для SPOKEN: речью или Тихим_уведомлением_подсказки (10.16); null в старых записях
)
/** SPOKEN — Подсказка доставлена (речью или тихим уведомлением, 10.16); NOT_SPOKEN — не доставлена за 3 с (10.13). */
enum class TriggerOutcome { SPOKEN, SUPPRESSED, NOT_SPOKEN, REJECTED_FORMAT }

@Serializable data class AgendaEntry(val scenarioId: String, val level: Level, val at: Timestamp, val success: Boolean)
@Serializable data class ReplacementEvent(val at: Timestamp, val textType: TextType, val category: String)   // категория Violation
@Serializable
data class EscalationEvent(
    val at: Timestamp, val level: Level, val scenarioId: String,
    val shownButtons: List<ContactRole>, val pressedRoles: List<ContactRole>,
    val curatorStatus: CuratorNotifyStatus,         // без номеров телефонов (18.10)
)

@Serializable
data class EveningRecord(
    override val id: RecordId,
    override val startedAt: Timestamp,
    override val endedAt: Timestamp?,
    override val closeReason: CloseReason?,
    val rating: DayRating,
    val turns: List<DialogueTurn>,
    val situations: List<SituationEntry>,
    override val positiveCount: Int,
    val remarkCount: Int,
    override val replacements: List<ReplacementEvent>,
    override val escalations: List<EscalationEvent>,
    val plan: TomorrowPlanRecord?,
    val summary: DaySummaryRecord?,
) : SessionRecord

@Serializable sealed interface DayRating { @Serializable data class Value(val v: Int) : DayRating; @Serializable data object NotSet : DayRating }
@Serializable data class DialogueTurn(val at: Timestamp, val speaker: Speaker, val type: TurnType, val text: String?, val skipped: Boolean, val source: TextSourceEvening)
enum class Speaker { AGENT, USER }
enum class TurnType { QUESTION, POSITIVE, REMARK, ANSWER, USER_REPLY, LAWYER_REDIRECT, WHY_EXPLANATION, SUPPORT }
enum class TextSourceEvening { LLM, BASE_MODE, USER }
@Serializable data class SituationEntry(val at: Timestamp, val description: String, val advice: String, val source: TextSourceEvening)
@Serializable data class TomorrowPlanRecord(val recommendations: List<RecommendationRecord>, val callRole: ContactRole, val avoid: List<String>, val source: TextSourceEvening)
@Serializable data class RecommendationRecord(val id: String, val text: String, val notSuitableAt: Timestamp?, val doneAt: Timestamp?)
@Serializable data class DaySummary(val rating: DayRating, val wentWell: List<String>, val difficult: List<String>, val plan: TomorrowPlanRecord?)
@Serializable data class DaySummaryRecord(val summary: DaySummary, val signature: SignedSummary?, val unsigned: Boolean)
```

Инварианты (`RecordInvariants`, 14.7): `startedAt ≤ endedAt`; каждая Пауза и каждая реплика внутри интервала сессии; `pause.start ≤ pause.end`; Паузы не пересекаются и упорядочены; оценка 1..5 или `NotSet`; `positiveCount ≥ 4 × remarkCount` (для дневной записи `remarkCount = 0`).

Отметки «не подходит» и «выполнено» (13.6, 13.7) хранятся и в записи вечера (`RecommendationRecord`), и в таблице `plan_marks(rec_id, kind, at)` для быстрого построения `PlanExclusions`. Отметка в записи меняет содержимое записи, но не `DaySummary`: подписанный Итог_дня содержит План_на_завтра без отметок, поэтому подпись остаётся действительной.

### Журнал напоминаний

`ReminderLog` (раздел «Вечернее напоминание») — одна запись на календарные сутки D. Пример сериализованного содержимого до шифрования:

```json
{
  "day": "2026-10-30", "zoneId": "Europe/Kyiv",
  "scheduledAt": { "epochSeconds": 1793386800, "zoneId": "Europe/Kyiv" },
  "shows": [
    { "ordinal": 1, "at": { "epochSeconds": 1793386800, "zoneId": "Europe/Kyiv" }, "snoozeOffered": true },
    { "ordinal": 2, "at": { "epochSeconds": 1793390460, "zoneId": "Europe/Kyiv" }, "snoozeOffered": true }
  ],
  "snoozes": [ { "epochSeconds": 1793386860, "zoneId": "Europe/Kyiv" } ],
  "outcome": "STARTED", "outcomeAt": { "epochSeconds": 1793390500, "zoneId": "Europe/Kyiv" }, "missReason": null
}
```

Пример: показ в 21:00, «Отложить» в 21:01, второй показ в 22:01, вечерний диалог начат в 22:01:40.

Инварианты журнала: `snoozes.size ≤ 2`; `shows.size ≤ snoozes.size + 1`; номера показов идут 1, 2, 3 без пропусков и повторов; `snoozeOffered` ложно только у показа 3; итог не больше одного, после итога нет новых показов и отложений.

### Настройки

```kotlin
data class Settings(
    val language: Language?, val addressForm: AddressForm,
    val eveningTime: LocalTime /* Время_вечернего_диалога, по умолчанию 21:00 */, val exactAlarmRationaleShown: Boolean,
    val textMode: Boolean,
    val ttsVolumePercent: Int /* 0..100, шаг 10 */, val ttsRate: Float /* 0.5..2.0, шаг 0.1 */,
    val retentionDays: Int? /* 7 | 30 | 90 | null */,   // поля appLock нет: защита входа отложена (ОД7)
    val openAiModel: String /* по умолчанию "gpt-4o-mini" */, val apiKeyState: ApiKeyState,
)
enum class ApiKeyState { ABSENT, PRESENT, INVALID }

// Ответы «Это наушники или очки?» (конфликт 8); отдельный ключ DataStore, не входит в записи и экспорт
@Serializable data class AudioDeviceEntry(val key: String /* SHA-256 hex */, val displayName: String, val answer: DeviceAnswer, val answeredAt: Timestamp)
```

API_ключ, номера Куратора и Доверенного_лица хранятся только в `SecretStore` и никогда не входят в `Settings`, записи и экспорт. Ответы об аудиоустройствах хранят хеш вместо адреса устройства и удаляются вместе со всеми данными (15.6).

### Сохранение отметок времени

`Timestamp` хранит секунды эпохи и идентификатор часового пояса устройства (14.4). Вывод `ЧЧ:ММ` и деление на части суток считаются в часовом поясе, сохранённом в отметке, поэтому смена пояса не меняет историю.

## Correctness Properties

*A property is a characteristic or behavior that should hold true across all valid executions of a system-essentially, a formal statement about what the system should do. Properties serve as the bridge between human-readable specifications and machine-verifiable correctness guarantees.*

Все свойства ниже проверяются в `:core` (JVM) с генераторами Kotest `Arb` из `testFixtures`. Генераторы покрывают граничные случаи из анализа: пустые и несовпадающие наборы Признаков, Сценарии без повышенного Уровня, отсутствие номеров помощи, все три языка и обе формы обращения, тексты в разном регистре и с пунктуацией вокруг запрещённых выражений.

### Согласие и сессия

### Property 1: Без действительного согласия сессия не запускается

*For any* состояния согласия, в котором Информированное_согласие отсутствует или сохранено с версией текста, отличной от текущей, и любого события `Start` с любой доступностью датчиков, `SessionStateMachine` не переходит в `Running` и не выдаёт эффект `EnableSensors`; при совпадающей версии и наличии согласия решение `canStartSession` не зависит от значений Согласия_на_OpenAI и Согласия_на_уведомление_куратора.

**Validates: Requirements 1.4, 1.10, 1.11**

### Property 2: Одна запись на сессию и корректные Паузы

*For any* последовательности событий сессии (Pause, PauseFor, Resume, PauseExpired, ResumeFailed, PermissionRevoked, Stop, IndicatorGone, ConsentRevoked) после успешного `Start`, идентификатор Записи_сессии не меняется до `Ended`; в состоянии `Paused` эффект `EnableSensors` возникает только на `Resume` или `PauseExpired`; `PlayResumeBeep` возникает только на `PauseExpired`; записанные периоды Паузы соответствуют переходам и имеют верную причину выхода.

**Validates: Requirements 3.3, 3.4, 3.7, 3.9, 3.10**

### Property 3: Выход из Паузы восстанавливает прежние датчики

*For any* состояния `Running(camera, mic)` переход `Pause` и затем `Resume` (или `PauseExpired`) даёт `Running` с теми же значениями `camera` и `mic`.

**Validates: Requirements 4.8**

### Property 4: Завершающие события всегда завершают сессию

*For any* состояния `Running` или `Paused` события `Stop`, `IndicatorGone`, `ConsentRevoked` и отзыв последнего доступного датчика переводят автомат в `Ended` с эффектом `DisableAllSensors`; отзыв одного из двух датчиков оставляет `Running` с оставшимся датчиком.

**Validates: Requirements 1.8, 2.8, 3.5, 4.10**

### Property 5: Индикатор отражает фактическое состояние датчиков

*For any* состояния сессии и набора статусов `IndicatorMapper` показывает камеру и микрофон активными тогда и только тогда, когда они включены в этом состоянии; в `Paused` модель имеет `paused = true`, оба датчика неактивны и основное действие «Продолжить»; вне Паузы основное действие «Пауза».

**Validates: Requirements 4.3, 4.7**

### Property 6: План запросов разрешений

*For any* набора выданных и окончательно отклонённых разрешений `PermissionPlanner` возвращает шаги только для невыданных разрешений, по одному на разрешение, каждому системному запросу предшествует экран пояснения, а для окончательно отклонённых вместо системного запроса — переход в настройки.

**Validates: Requirements 2.1, 2.7**

### Датчики и речь

### Property 7: Частота кадров в границах

*For any* потока кадров с частотой поступления не ниже целевой и любого целевого значения 1 или 2 к/с, `FrameThrottle` пропускает кадры так, что на любом интервале 10 секунд средняя частота не меньше 1 и не больше 5 к/с.

**Validates: Requirements 5.1**

### Property 8: Гистерезис экономии заряда

*For any* последовательности пар (уровень заряда, зарядка) `BatteryEconomy` включает экономию при уровне ниже 15 % без зарядки, выключает её при уровне 20 % и выше или при зарядке и не меняет состояние в промежутке 15–19 %.

**Validates: Requirements 5.6**

### Property 9: Расширение и пикселизация области лица

*For any* рамки лица внутри кадра любого размера `Pixelator.expand` возвращает рамку, которая содержит исходную, увеличена на 20 % по ширине и высоте (с округлением) и обрезана по границам кадра; после `pixelate` каждый блок внутри расширенной рамки имеет один цвет, а пиксели вне рамки не изменены.

**Validates: Requirements 6.1**

### Property 10: Расшифровка речи не покидает Risk_Agent

*For any* дневной расшифровки, содержащей случайный уникальный маркер, после её обработки `KeywordSignSource`, `DangerSignalDetector` и `RiskAgent` ни одна Запись_сессии, ни один `LlmPayload`, ни один элемент Повестки_вечера и ни одна строка журнала тестового логгера не содержит этого маркера; за пределы Risk_Agent уходят только идентификаторы и текстовые метки Признаков.

**Validates: Requirements 6.9, 6.12, 14.5**

### Property 11: Отказ от перезапусков распознавания

*For any* последовательности исходов перезапуска (успех или ошибка) `RecognizerRetryPolicy` прекращает попытки тогда и только тогда, когда в последовательности встретились 3 ошибки подряд; успех сбрасывает счётчик.

**Validates: Requirements 7.5**

### Property 12: Распознавание выключено во время Подсказки

*For any* набора интервалов произнесения `RecognitionGate.mutedIntervals` покрывает каждый интервал от начала произнесения до окончания плюс 500 мс и не покрывает моментов позже 500 мс после окончания последнего произнесения в каждой группе.

**Validates: Requirements 8.2**

### Property 13: Настройки голоса в допустимых границах

*For any* целого значения громкости и любого вещественного значения скорости `VoiceSettings` возвращает громкость в диапазоне 0..100 кратную 10 и скорость в диапазоне 0,5..2,0 кратную 0,1.

**Validates: Requirements 8.5**

### Библиотека сценариев

### Property 14: Обратимость печати и разбора библиотеки

*For any* корректного набора объектов Сценариев `ScenarioParser.parse(ScenarioPrinter.print(set))` возвращает ноль ошибок и набор, эквивалентный исходному: те же идентификаторы, посимвольно равные значения всех полей на всех языках и тот же порядок элементов во всех списках.

**Validates: Requirements 9.11, 9.12**

### Property 15: Некорректные файлы отклоняются, корректные загружаются

*For any* смеси корректных файлов и файлов с одной внесённой ошибкой (синтаксис, отсутствующее поле, значение вне границ 9.1, отсутствующий перевод, повышенный Уровень не выше базового или с неизвестным повышающим Признаком, красный Уровень без эскалации, запрещённое выражение или неизвестная подстановка в Статической_подсказке) Scenario_Parser загружает ровно корректные Сценарии и для каждого испорченного файла возвращает ошибку с именем файла, идентификатором (если он читается) и именем нарушенного поля.

**Validates: Requirements 9.1, 9.5, 9.6, 9.7, 9.8**

### Property 16: Дубликаты идентификаторов

*For any* набора файлов, в котором несколько файлов содержат один идентификатор, при любом порядке передачи файлов загружается Сценарий из файла с лексикографически наименьшим именем, а ошибка дубликата перечисляет все остальные имена файлов.

**Validates: Requirements 9.9**

### Оценка риска и подсказки

### Property 17: Правило выбора Сценария

*For any* библиотеки Сценариев и набора Признаков `ScenarioMatcher.select` совпадает с эталонной реализацией: среди Сценариев, имеющих хотя бы один Признак из набора, Уровень каждого — повышенный при наличии повышающего Признака, иначе базовый; выбирается наибольший Уровень, при равенстве — наименьший идентификатор; без совпадений результат `null`.

**Validates: Requirements 10.1, 10.11**

### Property 18: Детерминированность выбора

*For any* набора Признаков и любой перестановки порядка их поступления в `SignWindow` и `ScenarioMatcher` выбранные Сценарий и Уровень одинаковы.

**Validates: Requirements 10.8**

### Property 19: Монотонность оценки

*For any* наборов Признаков A ⊂ B Уровень, определённый для B, не ниже Уровня, определённого для A (при отсутствии совпадений для A считается, что Уровень A ниже любого).

**Validates: Requirements 10.9**

### Property 20: Итог дневной подсказки ниже красного Уровня

*For any* совпавшего Сценария с Уровнем ниже красного, любого языка и формы обращения и любого поведения `FakeLlmClient` (корректный текст, текст без маркера, текст с запрещённым выражением, текст с неверным форматом, тайм-аут, ошибка HTTP, `DisabledLlmClient`) произнесённый текст — либо ответ LLM, прошедший Response_Filter, проверку маркеров и формат 23.1, либо Статическая_подсказка этого Сценария; если и она не проходит формат, ничего не произносится и записывается срабатывание «отклонено: нарушены ограничения формата»; каждое произнесение записывается с временем, id Сценария, Уровнем, метками Признаков, текстом и источником; при отсутствии API_ключа источник всегда «статическая».

**Validates: Requirements 10.2, 10.4, 10.7, 16.7, 16.11, 23.6**

### Property 21: Красный Уровень обходит LLM и запускает эскалацию

*For any* набора Признаков, совпадающего со Сценарием красного Уровня (включая Признак `danger_signal`), при любом состоянии ограничителя частоты `RiskAgent` не вызывает `LlmClient`, передаёт в Voice_Output Статическую_подсказку Сценария (с подстановкой номера линии помощи или вариант без номера) и вызывает `EscalationManager.onRed`.

**Validates: Requirements 10.3, 18.9, 23.2**

### Property 22: Ограничения частоты подсказок

*For any* последовательности событий (срабатывание, завершение произнесения, «не произнесено», команда отклонения) с произвольными временами `PromptRateLimiter` совпадает с эталонной моделью: Сценарий ниже красного подавляется с причиной «повтор» в течение 600 с после завершения его произнесения, с причиной «отклонение Пользователем» в течение 1800 с после команды, поданной не позднее 30 с после произнесения, с причиной «лимит в час», если в окне 60 минут уже 6 завершённых произнесений; «не произнесено» не учитывается; ни в одном окне 60 минут нет больше 6 завершённых подсказок ниже красного; красный Уровень всегда разрешён.

**Validates: Requirements 10.5, 10.6, 10.10, 10.12, 10.13, 18.9**

### Property 23: Повестка вечера отражает произнесённые подсказки

*For any* последовательности срабатываний Повестка_вечера содержит ровно произнесённые подсказки жёлтого, оранжевого и красного Уровней и все произнесённые подсказки зелёного Уровня с отметкой «успех», а число Положительных_откликов в записи равно числу произнесённых зелёных подсказок.

**Validates: Requirements 10.14, 10.15**

### Правила общения и фильтр

### Property 24: Маркеры предположения в текстах LLM

*For any* текста LLM, требующего маркера (Подсказка жёлтого–красного Уровня или реплика вечера о Сценарии), Response_Filter отклоняет текст тогда и только тогда, когда в нём нет ни одного маркера из Списка_маркеров_предположения языка в любом регистре (при прочих равных и чистом тексте).

**Validates: Requirements 11.1, 11.2**

### Property 25: Форма обращения применяется ко всем текстам

*For any* Сценария и Нейтральной_резервной_формулировки на украинском или русском языке выбор формы `FORMAL` возвращает вариант «вы», а `INFORMAL` — вариант «ты»; `LlmPayload` содержит выбранную форму.

**Validates: Requirements 11.4**

### Property 26: Баланс поощрений и замечаний

*For any* последовательности попыток Положительных_откликов и Замечаний в вечернем диалоге `FeedbackBalance` в каждый момент обеспечивает `positives ≥ 4 × remarks`, а отклонённые Замечания не показываются.

**Validates: Requirements 11.5**

### Property 27: Правовые вопросы и наказание

*For any* текста вопроса, содержащего выражение из Списка_правовых_тем языка внутри случайного окружения, Evening_Dialogue отвечает формулировкой из набора перенаправления к адвокату (для темы наказания — сообщением, что ИИ-агент не решает вопросы наказания, с предложением обсудить с Куратором или адвокатом), не вызывает `LlmClient`, и ответ не содержит выражений категории «юридические гарантии»; то же происходит, когда `FakeLlmClient` помечает вопрос `isLegalQuestion = true`.

**Validates: Requirements 11.6, 11.7, 23.4**

### Property 28: Полнота фильтра

*For any* текста, содержащего хотя бы одно выражение из Списка_запрещённых_выражений любой категории в любой перечисленной словоформе и любом регистре, Response_Filter отклоняет текст, и итоговый показанный или произнесённый текст (после замены) не содержит этого выражения.

**Validates: Requirements 11.8, 17.1, 17.2, 17.9, 23.5**

### Property 29: Неизвестные номера телефонов

*For any* текста с номером телефона Response_Filter отклоняет текст тогда и только тогда, когда нормализованные цифры номера не входят в набор номеров Конфигурации_контактов_помощи, Куратора и Доверенного_лица.

**Validates: Requirements 17.3**

### Property 30: Чужой язык отклоняется

*For any* текста, который `LanguageDetector` уверенно относит к языку, отличному от Выбранного_языка, Response_Filter отклоняет текст; для текстов Выбранного_языка из утверждённых наборов (резервные формулировки, Статические_подсказки) отклонения по языку нет.

**Validates: Requirements 17.4, 19.3**

### Property 31: Правило замены отклонённого текста

*For any* отклонённого текста типа T: если T — Подсказка и Статическая_подсказка проходит фильтр, показывается Статическая_подсказка; иначе — Нейтральная_резервная_формулировка типа T на Выбранном_языке; в Запись_сессии добавляется событие замены с временем, типом T и категорией нарушения.

**Validates: Requirements 17.6, 17.7**

### Вечерний диалог и план

### Property 32: Порядок этапов вечернего диалога

*For any* последовательности вводов Пользователя (оценки, тексты, «Пропустить вопрос», «Завершить диалог») и любого поведения LLM (включая постоянную недоступность) этапы проходят в строго возрастающем порядке 1→6 без пропуска номеров; «Пропустить» отмечает вопрос «пропущен»; «Завершить» в любой момент даёт эффект сохранения уже состоявшейся части; при недоступном LLM диалог доходит до этапа 6 в Базовом_режиме.

**Validates: Requirements 12.2, 12.12, 12.17**

### Property 33: Разбор оценки дня

*For any* строки ввода `RatingParser` возвращает значение тогда и только тогда, когда строка представляет целое число от 1 до 5 (цифрой или словом из списка языка), иначе `null`.

**Validates: Requirements 12.3**

### Property 34: Сначала успехи, затем трудности

*For any* Повестки_вечера все реплики этапа 2 с названными успехами предшествуют любой реплике этапа 3; если в Повестке нет срабатываний выше зелёного, этап 2 содержит положительный итог дня; этап 3 разбирает не более 5 срабатываний в хронологическом порядке, и каждый вопрос содержит название Сценария и время в формате ЧЧ:ММ.

**Validates: Requirements 12.4, 12.5**

### Property 35: Совет по описанной ситуации содержит безопасное действие

*For any* ответа `FakeLlmClient` на разбор ситуации показанный совет содержит хотя бы одно действие из Списка_действий языка; ответ без действия или отклонённый фильтром заменяется советом Базового_режима.

**Validates: Requirements 12.6**

### Property 36: Объяснение «почему ты так сказал?»

*For any* записи о срабатывании объяснение `WhyExplainer` содержит название Сценария, все текстовые метки Признаков, Уровень и название правила общения, по которому выбрана Подсказка.

**Validates: Requirements 12.9**

### Property 37: Вопрос «Что для тебя сейчас важно?»

*For any* прохождения вечернего диалога, дошедшего до конца этапа 3, на этапе 2 или 3 задан вопрос «Что для тебя сейчас важно?» на Выбранном_языке в выбранной форме обращения.

**Validates: Requirements 12.11**

### Property 38: Сигнал опасности прерывает разговор

*For any* этапа вечернего диалога и любого текста, содержащего выражение из Списка_сигналов_опасности (или помеченного LLM `dangerSignal = true`), а также любой дневной расшифровки с таким выражением, система запускает красный Уровень по S11, вечерний этап прерывается, и дальнейшие реплики агента — только фразы поддержки 18.8.

**Validates: Requirements 12.18, 18.7**

### Property 39: Форма Плана_на_завтра

*For any* входных данных и любого ответа LLM итоговый План_на_завтра содержит от 1 до 3 Рекомендаций (или состояние «Рекомендаций нет»), ровно один контакт и от 0 до 3 пунктов «чего избегать»; если хотя бы одна Рекомендация LLM не проходит проверку 13.3 или Response_Filter, итоговый план равен плану Базового_режима.

**Validates: Requirements 13.1, 13.3**

### Property 40: План Базового_режима соответствует эталону

*For any* набора сработавших Сценариев, паттернов и исключений `BasePlanBuilder` совпадает с эталонной реализацией: Безопасные_действия различных Сценариев выше зелёного, порядок — паттерн, Уровень по убыванию, id; не более 3; при одинаковых входах одинаковый результат; без срабатываний выше зелёного — одна общая Рекомендация.

**Validates: Requirements 13.2, 13.8**

### Property 41: Исключение «не подходит» на 168 часов

*For any* набора отметок «не подходит» и момента составления плана ни одна Рекомендация, отмеченная менее 168 часов назад, не входит в план; если исключены все кандидаты, результат — «Рекомендаций нет».

**Validates: Requirements 13.6, 13.9**

### Property 42: Окно показа плана на главном экране

*For any* времени окончания вечернего диалога и текущего момента `HomePlanSelector` показывает план тогда и только тогда, когда текущий момент приходится на следующий календарный день после 00:00 и раньше 23:59 этого дня и следующий вечерний диалог ещё не завершён; Рекомендации с отметкой «не подходит» не показываются.

**Validates: Requirements 13.5**

### Property 43: Не больше двух отложений, третье напоминание без кнопки «Отложить»

*For any* последовательности событий напоминания одних суток (Fire, Snooze, Dismiss, DialogueStarted, DeadlineReached, включая лишние и повторные Snooze) `ReminderPolicy` принимает не больше 2 отложений; эффект `ShowNotification` для показов 1 и 2 имеет `snoozeAllowed = true`, для показа 3 — `snoozeAllowed = false`; Snooze после второго отложения и на показе 3 не меняет состояние и не даёт эффектов; число показов не больше числа принятых отложений плюс 1.

**Validates: Requirements 12.1, 12.20**

### Записи и хранение

### Property 44: Обратимость сериализации Записи_сессии

*For any* Записи_сессии (дневной или вечерней) `RecordCodec.decode(RecordCodec.encode(r)) == r`, включая порядок Пауз, срабатываний, подсказок, реплик и Рекомендаций и часовой пояс каждой отметки времени.

**Validates: Requirements 12.13, 13.4, 14.4, 14.6**

### Property 45: Инварианты записи

*For any* последовательности событий, применённых через `SessionStateMachine` и `SessionRecorder`, итоговая запись проходит `RecordInvariants`: начало не позже окончания, Паузы и реплики внутри интервала сессии, начало каждой Паузы не позже её конца, Паузы не пересекаются, оценка 1..5 или «не указана», `positiveCount ≥ 4 × remarkCount`.

**Validates: Requirements 14.7**

### Property 46: Идемпотентное сохранение без частичных записей

*For any* последовательности сохранений с повторами и случайными отказами хранилища (`InMemorySessionStore` с инъекцией сбоев) в хранилище не больше одной записи на идентификатор, сделано не больше 3 повторных попыток, после неудачи всех попыток записи нет совсем, а ранее сохранённые записи не изменены.

**Validates: Requirements 14.1, 14.9, 15.12**

### Property 47: Восстановление после аварии

*For any* журнала событий открытой записи восстановленная запись содержит все события журнала, её время окончания равно времени последнего события, а причина закрытия «прервано системой».

**Validates: Requirements 5.5, 14.10**

### Property 48: Обратимость шифрования

*For any* массива байтов `AesGcmCipher.decrypt(encrypt(x)) == x`, а изменение любого байта шифротекста приводит к ошибке расшифровки.

**Validates: Requirements 15.9**

### Property 49: Список, удаление и срок хранения

*For any* набора записей список Data_Manager упорядочен по времени начала от новых к старым; после удаления записи она отсутствует в списке, недоступна через `get`, не попадает в экспорт и в вычисления Pattern_Analyzer; удаление по сроку N дней оставляет ровно записи, закончившиеся не раньше чем N дней назад, а без срока ничего не удаляет.

**Validates: Requirements 15.4, 15.5, 15.8, 20.6**

### Property 50: Экспорт содержит только выбранное

*For any* набора записей и непустого выбора файл экспорта содержит ровно выбранные записи с хешами, подписями и открытым ключом и не содержит строки API_ключа.

**Validates: Requirements 15.7**

### Клиент языковой модели

### Property 51: Разрешённый перечень полей запроса

*For any* входа каждого из четырёх построителей `LlmRequestBuilder` (включая случайные дневные расшифровки, номера телефонов, идентификаторы устройства, координаты в окружении) сериализованное тело запроса содержит только ключи разрешённого перечня 16.5, содержит блок правил с Списком_действий и Списком_опор языка и не содержит дневной расшифровки, номеров телефонов, идентификаторов устройства и координат.

**Validates: Requirements 11.3, 16.5, 16.8**

### Property 52: Нет запросов без ключа, согласия или сети

*For any* сочетания (ключ задан, ключ недействителен, Согласие_на_OpenAI, сеть), в котором хотя бы одно условие не выполнено, `OpenAiLlmClient` не вызывает транспорт и возвращает `BaseModeRequired` с соответствующей причиной.

**Validates: Requirements 16.4**

### Property 53: Ошибки ведут в Базовый_режим без повтора

*For any* вида отказа фейкового транспорта (тайм-аут больше 3 с или 10 с по задаче, сетевая ошибка, любой код HTTP кроме 2xx, неверный JSON) результат — `BaseModeRequired`, а транспорт вызван ровно один раз.

**Validates: Requirements 16.6**

### Property 54: Маскирование ключа

*For any* строки ключа длиной не меньше 4 символов результат `ApiKeyMasker.mask` показывает только последние 4 символа исходного ключа и не содержит других его символов.

**Validates: Requirements 16.3**

### Эскалация

### Property 55: Действия по Уровню

*For any* совпадения и языка Escalation_Manager выполняет: зелёный — итоговая Подсказка содержит формулировку из Списка_похвалы (в том числе для S14), без предложения Куратора; жёлтый — только Подсказка; оранжевый — после доставки Подсказки (речью или тихим уведомлением) предложение связаться с Куратором (голосом или текстом по Property 75) и кнопка «Куратор»; красный — уведомление высокого приоритета и экран помощи с Кнопками_звонка.

**Validates: Requirements 18.1, 18.2, 18.3, 18.4, 23.3**

### Property 56: Кнопки звонка и номера помощи

*For any* набора контактов и даты проверки `EscalationPolicy.buttons` для красного Уровня содержит ровно роли с заданными номерами (Куратор, Доверенное_лицо, линия помощи, экстренные службы); Статическая_подсказка S11 содержит номер линии помощи тогда и только тогда, когда он задан; `staleWarning` истинно тогда и только тогда, когда проверка номера старше 180 дней.

**Validates: Requirements 18.11, 18.12, 18.13**

### Property 57: Уведомление Куратора только с согласием и минимальным содержимым

*For any* состояния Согласия_на_уведомление_куратора и исхода отправки при красном Уровне `CuratorNotifier.notify` вызывается тогда и только тогда, когда согласие включено, получает только название Сценария и время, а статус в записи — «не включено», «отправлено» или «не доставлено» в соответствии с исходом.

**Validates: Requirements 18.5, 18.6**

### Property 58: Событие эскалации без номеров телефонов

*For any* контактов и нажатых кнопок событие эскалации в Записи_сессии содержит время, Уровень, id Сценария, показанные кнопки, нажатые роли и статус уведомления и не содержит цифр ни одного номера контакта.

**Validates: Requirements 18.10**

### Property 59: Расписание фраз поддержки

*For any* времени открытия экрана помощи, текущего момента и момента нажатия кнопки звонка или «Мне лучше» `SupportPhraseScheduler` разрешает не более 10 фраз (произнесённых или показанных текстом), с интервалом не меньше 60 с, и ни одной после нажатия.

**Validates: Requirements 18.8**

### Локализация, история и подпись

### Property 60: Неполные языки не предлагаются

*For any* набора языковых пакетов, в котором у языка отсутствует хотя бы один Языковой_список, текст интерфейса или локализованное поле Библиотеки_сценариев, `availableLanguages` не содержит этот язык, а полные языки содержит.

**Validates: Requirements 19.5**

### Property 61: Статистика и паттерны соответствуют эталону

*For any* набора Записей_сессий и момента `PatternAnalyzer` совпадает с эталонным подсчётом: число срабатываний по Сценариям, распределение по частям суток и дням недели, средняя оценка и доля выполненных Рекомендаций за последние 30 дней; паттерн отмечен ровно для Сценариев выше зелёного, сработавших не меньше 3 раз за последние 7 дней.

**Validates: Requirements 20.2, 20.4**

### Property 62: Сводка истории ограничена и не содержит реплик

*For any* набора записей с репликами Пользователя, содержащими уникальные маркеры, Сводка_истории не длиннее 2000 символов и не содержит ни одного маркера.

**Validates: Requirements 20.3**

### Property 63: Детерминированность анализа истории

*For any* набора Записей_сессий и любой его перестановки `PatternAnalyzer` возвращает одинаковые паттерны и посимвольно одинаковую Сводку_истории.

**Validates: Requirements 20.5**

### Property 64: Целостность подписанного Итога_дня

*For any* Итога_дня подпись канонической сериализации проверяется как «целостность подтверждена», а после изменения любого поля Итога_дня (оценка, любой элемент «что получилось», «трудные моменты», любой Рекомендации или пункта «чего избегать») — как «целостность нарушена»; каноническая сериализация не зависит от порядка ключей во входном JSON.

**Validates: Requirements 21.3**

### Приёмка сценариев

### Property 65: Формат итоговой Подсказки для всей библиотеки

*For any* Сценария встроенной Библиотеки_сценариев, Поддерживаемого_языка, формы обращения и ответа `FakeLlmClient` итоговая произнесённая Подсказка содержит не более 2 предложений, ровно одно действие из Списка_действий, не более одной опоры из Списка_опор и проходит Response_Filter; либо Подсказка не произносится и это записано.

**Validates: Requirements 23.1**

### Вечернее напоминание

### Property 66: Время каждого показа напоминания

*For any* суток D, Времени_вечернего_диалога, часового пояса (включая даты перехода на летнее и зимнее время) и последовательности нажатий «Отложить» с произвольными задержками первый показ планируется на `ReminderPolicy.firstFireAt(D, время, пояс)`, то есть на выбранное местное время суток D, а показ n+1 — ровно на момент n-го нажатия «Отложить» плюс 60 минут; отсюда время показа n не раньше `firstAt + 60 мин × (n − 1)` и равно ему, когда «Отложить» нажимается в момент показа; отложенный показ после 00:00 по-прежнему относится к суткам D.

**Validates: Requirements 12.1, 12.19**

### Property 67: Ровно один итог за сутки

*For any* последовательности событий напоминания суток D, завершённой событием срока, журнал суток D содержит ровно один итог, совпадающий с эталонной моделью: «начат», если DialogueStarted произошёл до фиксации итога; иначе «пропущен» с причиной «смахнуто без отложения», «смахнуто третье» или «не начат до срока»; срок равен 23:59 суток D или, если отложенный показ суток D приходится позже, моменту этого показа плюс 60 минут; после итога нет ни одного эффекта `ShowNotification` и `ScheduleAlarm` для суток D, а DialogueStarted отменяет запланированный будильник и видимое уведомление; журнал содержит все показы и отложения с их временем.

**Validates: Requirements 12.21, 12.22**

### Property 68: Каждое напоминание показывается ровно один раз

*For any* чередования событий Fire от двух источников (таймер Sensor_Service и будильник `AlarmManager`) с дублями, опозданиями и устаревшими ключами, обработанного `ReminderController` с `InMemoryReminderLogStore`, для каждого ключа (D, n) эффект `ShowNotification` выдан не больше одного раза, показаны только ожидаемые по состоянию номера, а журнал не содержит повторных показов одного номера.

**Validates: Requirements 12.25**

### Приватный вывод Подсказок

### Property 69: Классификация маршрута: динамик и колонки никогда не приватны

*For any* списка устройств маршрута (любые `OutputKind`, включая пустой список и смешанные маршруты) и любой карты ответов Пользователя `AudioOutputClassifier.route` возвращает `Private` тогда и только тогда, когда список не пуст и каждое устройство либо приватно по типу (проводные наушники и гарнитура, USB-гарнитура, BLE-гарнитура, слуховой аппарат), либо относится к `BLUETOOTH_CLASSIC` или `USB_OTHER` с ответом `PRIVATE`; встроенный динамик, слуховой динамик телефона, BLE-колонка, широковещательный BLE и устройство без ответа или с ответом `NOT_PRIVATE` всегда дают `NotPrivate`, а устройства без ответа перечислены в `needsAnswer`. Дополнительно (API 30–32) `AudioOutputClassifier.routeFromConnected` для любого списка подключённых выходов и любой карты ответов возвращает `Private` тогда и только тогда, когда среди выходов есть хотя бы один приватный и ни один другой внешний выход (любой, кроме встроенного динамика и слухового динамика телефона) не классифицирован как `NOT_PRIVATE` или `NEEDS_ANSWER`; встроенный динамик и слуховой динамик телефона при этом никогда не делают маршрут приватным.

**Validates: Requirements 8.3**

### Property 70: Решение и запасной путь доставки дневной Подсказки

*For any* состояния маршрута, громкости 0..100, готовности TTS, текста, языка и исхода речи фейкового `VoiceOutput` (`Completed`, `RouteLost`, `Failed`, `NotStarted`) `PrivatePromptOutput.deliver` вызывает `speak` не более одного раза и только с `PRIVATE_ONLY`, только при `RouteState.Private`, громкости больше 0 и `READY`; во всех остальных случаях речь не запускается, а `SilentPromptNotifier.show` вызывается ровно один раз с полным исходным текстом не позднее 2 с виртуального времени; `RouteLost` и `Failed` дают ровно одно тихое уведомление с полным текстом и без повторной речи; `Completed` даёт `Spoken` без уведомления; `NotStarted` или отказ публикации дают `NotDelivered`.

**Validates: Requirements 5.7, 8.1, 8.3, 8.4, 8.7, 8.8, 8.9**

### Property 71: Содержимое и канал Тихого_уведомления_подсказки

*For any* текста Подсказки, языка и состояния устройства (заблокировано или нет, режим звука `NORMAL`/`VIBRATE`/`SILENT`, «Не беспокоить» включён или нет) `SilentPromptPolicy.spec` выбирает канал со звуком тогда и только тогда, когда режим звука `NORMAL` и «Не беспокоить» выключен; заголовок и публичная версия всегда равны нейтральному заголовку Выбранного_языка; текст равен полному тексту Подсказки тогда и только тогда, когда устройство не заблокировано, а в заблокированном состоянии текст и публичная версия не содержат ни одного символа Подсказки, кроме совпадающих с нейтральным заголовком.

**Validates: Requirements 8.9, 8.10, 8.11, 8.13**

### Property 72: Экран блокировки и разблокировка

*For any* последовательности событий (новая Подсказка, блокировка, выключение экрана, разблокировка, закрытие уведомления Пользователем) `PromptNotificationTracker` в каждый момент блокировки не публикует ни одного уведомления с текстом Подсказки; после каждого события разблокировки каждое ещё активное уведомление перепубликовано под своим id с полным текстом своей Подсказки, закрытые уведомления не публикуются снова, а перепубликации никогда не повторяют звук и вибрацию (`alert = false`).

**Validates: Requirements 8.11, 8.14**

### Property 73: Распознавание останавливается только при речи

*For any* последовательности доставок с произвольными исходами (речь завершена, тихое уведомление до речи, отключение маршрута во время речи, ошибка TTS) интервалы, в которые `RecognitionGate` не передаёт аудио, покрывают только интервалы фактической речи плюс 500 мс после их окончания или прекращения; доставка, в которой речь не начиналась, не создаёт ни одного такого интервала.

**Validates: Requirements 8.2, 8.12**

### Property 74: Тихое уведомление засчитывается как доставка

*For any* последовательности срабатываний и исходов доставки `RiskAgent` с фейковым `PromptOutput`, замена любого исхода `Spoken` на `SilentNotification` с тем же моментом не меняет решений ограничителя частоты, Повестки_вечера, числа Положительных_откликов, окна команды отклонения и записей о срабатываниях, кроме поля `delivery`; исход `NotDelivered` записывается как «не произнесено», не повторяется и не учитывается в повторе Сценария и лимите в час.

**Validates: Requirements 10.5, 10.6, 10.7, 10.10, 10.13, 10.14, 10.15, 10.16**

### Property 75: Реплики эскалации следуют правилу приватного вывода

*For any* последовательности состояний маршрута и исходов речи, пока открыт экран помощи красного Уровня или выполняется предложение оранжевого Уровня, каждая плановая фраза поддержки либо произносится через `speak(…, PRIVATE_ONLY)` при `RouteState.Private`, либо показывается текстом через `HelpUi.showSupportPhrase` (в том числе сразу после `RouteLost`), и ни одна не уходит в `SilentPromptNotifier` или `speak(…, ANY)`; предложение связаться с Куратором произносится только при приватном маршруте, иначе передаётся текстом в `HelpUi.showOrangeOffer` вместе с Кнопкой_звонка «Куратор».

**Validates: Requirements 18.3, 18.8, 18.14**

## Error Handling

Общий принцип: отказ компонента не останавливает Активную_сессию и вечерний диалог (16.11), непроверенный текст никогда не показывается и не произносится, и каждый отказ фиксируется в Записи_сессии без персональных данных.

| Источник отказа | Обнаружение | Реакция | Требования |
| --- | --- | --- | --- |
| Сохранение согласия | исключение DataStore | сообщение, согласие не получено, экран согласия со снятой отметкой | 1.6 |
| Разрешения | результат `ActivityResult`, `shouldShowRequestPermissionRationale` | режим с одним датчиком, отказ запуска или переход в настройки | 2.2–2.8 |
| Уведомления запрещены | `NotificationManager.areNotificationsEnabled()`, исключение `startForeground` | сессия не запускается, сообщение с инструкцией | 2.6, 4.9 |
| Индикатор смахнут или сервис остановлен | `deleteIntent`, `onDestroy`, `onTaskRemoved` | захват прекращается за 1 с, сессия закрыта | 4.10, 5.5 |
| Камера занята | `CameraState.ERROR_CAMERA_IN_USE` и др. | без камеры, статус в индикаторе, повтор каждые 60 с | 5.4 |
| Микрофон занят, звонок | `ERROR_AUDIO`, `ERROR_RECOGNIZER_BUSY`, режим `AudioManager` | без микрофона, статус, возобновление ≤ 5 с | 5.8 |
| FaceAnonymizer | исключение ML Kit, тайм-аут 500 мс | кадр отброшен, память освобождена ≤ 100 мс | 6.3 |
| Распознавание речи | `onError` | перезапуск ≤ 2 с; 3 ошибки подряд — голос недоступен до конца сессии | 7.3, 7.5 |
| Нет офлайн-языка | `checkRecognitionSupport` | сообщение, сессия только с камерой | 7.4 |
| TTS не готов, недоступен или без голоса языка | `onInit` ≠ SUCCESS за 5 с, `setLanguage` = false, `readiness ≠ READY` | каждая Подсказка — Тихое_уведомление_подсказки ≤ 2 с, без голоса другого языка, до перезапуска или смены языка | 8.7, 8.9 |
| Ошибка синтеза до или во время речи | `UtteranceProgressListener.onError`, `speak` отклонён, отказ аудиофокуса | `SpeakResult.Failed` → Тихое_уведомление_подсказки с полным текстом ≤ 2 с, речь не повторяется | 8.8 |
| Нет Приватного_аудиовывода | `RouteState.NotPrivate` (динамик, колонка, пустой маршрут) | речь не запускается, Тихое_уведомление_подсказки ≤ 2 с, распознавание не останавливается | 8.3, 8.9, 8.12 |
| Неизвестное Bluetooth- или USB-устройство | `DeviceClass.NEEDS_ANSWER` | считается неприватным; один вопрос «Это наушники или очки?» за подключение; ответ хранится, меняется в настройках | 8.3 (О10) |
| Наушники отключены во время речи | `onAudioDevicesRemoved`, `ACTION_AUDIO_BECOMING_NOISY`, маршрут стал неприватным | `TextToSpeech.stop()` ≤ 1 с, без переключения на другое устройство, `RouteLost` → полный текст тихим уведомлением ≤ 2 с | 8.4 |
| Громкость Voice_Output 0 % | настройка `ttsVolumePercent = 0` | речь не запускается, Тихое_уведомление_подсказки | 8.9 |
| Беззвучный режим, вибрация, «Не беспокоить» | `getRingerMode()`, `getCurrentInterruptionFilter()` | канал `prompts_quiet` без звука; вибрация и всплывающий показ — по правилам системы; в `RINGER_MODE_SILENT` система вибрацию подавляет (ОД5) | 8.10, 8.13 |
| Экран заблокирован или выключен | `isKeyguardLocked()`, `!isInteractive()`, `ACTION_SCREEN_OFF` | уведомление только с нейтральным заголовком; после `ACTION_USER_PRESENT` — полный текст ≤ 1 с без повторного сигнала; если процесс завершён — текст в Записи_сессии (ОД6) | 8.11, 8.14 |
| Тихое уведомление не опубликовано | `areNotificationsEnabled() == false`, канал отключён, `SecurityException` | `NotDelivered`, срабатывание «не произнесено», без повтора | 10.13 |
| Потеря аудиофокуса | `OnAudioFocusChangeListener` | остановка, продолжение с последнего слова ≤ 2 с после освобождения; для Подсказки — только если маршрут всё ещё приватный, иначе тихое уведомление | 5.9, 8.4 |
| Приватный вывод пропал на экране помощи | `RouteState.NotPrivate`, `RouteLost` во время фразы | фраза поддержки текстом на экране помощи, без звука; уведомление высокого приоритета и кнопки не меняются | 18.8, 18.14 |
| Библиотека сценариев | `ScenarioError` | некорректные пропущены; ни одного — `BuiltInLibrary`; ошибки на экране «О приложении» в отладочной сборке | 9.5–9.10 |
| LLM | `BaseModeReason` | Статическая_подсказка или шаблон Базового_режима, без повтора; `KEY_INVALID` — однократное сообщение | 16.4, 16.6, 16.9 |
| Фильтр | `Reject`, тайм-аут 300 мс | замена по правилу 17.6 / 17.8, событие замены | 11.2, 17.6–17.8 |
| Формат Подсказки | `FormatReport.ok = false` | Статическая_подсказка; если и она не проходит — молчание и запись | 10.4 |
| Уведомление Куратора | `notify` → `false` или исключение | статус «не доставлено», сообщение, кнопки остаются | 18.6 |
| Номера помощи не заданы | `HelpContacts` | кнопка скрыта, вариант S11 без номера, сообщение в настройках | 18.11, 18.13 |
| Сохранение записи | `SaveResult.Failed` | до 3 повторов с интервалом ≥ 1 с, транзакция без частичных данных, сообщение | 14.9, 15.12 |
| Сохранение вечера или плана | `SaveResult.Failed` | содержимое остаётся в памяти, кнопка «Повторить» | 12.16, 13.10 |
| Аварийное завершение | открытые записи в `open_events` при запуске | закрытие по последнему событию, уведомление о новой сессии ≤ 5 с | 5.5, 14.10 |
| Ключ Keystore недействителен | `KeyPermanentlyInvalidatedException`, `AEADBadTagException` | сообщение, предложение «Удалить все данные», без автоудаления | 15.11 |
| Защита входа | отложена (ОД7) | проверки биометрии и экрана блокировки в этой версии нет | 15.3, 15.10 |
| Подпись | исключение `Signature` | сообщение, Итог_дня с отметкой «без подписи» | 21.5 |
| Нет разрешения на Точный_будильник | `canScheduleExactAlarms() == false`, `SecurityException` при `setExactAndAllowWhileIdle` | неточный будильник `setAndAllowWhileIdle`, предупреждение в настройках; при первой настройке — экран пояснения | 12.23, 12.24 |
| Разрешение на Точный_будильник отозвано | Android отменяет точные будильники приложения | при следующем `replan()` (запуск процесса) — неточный будильник и предупреждение; при повторной выдаче `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` → `replan()` с точным будильником | 12.24 |
| Перезагрузка или принудительная остановка | будильники сброшены системой, нет `RECEIVE_BOOT_COMPLETED` | восстановление плана при следующем запуске Companion_App; если первый показ суток уже в прошлом, а итога нет — напоминание показывается сразу, если срок суток не истёк, иначе итог «пропущен»; пояснение в настройках | 12.1, 12.21 |
| Смена часового пояса или времени устройства | `TIMEZONE_CHANGED`, `TIME_SET` | `replan()`: ещё не показанное первое напоминание пересчитывается в новом поясе; сутки D и уже назначенные отложения (абсолютное время) не меняются | 12.1, 12.19 |
| Двойное срабатывание (сервис и будильник) | `claimShow` вернул `false` | второй источник ничего не показывает | 12.25 |
| Сохранение Журнала_напоминаний | исключение Room, `KEY_UNAVAILABLE` | уведомление всё равно показывается, запись журнала повторяется при следующем событии из состояния в памяти; claim пишется первым, поэтому дубль не возникает | 12.21, 12.25 |
| Нет перевода политики или реквизитов | lint `MissingTranslation`, `BrandingStringsTest`, `PrivacyPolicyContentTest` | сборка падает; во время работы отказа нет: тексты в ресурсах APK, сеть не нужна | 24.10, 25.1, 25.19 |
| Метаданные в ресурсах логотипа | `LogoAssetsTest` | сборка падает до выпуска APK; ресурсы пересоздаются скриптом `tools/make_logo_assets.py` | 24.4, 24.5 |
| Новая Версия_политики | `ConsentPolicy.isValid` = `false` из-за другой `textVersion` | экран согласия со снятой отметкой и новой версией, Sensor_Service не запускается до подтверждения | 25.18, 1.10 |

Журналирование: в журнал приложения пишутся только коды ошибок и идентификаторы компонентов. Тексты Подсказок, реплик, расшифровки, номера и API_ключ в журнал не попадают. Для этого `:core` использует собственный интерфейс `AppLogger` с методами, принимающими только `enum`-коды и числа; реализация для Android вызывает `Log` только в отладочной сборке.

## Testing Strategy

### Подход

Используются два взаимодополняющих вида тестов:

- **Property-based тесты** (Kotest `kotest-property`) в `:core` проверяют свойства 1–75 на сгенерированных входах. Они покрывают основную логику решений.
- **Примеры и интеграционные тесты** проверяют конкретные сценарии, платформенное поведение Android и содержимое библиотеки. Их немного: большие пространства входов покрывают свойства.

PBT подходит этой системе, потому что её ядро — чистые функции с большим пространством входов: разбор и печать JSON, выбор по наборам Признаков, ограничители по последовательностям событий, фильтр текстов, сериализация записей, подпись. Для платформенного слоя (CameraX, ML Kit, SpeechRecognizer, TTS, Keystore, уведомления) PBT не применяется: это поведение внешних компонентов, и 100 повторов не найдут больше ошибок, чем 1–3 примера.

### Настройка property-based тестов

- Библиотека: Kotest Property (`io.kotest:kotest-property`), раннер JUnit 5 в `:core`. Свой фреймворк PBT не пишется.
- Каждое свойство реализуется **одним** property-тестом с минимум 100 итерациями: `checkAll(PropTestConfig(iterations = 100), ...)`; для свойств модели (17, 22, 40, 61, 67, 69, 72) — 500 итераций.
- Каждый тест помечается комментарием формата:
  `// Feature: companion-app, Property 22: Ограничения частоты подсказок`
- Фиксированное зерно генератора выводится при падении (`PropTestConfig(seed = ...)` для воспроизведения), сжатие (shrinking) включено.
- Генераторы в `core/src/testFixtures`: `Arb.scenario()`, `Arb.library()`, `Arb.signSet(library)`, `Arb.languagePack()`, `Arb.textWithForbidden(pack)`, `Arb.sessionEvents()`, `Arb.sessionRecord()`, `Arb.eveningRecord()`, `Arb.daySummary()`, `Arb.llmBehavior()`, `Arb.timestamps(zone)`, `Arb.reminderEvents()` (Fire от двух источников с дублями, Snooze с задержками до 70 минут, Dismiss, DialogueStarted, DeadlineReached), `Arb.reminderDay()` (включая даты перехода на летнее и зимнее время в `Europe/Kyiv` и время напоминания после 23:00). `InMemoryReminderLogStore` с инъекцией сбоев — в `testFixtures`. Для приватного вывода: `Arb.outputDevices()` (все `OutputKind`, пустой и смешанный маршрут, повторяющиеся ключи), `Arb.deviceAnswers()`, `Arb.deviceAlertState()`, `Arb.lockEvents()` (блокировка, выключение экрана, разблокировка, закрытие уведомления), `Arb.deliveryOutcomes()`; фейки `FakeVoiceOutput` (программируемые `SpeakResult`, флаг `speaking` только во время «речи»), `FakeSilentPromptNotifier`, `FakePromptOutput`. Тексты включают кириллицу трёх языков, апострофы, смешанный регистр и пунктуацию.
- Время только через `FakeClock`; `runTest` с виртуальным временем для тайм-аутов 3 с / 10 с / 300 мс.

### Примеры и граничные случаи (unit-тесты `:core`)

- Вечерний диалог по шаблонам Базового_режима: полный проход, ввод «7» для оценки с повтором, «Пропустить», «Завершить» на этапе 3, нераспознанная реплика (12.3, 12.12, 12.15).
- `WhyExplainer`, `SituationAdvisor.baseAdvice` с совпадением и без (12.7, 12.10).
- `ConsentPolicy.canConfirm`, сохранение согласия с отказом хранилища (1.3, 1.6).
- `LlmClientSelector`: смена согласия применяется к запросам позже 1 с (1.13).
- `SessionStateMachine`: пауза на 15/30/60 минут с сигналом, `ResumeFailed` (3.6, 3.10).
- Фильтр: тайм-аут 300 мс с медленным детектором (17.5, 17.8).
- Напоминание по умолчанию: 21:00 → «Отложить» → 22:00 → «Отложить» → 23:00 без кнопки → смахнуто → «пропущен»; без действий до 23:59 → «пропущен»; диалог начат из приложения в 20:30 → будильник отменён, «начат» (12.20–12.22).
- Напоминание в 23:30 с отложением на 00:30: показ относится к суткам D, срок продлён до 01:30 (конфликт 6).

### Проверки контента (запускаются в `./gradlew check`)

`ContentValidationTest` в `:core` читает реальные `scenarios/`, `lang/` и `config/`:

- 14 Сценариев S01–S14 с Уровнями из 9.3, каждый в отдельном файле, разбор без ошибок (9.2, 9.3).
- Все Нейтральные_резервные_формулировки всех языков проходят Response_Filter (17.10).
- Все Статические_подсказки проходят формат 23.1; нарушения выводятся списком для редактора (ОД3).
- Все Безопасные_действия начинаются со слова из `imperativeStarts` и содержат одно действие.
- Тестовый набор правовых вопросов `lang/test-legal-questions.{tag}.txt` даёт перенаправление к адвокату (23.4).
- `BuiltInLibrary` равна содержимому `scenarios/`.
- Добавление тестового языка `xx` из папки фикстур делает его доступным без изменения кода (19.6).
- Производительность: разбор 500 сгенерированных файлов быстрее 2 с на JVM (9.4, ориентир для устройства).

### Тесты Android-модулей

| Модуль | Вид | Что проверяется |
| --- | --- | --- |
| `:sensors` | instrumented | `FaceAnonymizer` на наборе фикстур с лицами: после пикселизации ML Kit не находит лиц в областях (6.4); отбрасывание кадра при сбое детектора (6.3); после остановки сессии в `filesDir`, `cacheDir` нет файлов изображений или аудио (6.6) |
| `:sensors` | instrumented | `SensorService`: индикатор до захвата ≤ 1 с, «Пауза» и «Стоп» ≤ 1 с, смахивание завершает сессию (4.2, 4.5, 4.6, 4.10) |
| `:speech` | instrumented | офлайн-распознавание в режиме полёта, проверка `checkRecognitionSupport`, TTS для трёх языков (6.7, 7.1, 7.4, 8.1) |
| `:speech` | JVM с фейками + Robolectric | `TtsVoiceOutput`: `onPrivateRouteLost()` останавливает движок и возвращает `RouteLost`, речь `ANY` не прерывается; после `GAIN` при неприватном маршруте — `RouteLost` (5.9, 8.4). `AudioDeviceKinds`: каждая константа `AudioDeviceInfo.TYPE_*` попадает в ожидаемый `OutputKind`. `AndroidSilentPromptNotifier` через `ShadowNotificationManager`: канал по режиму звука и «Не беспокоить», нейтральное уведомление при `isKeyguardLocked`, перепубликация с текстом после `ACTION_USER_PRESENT` (8.10, 8.11, 8.13, 8.14) |
| `:speech` | ручная проверка на устройстве | проводные наушники, Bluetooth-наушники, Bluetooth-колонка, аудиоочки, колонка и наушники одновременно: речь только в приватное устройство, с колонкой — тихое уведомление; выдёргивание наушников посреди фразы — остановка без звука из динамика ≤ 1 с; экран блокировки при системной настройке «показывать всё содержимое» — только «Подсказка от Спутника» (8.3, 8.4, 8.11) |
| `:llm` | JVM + MockWebServer | URL `https://api.openai.com`, заголовок авторизации, модель из настроек, `store: false`, `json_schema`, 401 → `KEY_INVALID` (16.1, 16.9, 16.10) |
| `:data` | Robolectric + instrumented | Room-транзакции, `KeystoreAesCipher` и `KeystoreEcSigner` на устройстве, экспорт через `FileProvider`, `RetentionWorker` (15.1, 15.7, 15.8, 21.2) |
| `:app` | Robolectric | `EveningReminderScheduler`: при `canScheduleExactAlarms() = true` через `ShadowAlarmManager` виден точный будильник на нужное время, при `false` — неточный и предупреждение в настройках (12.1, 12.24); `ReminderReceiver` на `TIMEZONE_CHANGED`/`TIME_SET` вызывает `replan()`; уведомление третьего показа без действия «Отложить»; «Начать» — `PendingIntent` на Activity (12.20) |
| `:sensors` | instrumented | во время Активной_сессии напоминание показывается таймером сервиса один раз, будильник того же номера после этого не показывает второе уведомление (12.25) |
| `:ui` | Compose UI | экран пояснения точного будильника при первой настройке, кнопка открывает `ACTION_REQUEST_SCHEDULE_EXACT_ALARM` (12.23) |
| `:app` | smoke | объединённый манифест содержит ровно разрешения 2.5 (включая `SCHEDULE_EXACT_ALARM`, без `RECEIVE_BOOT_COMPLETED`, `USE_EXACT_ALARM`, `BLUETOOTH_CONNECT` и `VIBRATE`); длительность `res/raw/prompt_chime.ogg` не больше 2 с, вибрация каналов `prompts` и `prompts_quiet` в пределах 200–500 мс (8.9); `allowBackup=false` и правила извлечения данных (15.2); APK и `BuildConfig` не содержат строк, похожих на ключ OpenAI (`sk-`) (16.2); `:core`, `:sensors`, `:speech`, `:data`, `:ui` не зависят от OkHttp (6.8) |
| `:ui` | Compose UI | экран согласия с шестью разделами на трёх языках и снятой отметкой (1.1, 1.2), выбор языка до согласия (19.2), экран «О приложении» (22.3, 22.4), «Рекомендаций на сегодня нет» (13.9) |
| `:app` | JVM | `LogoAssetsTest`: в PNG-ресурсах логотипа только блоки `IHDR`, `PLTE`, `tRNS`, `IDAT`, `IEND`, файлов JPEG/JFIF нет (24.4, 24.5) |
| `:ui` | Robolectric | `BrandingStringsTest`: реквизиты на трёх языках, точный русский текст 24.6, неизменные названия, номера и адрес, отсутствие слов Web3, токенов и блокчейна (24.6, 24.7, 24.9, 24.10). `PrivacyPolicyContentTest`: все разделы на трёх языках, реквизиты, версия и дата, `ConsentText.VERSION` содержит Версию_политики (25.15, 25.17, 25.19) |
| `:ui` | Compose UI | логотип на `LanguageScreen` и `AboutScreen` (24.2, 24.3); `privacy` открывается с экрана согласия, «О приложении» и настроек; после возврата на экран согласия отметка сохранена; строка версии политики на экране согласия (24.8, 25.2–25.5, 25.16) |

Для Требований 24 и 25 новых свойств PBT нет: это статические ресурсы и навигация, поведение не меняется от входа, и 100 повторов не найдут больше ошибок, чем пример на каждый язык. Повторный показ согласия при новой Версии_политики (25.18) покрыт существующим свойством `ConsentPolicy` для 1.10, потому что Версия_политики входит в `textVersion`.

### Документация

- `README.md` содержит раздел «Библиотека сценариев — черновик», где сказано, что Сценарии и Языковые_списки требуют проверки психологом и юристом, знающими практику Украины (УДО, служба пробации), и что исследования в основе — в основном из США, Канады и Европы (22.1).
- `.kiro/steering/ethics-and-dialogue.md` составлен из разделов 0 и 4 Документа_предметной_области (22.2) и подключается как steering-файл `inclusion: always` для дальнейшей работы Kiro.
- Smoke-тест проверяет наличие обоих файлов и раздела в README.
