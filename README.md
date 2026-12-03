# FRANKENSTEIN’S RAY OF FREEDOM (`Companion`)

![Preview](docs/preview.jpg)

**FRANKENSTEIN’S RAY OF FREEDOM** (`Companion` / `ЛУЧ СВОБОДЫ ФРАНКЕНШТЕЙНА` / `ПРОМІНЬ СВОБОДИ ФРАНКЕНШТЕЙНА`) is a privacy-first Android support application (`Android 11–15`, `minSdk 30`, `targetSdk 35`) for people under supervision (parole / probation). It stitches together on-device computer vision, speech recognition, private audio-route detection, a deterministic motivational-interviewing state machine, hardware-backed cryptography, and optional filtered LLM guidance into a calm day-and-evening companion.

Built for **Kiroween 2026** (Category: **Frankenstein**) by **NGO Center for Digital Trust** (under **MIRACLE DROPLET MD**).

---

## Why "Frankenstein"?

Instead of relying on a single cloud backend, the app stitches together seven independent Kotlin/Android modules into one offline-capable system:

| Module | Role | Key Technologies |
| --- | --- | --- |
| `:core` | Pure Kotlin domain & safety engine (zero Android dependencies) | `ScenarioMatcher` (`S01`–`S14`), `RiskAgent`, `EscalationManager`, 6-stage `EveningDialogueMachine`, `ResponseFilter`, `FormatChecker`, `AudioOutputClassifier`, `SpeechDisclosure`, `BasePlanBuilder` |
| `:sensors` | On-device perception during user-started sessions | Foreground `SensorService` (`camera\|microphone`), CameraX, ML Kit Face Detection + `FaceAnonymizer` (faces blurred before analysis), ML Kit Image Labeling, loudness & keyword detectors |
| `:speech` | Private voice input & output | On-device `SpeechRecognizer` (API 33+ segmented / API 31–32 on-device / API 30–32 `EXTRA_PREFER_OFFLINE` fallback), `TextToSpeech`, `PrivateAudioRoute` (`route` on API 33+, `routeFromConnected` on API 30–32), lock-screen-safe silent notifications |
| `:data` | Encrypted local persistence & signing | Room + SQLite, AES-256-GCM via Android Keystore (`EncryptedSessionStore`), `SHA256withECDSA` signed day summaries (`KeystoreEcSigner`), DataStore, `allowBackup="false"`, `RecordExporter` |
| `:llm` | Optional natural-language enhancement | `OpenAiLlmClient` over OkHttp (`store: false`, strict JSON schema), `LlmClientSelector` (defaults to offline Base Mode whenever key, consent, or network is absent, or after HTTP 401) |
| `:ui` | Multilingual Jetpack Compose UI | English, Russian, Ukrainian (`uk`, `ru`, `en`), consent & API 30–32 speech disclosure, offline Privacy Policy v1.1, evening review, encrypted records viewer, help escalation screen |
| `:app` | Wiring, reminders & E2E verification | Hilt DI (`KSP`), WorkManager retention purge, `AlarmManager` evening reminders, debug Demo Panel (`S02`, `S04`, `S09`, `S11`, `S14`), Hilt + `MockWebServer` E2E tests |

---

## How Kiro Was Used

- **Spec-Driven Development** (`.kiro/specs/companion-app/`):
  - [`requirements.md`](.kiro/specs/companion-app/requirements.md) — numbered EARS acceptance criteria covering consent, permissions, privacy, speech routing, crisis escalation, and Android 11–14 compatibility.
  - [`design.md`](.kiro/specs/companion-app/design.md) — module architecture, state machines, cryptographic formats, and API-level fallbacks.
  - [`tasks.md`](.kiro/specs/companion-app/tasks.md) — wave-ordered implementation and verification plan.
- **Ethical & Dialogue Steering** (`.kiro/steering/ethics-and-dialogue.md`):
  - Enforces non-judgmental probabilistic phrasing (*"perhaps"* / *"похоже"* / *"можливо"*), ≥4:1 positive-to-remark balance, immediate crisis escalation, and strict legal-question redirection (*the AI agent is not a lawyer*).
- **Property-Based Testing (PBT)**:
  - Kotest property generators (`Arb`) in `core/src/testFixtures/` and unit/property suites verify `ResponseFilter`, `AudioOutputClassifier`, `RecordCodec`, `EveningDialogueMachine`, `PromptRateLimiter`, `SummarySigner`, and content invariants across `S01`–`S14`.

---

## Screenshots

Redmi 9 (Android 11) verification screenshots will be placed in [`docs/screenshots/`](docs/screenshots/).

---

## Build & Test

### Prerequisites
1. JDK 17 (`JAVA_HOME`)
2. Android SDK (`local.properties` in project root, not committed):
   ```properties
   sdk.dir=C\:\\path\\to\\android-sdk
   ```

### Run Tests & Build Debug APK (Offline Base Mode — No API Key Required)
```bat
gradlew.bat :core:test testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Install the debug APK onto a connected Android 11+ device:
```bat
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

### API Key OpenAI
No OpenAI API key is stored in the repository. In Base Mode the app works completely offline without an API key; users can optionally enter their own key and opt in via Settings.

---

## Draft Clinical & Legal Notice (Черновик библиотеки сценариев)

Библиотека сценариев (`scenarios/S01`–`S14`) и тексты политики конфиденциальности являются **черновиком** для демонстрации и не должны использоваться с реальными людьми без проверки специалистами:
- Библиотеку должны проверить психолог и юрист, знающие практику Украины (УДО, служба пробации).
- Номера линии помощи и экстренных служб в `config/help-contacts.json` нужно подставить актуальные и проверенные.
- ИИ-агент не является юристом, не даёт юридических гарантий и не решает вопросы наказания.

---

## License

Licensed under the [MIT License](LICENSE).
