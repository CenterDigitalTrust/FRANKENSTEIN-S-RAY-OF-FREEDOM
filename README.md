# FRANKENSTEIN’S RAY OF FREEDOM (`Companion`)

[![Platform](https://img.shields.io/badge/Android-11--15%20(API%2030--35)-3DDC84?logo=android&logoColor=white)](#build--test)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2.21-7F52FF?logo=kotlin&logoColor=white)](#architecture-the-frankenstein-chimera)
[![Kiroween 2026](https://img.shields.io/badge/Kiroween%202026-Frankenstein-FF6F00)](#why-frankenstein)
[![Website](https://img.shields.io/badge/Website-freechoice.digitaltrust.living-10B981?logo=googlechrome&logoColor=white)](https://freechoice.digitaltrust.living/)
[![Demo Video](https://img.shields.io/badge/YouTube-Demo%20Video-FF0000?logo=youtube&logoColor=white)](https://www.youtube.com/watch?v=N04tO3cwULI)
[![APK Release](https://img.shields.io/badge/Release-v0.1.0--kiroween%20APK-0969DA?logo=github&logoColor=white)](https://github.com/CenterDigitalTrust/FRANKENSTEIN-S-RAY-OF-FREEDOM/releases/tag/v0.1.0-kiroween)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

<p align="center">
  <img src="docs/preview.jpg" alt="FRANKENSTEIN’S RAY OF FREEDOM preview" width="760" />
</p>

> **Project Website:** [https://freechoice.digitaltrust.living/](https://freechoice.digitaltrust.living/)  
> **Watch the Redmi 9 Live Demo:** [https://www.youtube.com/watch?v=N04tO3cwULI](https://www.youtube.com/watch?v=N04tO3cwULI)  
> **Download Android APK (`v0.1.0-kiroween`):** [`Free_Frankenstein.apk`](https://github.com/CenterDigitalTrust/FRANKENSTEIN-S-RAY-OF-FREEDOM/releases/download/v0.1.0-kiroween/Free_Frankenstein.apk) ([Release page](https://github.com/CenterDigitalTrust/FRANKENSTEIN-S-RAY-OF-FREEDOM/releases/tag/v0.1.0-kiroween))

**FRANKENSTEIN’S RAY OF FREEDOM** (`ЛУЧ СВОБОДЫ ФРАНКЕНШТЕЙНА` / `ПРОМІНЬ СВОБОДИ ФРАНКЕНШТЕЙНА`) is a privacy-first, offline-capable Android support companion for people under supervision (parole / probation). Instead of acting as a surveillance tracker, it operates as a calm, non-judgmental mentor that notices environmental and conversational risk cues in real time, whispers short guidance **only** when the audio route is private, escalates crisis signals to human support, and conducts a structured 6-stage evening review backed by hardware cryptography.

Built for **Kiroween 2026** (Category: **Frankenstein**) by **NGO Center for Digital Trust** (under **MIRACLE DROPLET MD**).

---

## Why "Frankenstein"?

Rather than depending on a monolithic cloud backend, this application stitches **seven independent Kotlin & Android modules**—combining on-device computer vision, speech recognition, audio-routing forensics, deterministic motivational interviewing, hardware Keystore cryptography, and an optional filtered LLM—into one cohesive, offline-first organism:

| Module | Responsibility | Key Components |
| --- | --- | --- |
| `:core` | Pure Kotlin domain, safety & state machines (zero Android deps) | `SignWindow`, `ScenarioMatcher` (`S01`–`S14`), `RiskAgent`, `EscalationManager`, `EveningDialogueMachine`, `ResponseFilter`, `FormatChecker`, `AudioOutputClassifier`, `SpeechDisclosure`, `FeedbackBalance`, `BasePlanBuilder` |
| `:sensors` | On-device perception during user-started sessions | Foreground `SensorService` (`camera\|microphone`), CameraX, ML Kit Face Detection + `FaceAnonymizer` (blurs all faces before analysis), ML Kit Image Labeling, loudness & keyword detectors |
| `:speech` | Private voice input & output across API 30–35 | `OnDeviceSpeechEngine` (`createOnDeviceSpeechRecognizer` on API 31+/33+, `EXTRA_PREFER_OFFLINE` fallback on API 30–32), `TtsVoiceOutput`, `PrivateAudioRoute`, `AndroidSilentPromptNotifier` |
| `:data` | Encrypted local persistence & tamper-evident summaries | Room + SQLite, Android Keystore AES-256-GCM (`EncryptedSessionStore`), `SHA256withECDSA` day summaries (`KeystoreEcSigner`), DataStore, `allowBackup="false"`, `RecordExporter` |
| `:llm` | Optional natural-language enhancement | `OpenAiLlmClient` over OkHttp (`store: false`, `json_schema`), `LlmClientSelector` (defaults to offline Base Mode if key, consent, or network is absent, or after HTTP 401) |
| `:ui` | Multilingual Jetpack Compose interface (`en`, `ru`, `uk`) | `LanguageScreen`, `ConsentScreen` (with API 30–32 speech disclosure), offline `PrivacyPolicyScreen` (v1.1), `HomeScreen`, `SessionScreen`, `EveningScreen`, `HelpScreen`, `RecordsScreen`, `SettingsScreen`, `AboutScreen` |
| `:app` | Dependency wiring, alarms & E2E verification | Hilt (`KSP`), WorkManager retention purge, `AlarmManager` evening reminders, debug `DemoPanel` (`S02`, `S04`, `S09`, `S11`, `S14`), Hilt + `MockWebServer` E2E tests |

---

## Architecture ("The Frankenstein Chimera")

```mermaid
flowchart TB
    subgraph Perception["On-Device Perception (:sensors, :speech)"]
        CAM["CameraX Frame"] --> BLUR["FaceAnonymizer\n(Blur all faces first)"]
        BLUR --> ML["ML Kit Image Labeling"]
        MIC["Microphone"] --> STT["OnDeviceSpeechEngine\n(API 33+ segmented / API 30-32 fallback)"]
        MIC --> LOUD["LoudnessAnalyzer"]
        STT -->|transient text only| KW["KeywordSignSource & DangerSignalDetector"]
    end

    subgraph Core["Pure Kotlin Decision Core (:core)"]
        ML --> WIN["SignWindow\n(10 s sliding set)"]
        KW --> WIN
        LOUD --> WIN
        WIN --> MATCH["ScenarioMatcher\n(S01..S14)"]
        MATCH --> RISK["RiskAgent & PromptRateLimiter"]
        RISK -->|"Prompt text + filter"| PS["PromptSource\n(Optional LLM or Base Mode)"]
        RISK -->|"Level == RED"| ESC["EscalationManager"]
    end

    subgraph PrivacyAudio["Private Audio & Storage (:speech, :data)"]
        PS --> ROUTE{"PrivateAudioRoute\n(AudioOutputClassifier)"}
        ROUTE -->|"Private + vol > 0 + TTS ready"| TTS["TtsVoiceOutput\n(Headphones / Earpiece only)"]
        ROUTE -->|"Speaker / Unknown / Muted"| SILENT["AndroidSilentPromptNotifier\n(Hidden on lock screen)"]
        RISK --> STORE["EncryptedSessionStore\n(Room + Keystore AES-256-GCM)"]
        ESC --> HELP["HelpScreen & ACTION_DIAL"]
    end
```

### Private Audio Routing & Crisis Escalation Flow

```mermaid
flowchart LR
    P["Daytime Prompt Ready"] --> D{"DeliveryPolicy.decide"}
    D -->|"Private route AND vol > 0 AND TTS ready"| SP["Speak via TtsVoiceOutput (PRIVATE_ONLY)"]
    SP -->|"Completed"| REC["Record SPOKEN"]
    SP -->|"RouteLost / Unplugged / Noisy"| SN["Fallback: AndroidSilentPromptNotifier"]
    D -->|"NotPrivate / Vol = 0 / TTS unavailable"| SN
    SN --> REC2["Record SILENT_NOTIFICATION"]

    R["Red-Level Sign (S11 / S12)"] -->|"Bypasses LLM & rate limits"| ER["EscalationManager.onRed"]
    ER --> HS["Open HelpScreen + Call Buttons"]
    ER --> SUP["SupportPhraseScheduler (Private route or text)"]
```

### Evening 6-Stage Motivational Interviewing Pipeline

```mermaid
stateDiagram-v2
    [*] --> Stage1_Rating: EveningDialogueMachine.start
    Stage1_Rating --> Stage2_WentWell: Rating 1..5 or Skip
    Stage2_WentWell --> Stage3_Difficult: FeedbackBalance (4:1)
    Stage3_Difficult --> Stage4_Questions: Review triggers & situations
    Stage4_Questions --> Stage5_Plan: LegalRouter / WhyExplainer / SituationAdvisor
    Stage5_Plan --> Stage6_Summary: TomorrowPlan (LLM or BasePlanBuilder)
    Stage6_Summary --> [*]: Sign with ECDSA (SHA256withECDSA) & Save
```

---

## Formal Guarantees & Core Equations

All safety-critical invariants live in pure Kotlin inside `:core` and are verified with Kotest property-based tests:

1. **Order-Independent Deterministic Scenario Selection** (`SignWindow`, `ScenarioMatcher`):
   Given the 10-second sliding window of active signs $W = \{s \mid t_{\text{now}} - t_{\text{seen}}(s) < 10\text{ s}\}$, the selected scenario $S^*$ maximizes severity rank and breaks ties lexicographically by scenario ID:
   $$S^* = \arg\min_{S \in \mathcal{M}(W)} \bigl(-\operatorname{rank}(\text{level}(S, W)),\; \operatorname{id}(S)\bigr)$$
   where $\mathcal{M}(W)$ is the set of scenarios matching at least one sign in $W$.

2. **Private Audio Route Classification Across Android 11–15** (`AudioOutputClassifier`):
   - **API 33+** (actual speech route $R$):
     $$\text{Private}(R) \iff R \neq \emptyset \;\land\; \forall d \in R,\; \operatorname{classify}(d, A) = \text{PRIVATE}$$
   - **API 30–32 fallback** (connected outputs $C$, ignoring built-in phone speaker and earpiece $B = \{\text{BUILTIN\_SPEAKER}, \text{BUILTIN\_EARPIECE}\}$):
     $$\text{Private}_{\text{API}<33}(C) \iff E(C) \neq \emptyset \;\land\; \forall d \in E(C),\; \operatorname{classify}(d, A) = \text{PRIVATE}, \quad E(C) = C \setminus B$$

3. **Zero-PII Device Identification** (`DeviceKey.of`):
   Device MAC addresses and names are never stored in plain keys; preferences are keyed by a one-way SHA-256 digest:
   $$k(d) = \operatorname{SHA\text{-}256}\bigl(\text{type} \,\|\, \text{"|"} \,\|\, \text{address} \,\|\, \text{"|"} \,\|\, \text{name}\bigr)$$

4. **Strict Voice Delivery Gate** (`DeliveryPolicy.decide`):
   $$\text{Speak} \iff \text{route} \in \text{Private} \;\land\; v > 0 \;\land\; \text{readiness} = \text{READY}$$
   Whenever any predicate fails—or a headset is unplugged mid-utterance—output switches immediately to a silent notification whose body is withheld while the screen is locked (`LockStateMonitor`).

5. **Motivational Interviewing Feedback Balance** (`FeedbackBalance`):
   A critical remark is permitted only if at least four positive reinforcements precede it:
   $$N_{\text{positive}} \ge 4 \cdot (N_{\text{remark}} + 1) \implies N_{\text{positive}} \ge 4 \cdot N_{\text{remark}}$$

6. **Consent Toggle Transition Window & API 30–32 Speech Disclosure** (`ConsentPolicy`, `SpeechDisclosure`):
   $$\text{effective}(t_{\text{req}}) \iff \text{enabled} \;\land\; t_{\text{req}} > t_{\text{changed}} + 1\text{ s}$$
   $$\text{requiresCloudDisclosure}(\text{SDK\_INT}) \iff \text{SDK\_INT} < 33$$

7. **Tamper-Evident Day Summaries** (`SummarySigner`, `SignatureVerifier`):
   $$\text{CONFIRMED} \iff \operatorname{SHA\text{-}256}(\text{canon}(D)) = h \;\land\; \operatorname{Verify}_{\text{SHA256withECDSA}}(pk_{\text{X.509}},\; \text{canon}(D),\; \sigma)$$

---

## Real Device Screenshots (Redmi 9, Android 11)

Captured on a physical **Redmi 9 (Android 11 / API 30)** running in offline Base Mode:

| Debug Demo Panel (`S02`, `S04`, `S09`, `S11`, `S14`) | Evening Review (Stage 1 of 6) | Evening Review (Stage 2 of 6) | Encrypted Records List |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/01-demo-panel.jpg" width="190" /> | <img src="docs/screenshots/02-evening-stage1.jpg" width="190" /> | <img src="docs/screenshots/03-evening-stage2.jpg" width="190" /> | <img src="docs/screenshots/04-records.jpg" width="190" /> |

| Settings: Voice & Audio Devices | Settings: OpenAI & Base Mode | Crisis Help Screen | About & Draft Library Notice |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/05-settings-audio.jpg" width="190" /> | <img src="docs/screenshots/06-settings-openai.jpg" width="190" /> | <img src="docs/screenshots/07-help.jpg" width="190" /> | <img src="docs/screenshots/08-about.jpg" width="190" /> |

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

## Build & Test

### Prerequisites
1. JDK 17 (`JAVA_HOME`)
2. Android SDK (`local.properties` in project root, not committed):
   ```properties
   sdk.dir=C\:\\path\\to\\android-sdk
   ```

### Run Tests, Lint & Build Debug APK (Offline Base Mode — No API Key Required)
```bat
gradlew.bat :core:test testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Build the instrumentation test APK (includes Hilt + `MockWebServer` E2E tests `BaseModeE2eTest` & `OpenAiMockServerE2eTest`):
```bat
gradlew.bat :app:assembleDebugAndroidTest
```

Install the APK onto an Android 11+ device (e.g., Redmi 9):
```bat
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

### OpenAI API Key
No OpenAI API key is stored in the repository. In Base Mode the app works completely offline without an API key; users can optionally enter their own key and opt in via Settings (`store: false` is sent on every request).

---

## Draft Clinical & Legal Notice (Черновик библиотеки сценариев)

Библиотека сценариев (`scenarios/S01`–`S14`) и тексты политики конфиденциальности являются **черновиком** для демонстрации и не должны использоваться с реальными людьми без проверки специалистами:
- Библиотеку должны проверить психолог и юрист, знающие практику Украины (УДО, служба пробации).
- Номера линии помощи и экстренных служб в `config/help-contacts.json` нужно подставить актуальные и проверенные.
- ИИ-агент не является юристом, не даёт юридических гарантий и не решает вопросы наказания.

---

## License

Licensed under the [MIT License](LICENSE).
