package app.companion.di

import android.content.Context
import app.companion.R
import app.companion.audio.AudioDeviceQuestionNotifier
import app.companion.audio.SharedLockWatch
import app.companion.content.AppContent
import app.companion.core.consent.ConsentPolicy
import app.companion.core.escalation.EscalationManager
import app.companion.core.escalation.EscalationPolicy
import app.companion.core.escalation.SupportPhraseScheduler
import app.companion.core.evening.AgendaCollector
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmRequestBuilder
import app.companion.core.record.SessionRecorder
import app.companion.core.risk.PromptRateLimiter
import app.companion.core.risk.PromptSource
import app.companion.core.risk.ScenarioMatcher
import app.companion.core.signs.DangerSignalDetector
import app.companion.core.signs.KeywordSignSource
import app.companion.core.signs.SignWindow
import app.companion.core.speech.AudioDeviceAnswers
import app.companion.core.speech.SilentPromptNotifier
import app.companion.core.speech.SilentPromptPolicy
import app.companion.core.speech.SpeechEngine
import app.companion.core.speech.VoiceOutput
import app.companion.core.time.Clock
import app.companion.data.settings.ConsentRepository
import app.companion.escalation.DialCallLauncher
import app.companion.escalation.PendingCuratorNotifier
import app.companion.notifications.AppIntents
import app.companion.reminder.PendingReminders
import app.companion.session.AppSensorServiceDependencies
import app.companion.session.SessionMonitor
import app.companion.speech.AndroidSilentPromptNotifier
import app.companion.speech.HandlerMainThread
import app.companion.speech.LockStateMonitor
import app.companion.speech.OnDeviceSpeechEngine
import app.companion.speech.PrivateAudioRoute
import app.companion.speech.RecognitionGate
import app.companion.speech.TtsVoiceOutput
import app.companion.speech.VoiceParams
import app.companion.speech.VoicePreferences
import app.companion.state.AppState
import app.companion.ui.audio.AudioDeviceQuestions
import app.companion.ui.help.HelpController
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/**
 * Датчики, речь и приватный вывод Подсказок (`:sensors`, `:speech`), конфликты 8–10.
 *
 * - Один `TtsVoiceOutput`: маршрут речи — `PrivateAudioRoute.current()` (8.3); `PrivateAudioRoute` при потере
 *   приватного маршрута вызывает `TtsVoiceOutput.onPrivateRouteLost()` (8.4). Цикл разорван через [Lazy].
 * - `PrivatePromptOutput` строит Sensor_Service из [AppSensorServiceDependencies]; запасной путь —
 *   `AndroidSilentPromptNotifier` (8.9) с нейтральным заголовком из языкового набора и общим [SharedLockWatch].
 * - `AudioDeviceAnswers` — `DataStoreAudioDeviceAnswers`; вопрос о новом устройстве уходит в уведомление
 *   [AudioDeviceQuestionNotifier] и в диалог [AudioDeviceQuestions].
 * - Escalation_Manager с общим `HelpController`. TODO 27.2: `EscalationModule`, `AndroidCallLauncher`,
 *   `HelpNotifier`, `NoOpCuratorNotifier` вместо временных [DialCallLauncher] и [PendingCuratorNotifier].
 */
@Module
@InstallIn(SingletonComponent::class)
object SensorsModule {

    @Provides
    @Singleton
    fun speechEngine(@ApplicationContext context: Context): OnDeviceSpeechEngine = OnDeviceSpeechEngine(context)

    @Provides
    fun speechEnginePort(engine: OnDeviceSpeechEngine): SpeechEngine = engine

    /** Распознавание молчит, пока звучит речь, и 500 мс после неё (8.2). */
    @Provides
    @Singleton
    fun recognitionGate(engine: OnDeviceSpeechEngine): RecognitionGate = RecognitionGate(engine, HandlerMainThread())

    @Provides
    @Singleton
    fun tts(
        @ApplicationContext context: Context,
        state: AppState,
        route: Lazy<PrivateAudioRoute>,
        gate: RecognitionGate,
    ): TtsVoiceOutput = TtsVoiceOutput(
        context = context,
        preferences = VoicePreferences {
            val settings = state.settings.value
            VoiceParams(settings.ttsVolumePercent, settings.ttsRate)
        },
        route = { route.get().current() },
        gate = gate,
    )

    @Provides
    fun voiceOutput(tts: TtsVoiceOutput): VoiceOutput = tts

    @Provides
    @Singleton
    fun lockWatch(@ApplicationContext context: Context): SharedLockWatch = SharedLockWatch(LockStateMonitor(context))

    @Provides
    @Singleton
    fun silentPrompts(
        @ApplicationContext context: Context,
        content: AppContent,
        lock: SharedLockWatch,
    ): SilentPromptNotifier = AndroidSilentPromptNotifier(
        context = context,
        neutralTitle = { language ->
            content.pack(language)?.let(SilentPromptPolicy::neutralTitle) ?: context.getString(R.string.app_name)
        },
        contentIntent = AppIntents.openApp(context, PROMPT_REQUEST_CODE),
        lock = lock,
    )

    @Provides
    @Singleton
    fun audioQuestionNotifier(@ApplicationContext context: Context, state: AppState): AudioDeviceQuestionNotifier =
        AudioDeviceQuestionNotifier(context, state::language)

    @Provides
    @Singleton
    fun audioQuestions(
        answers: AudioDeviceAnswers,
        notifier: AudioDeviceQuestionNotifier,
        @ApplicationScope scope: CoroutineScope,
    ): AudioDeviceQuestions = AudioDeviceQuestions(answers, scope, onClosed = notifier::cancel)

    @Provides
    @Singleton
    fun privateAudioRoute(
        @ApplicationContext context: Context,
        answers: AudioDeviceAnswers,
        tts: TtsVoiceOutput,
        notifier: AudioDeviceQuestionNotifier,
        questions: AudioDeviceQuestions,
        @ApplicationScope scope: CoroutineScope,
    ): PrivateAudioRoute = PrivateAudioRoute(
        context = context,
        answers = answers,
        scope = scope,
        onPrivateRouteLost = { tts.onPrivateRouteLost() },
        onDeviceQuestion = { device ->
            notifier.show(device)
            questions.ask(device)
        },
    )

    @Provides
    @Singleton
    fun supportPhrases(
        tts: TtsVoiceOutput,
        help: HelpController,
        route: PrivateAudioRoute,
        content: AppContent,
        state: AppState,
    ): SupportPhraseScheduler = SupportPhraseScheduler(
        voice = tts,
        ui = help,
        route = { route.current() },
        phrases = { content.pack(state.language())?.lists?.supportPhrases.orEmpty() },
        language = state::language,
    )

    @Provides
    @Singleton
    fun escalationManager(
        @ApplicationContext context: Context,
        policy: EscalationPolicy,
        help: HelpController,
        tts: TtsVoiceOutput,
        route: PrivateAudioRoute,
        recorder: SessionRecorder,
        support: SupportPhraseScheduler,
        state: AppState,
        clock: Clock,
        @ApplicationScope scope: CoroutineScope,
    ): EscalationManager = EscalationManager(
        policy = policy,
        notifier = PendingCuratorNotifier(),
        ui = help,
        voice = tts,
        route = { route.current() },
        calls = DialCallLauncher(context) { state.contacts.value },
        recorder = recorder,
        curatorConsent = { ConsentPolicy.curatorNotifyAllowed(state.consent.value, clock.now()) },
        contacts = { state.contacts.value },
        language = state::language,
        support = support,
        clock = clock,
        scope = scope,
    )

    @Provides
    @Singleton
    fun promptSource(
        llm: LlmClient,
        filter: ResponseFilter,
        format: FormatChecker,
        requests: LlmRequestBuilder,
        policy: EscalationPolicy,
        state: AppState,
    ): PromptSource = PromptSource(llm, filter, format, requests, helpContacts = { state.contacts.value }, policy = policy)

    @Provides
    @Singleton
    fun sessionMonitor(): SessionMonitor = SessionMonitor()

    @Provides
    @Singleton
    fun sensorServiceDependencies(
        @ApplicationContext context: Context,
        clock: Clock,
        @ApplicationScope scope: CoroutineScope,
        recorder: SessionRecorder,
        speech: SpeechEngine,
        window: SignWindow,
        tts: TtsVoiceOutput,
        silent: SilentPromptNotifier,
        monitor: SessionMonitor,
        route: PrivateAudioRoute,
        lock: SharedLockWatch,
        state: AppState,
        consents: ConsentRepository,
        content: AppContent,
        matcher: ScenarioMatcher,
        limiter: PromptRateLimiter,
        prompts: PromptSource,
        escalation: EscalationManager,
        agenda: AgendaCollector,
        keywords: KeywordSignSource,
        danger: DangerSignalDetector,
    ): AppSensorServiceDependencies = AppSensorServiceDependencies(
        context = context,
        clock = clock,
        applicationScope = scope,
        recorder = recorder,
        speech = speech,
        signWindow = window,
        voiceOutput = tts,
        silentPrompts = silent,
        // TODO 27.3: ReminderController.asSessionReminders().
        reminders = PendingReminders.session,
        monitor = monitor,
        route = route,
        lockWatch = lock,
        state = state,
        consents = consents,
        content = content,
        matcher = matcher,
        limiter = limiter,
        prompts = prompts,
        escalation = escalation,
        agenda = agenda,
        keywords = keywords,
        danger = danger,
    )

    private const val PROMPT_REQUEST_CODE = 1301
}
