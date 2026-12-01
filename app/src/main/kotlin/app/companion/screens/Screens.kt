package app.companion.screens

import android.content.Context
import app.companion.BuildConfig
import app.companion.content.AppContent
import app.companion.core.escalation.CallLauncher
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.CuratorNotifier
import app.companion.core.escalation.EscalationManager
import app.companion.core.evening.AgendaCollector
import app.companion.core.evening.EveningDialogueMachine
import app.companion.core.evening.LegalRouter
import app.companion.core.evening.SituationAdvisor
import app.companion.core.evening.WhyExplainer
import app.companion.core.filter.FormatChecker
import app.companion.core.filter.ResponseFilter
import app.companion.core.llm.LlmClient
import app.companion.core.llm.LlmMode
import app.companion.core.llm.LlmRequestBuilder
import app.companion.core.model.Language
import app.companion.core.plan.BasePlanBuilder
import app.companion.core.record.EveningRecord
import app.companion.core.record.RecordId
import app.companion.core.record.RecordKind
import app.companion.core.record.RecommendationMark as RecordMark
import app.companion.core.record.SaveResult
import app.companion.core.record.SessionRecorder
import app.companion.core.risk.ScenarioMatcher
import app.companion.core.signing.SummarySigner
import app.companion.core.signs.DangerSignalDetector
import app.companion.core.signs.KeywordSignSource
import app.companion.core.speech.SpeechEngine
import app.companion.core.speech.TtsReadiness
import app.companion.core.time.Clock
import app.companion.data.erase.AllDataEraser
import app.companion.data.export.RecordExporter
import app.companion.data.settings.ConsentRepository
import app.companion.data.settings.DataStoreAudioDeviceAnswers
import app.companion.data.settings.SecretStore
import app.companion.data.settings.SettingsRepository
import app.companion.data.store.EncryptedSessionStore
import app.companion.di.ApplicationScope
import app.companion.llm.LlmClientSelector
import app.companion.core.reminder.ReminderKey
import app.companion.reminder.EveningReminders
import app.companion.ui.settings.ConsentSettings
import app.companion.session.ServiceSessionControls
import app.companion.session.SessionMonitor
import app.companion.startup.AppStartup
import app.companion.state.AppState
import app.companion.speech.TtsVoiceOutput
import app.companion.ui.about.AboutViewModel
import app.companion.ui.audio.AudioDeviceQuestions
import app.companion.ui.consent.ConsentSink
import app.companion.ui.consent.ConsentText
import app.companion.ui.consent.ConsentViewModel
import app.companion.ui.evening.EveningMode
import app.companion.ui.evening.EveningViewModel
import app.companion.ui.help.HelpController
import app.companion.ui.help.HelpViewModel
import app.companion.ui.home.HomePlanInput
import app.companion.ui.home.HomeViewModel
import app.companion.ui.home.RecommendationMarkSink
import app.companion.ui.keys.KeyUnavailableViewModel
import app.companion.ui.language.LanguageSelectionSink
import app.companion.ui.language.LanguageViewModel
import app.companion.ui.records.RecordDetailViewModel
import app.companion.ui.records.RecordsExport
import app.companion.ui.records.RecordsViewModel
import app.companion.ui.session.SessionViewModel
import app.companion.ui.settings.AndroidExactAlarmAccess
import app.companion.ui.settings.DataEraser
import app.companion.ui.settings.ExactAlarmRationaleViewModel
import app.companion.ui.settings.SessionStopper
import app.companion.ui.settings.SettingsViewModel
import app.companion.ui.navigation.Routes
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Фабрики ViewModel для `CompanionNavHost` и действия навигации (задача 27.1). ViewModel не знают о Hilt:
 * каждая получает узкие интерфейсы `:ui`, реализованные здесь поверх `:data`, `:sensors`, `:speech`, `:llm`.
 */
@Singleton
class Screens @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val content: AppContent,
    private val state: AppState,
    private val clock: Clock,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val sessions: EncryptedSessionStore,
    private val settings: SettingsRepository,
    private val consents: ConsentRepository,
    private val secrets: SecretStore,
    private val audioAnswers: DataStoreAudioDeviceAnswers,
    private val eraser: AllDataEraser,
    private val exporter: RecordExporter,
    private val signer: SummarySigner,
    private val selector: LlmClientSelector,
    private val llm: LlmClient,
    private val filter: ResponseFilter,
    private val format: FormatChecker,
    private val danger: DangerSignalDetector,
    private val keywords: KeywordSignSource,
    private val matcher: ScenarioMatcher,
    private val requests: LlmRequestBuilder,
    private val agenda: AgendaCollector,
    private val escalation: EscalationManager,
    private val help: HelpController,
    private val calls: CallLauncher,
    private val curatorChannel: CuratorNotifier,
    private val tts: TtsVoiceOutput,
    private val speech: SpeechEngine,
    private val monitor: SessionMonitor,
    private val startup: AppStartup,
    private val reminders: EveningReminders,
    val audioQuestions: AudioDeviceQuestions,
) {
    private val controls = ServiceSessionControls(context)

    /** Проверка «записи нельзя прочитать» (15.11). */
    private val keyProbe = RecordsKeyProbe(sessions)

    /** Растёт после каждого сохранения или удаления записей: главный экран перечитывает План_на_завтра. */
    private val recordsVersion = MutableStateFlow(0)

    private fun recordsChanged() {
        recordsVersion.value = recordsVersion.value + 1
    }

    /** Начальный экран по сохранённым языку и согласию (DataStore читается до первого кадра навигации). */
    suspend fun startState(): StartState =
        StartDestination.of(settings.current().language, content.availableLanguages, consents.current(), ConsentText.VERSION)

    /** «Начать» с экрана разрешений: команда Sensor_Service, условия проверяет сервис (1.4, 2.6, 3.8). */
    fun startSession() = controls.start()

    fun dial(role: ContactRole) = calls.dial(role)

    /**
     * Кнопка_звонка из уведомления помощи (конфликт 5). Во время эскалации нажатие уходит в `HelpController.onCall`:
     * Escalation_Manager записывает роль и набирает номер (18.10). Если эскалации уже нет (уведомление пережило
     * процесс или экран закрыт), номер просто набирается, как на экране помощи без эскалации.
     */
    fun dialFromHelpNotification(role: ContactRole) {
        if (!help.onCall(role)) calls.dial(role)
    }

    fun language(): LanguageViewModel {
        val saved = state.settings.value.language
        return LanguageViewModel(
            available = content.availableLanguages,
            initial = StartDestination.suggested(saved, Locale.getDefault().language, content.availableLanguages),
            sink = LanguageSelectionSink { settings.setLanguage(it) },
        )
    }

    fun consent(language: Language): ConsentViewModel = ConsentViewModel(
        language = language,
        textVersion = ConsentText.VERSION,
        sink = ConsentSink { d ->
            consents.confirm(d.textVersion, d.language, d.openAi, d.curatorNotify)
                // Напоминания работают только при действующем согласии: после подтверждения план строится.
                .also { replanReminders() }
        },
    )

    /**
     * «Начать» или нажатие на Вечернее_напоминание (12.1). `true` — открыть экран вечернего диалога: язык выбран
     * и согласие действует. Иначе уведомление только убирается, а `MainActivity` остаётся на начальном экране.
     */
    suspend fun onReminderStart(key: ReminderKey): Boolean {
        if (startState().route != Routes.HOME) {
            safely { reminders.replan() }
            return false
        }
        safely { reminders.start(key) }
        return true
    }

    private fun replanReminders() {
        scope.launch { safely { reminders.replan() } }
    }

    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Сбой будильника или хранилища не мешает экрану; план пересчитается при следующем запуске.
        }
    }

    fun home(): HomeViewModel = HomeViewModel(
        sessionStatus = monitor.status,
        planInput = recordsVersion.map { lastEvening() },
        baseMode = selector.mode.map { it is LlmMode.BaseMode },
        interrupted = startup.interrupted,
        marks = RecommendationMarkSink { eveningId, recommendationId, mark, at ->
            val result = sessions.markRecommendation(eveningId, recommendationId, RecordMark.valueOf(mark.name), at)
            check(result == SaveResult.Saved) { "mark not saved" }
            recordsChanged()
        },
        clock = clock,
        onInterruptedSeen = startup::onInterruptedSeen,
    )

    fun session(): SessionViewModel = SessionViewModel(
        indicator = monitor.indicator,
        speechStatus = speech.status,
        ttsUnavailable = monitor.indicator.map { tts.readiness(state.language()) == TtsReadiness.UNAVAILABLE },
        messages = monitor.messages,
        controls = controls,
    )

    fun evening(): EveningViewModel {
        val ctx = state.dialogueContext()
        val journal = EveningJournal(SessionRecorder(sessions, clock), scope)
        val preparer = EveningPreparer(
            sessions = sessions,
            agenda = agenda,
            library = content.library,
            clock = clock,
            contacts = { state.contacts.value },
            llmAvailable = { selector.refresh() == LlmMode.Online },
        )
        val machine = EveningDialogueMachine(
            content.library, ctx, llm, filter, format, LegalRouter(content.packs), danger, WhyExplainer(),
            SituationAdvisor(keywords, matcher), BasePlanBuilder(), requests, clock,
        )
        val textMode = state.settings.value.textMode
        return EveningViewModel(
            machine = machine,
            prepare = {
                // Диалог начат любым путём: оставшиеся напоминания суток отменяются, итог «начат» (12.22).
                scope.launch { safely { reminders.dialogueStarted() } }
                preparer.prepare(ctx.language, journal)
            },
            language = ctx.language,
            mode = if (textMode) EveningMode.TEXT else EveningMode.VOICE,
            voiceOutput = tts,
            voiceInput = if (textMode) null else SpeechEveningInput(speech, sessionRunning = { monitor.indicator.value != null }),
            signer = signer,
            store = EveningRecordStore(journal, sessions, onSaved = ::recordsChanged),
            onEscalate = { effect ->
                // Сигнал опасности в вечернем диалоге: экран помощи и Escalation_Manager (18.7).
                val scenario = content.library.byId(effect.scenario)
                if (scenario != null) scope.launch { escalation.onRed(scenario, clock.timestamp()) }
            },
            onEvent = journal::append,
        )
    }

    fun help(): HelpViewModel = HelpViewModel(help, contacts = { state.contacts.value }, dial = calls::dial)

    fun records(): RecordsViewModel = RecordsViewModel(sessions, RecordsExport { exporter.export(it) })

    fun recordDetail(id: RecordId): RecordDetailViewModel = RecordDetailViewModel(id, sessions, publicKey = signer::publicKeyX509)

    fun settings(): SettingsViewModel = SettingsViewModel(
        availableLanguages = content.availableLanguages,
        preferences = RepositoryPreferences(settings),
        apiKeys = SecretApiKeySettings(secrets, state),
        consents = ReplanningConsentSettings(RepositoryConsentSettings(consents)),
        contacts = SecretContactSettings(secrets, state),
        sessionStopper = SessionStopper { if (monitor.indicator.value != null) controls.stop() },
        exactAlarms = AndroidExactAlarmAccess(context),
        reminders = reminders.replanner,
        eraser = dataEraser(),
        audioDevices = StoredAudioDeviceSettings(audioAnswers),
        llmMode = selector.mode,
        curatorChannelAvailable = curatorChannel.available,
        clock = clock,
    )

    /** После «Удалить все данные» будильники и уведомление напоминания отменяются (15.6). */
    private fun dataEraser(): DataEraser =
        AppDataEraser(eraser, state, onRecordsChanged = ::recordsChanged, afterAllDataDeleted = { safely { reminders.cancelAll() } })

    /**
     * Экран «Сохранённые записи нельзя прочитать» (15.11): пробная расшифровка записи и то же удаление
     * всех данных, что в настройках. Перед удалением Sensor_Service останавливается.
     */
    fun keyUnavailable(): KeyUnavailableViewModel = KeyUnavailableViewModel(
        readability = keyProbe,
        eraser = dataEraser(),
        sessionStopper = SessionStopper { if (monitor.indicator.value != null) controls.stop() },
    )

    /**
     * Открыть ли при запуске экран 15.11 поверх главного: только если язык выбран, согласие действует
     * и пробная расшифровка записи не удалась. Если записей нет, экран не открывается.
     */
    suspend fun recordsUnreadableAtStart(start: StartState): Boolean =
        start.route == Routes.HOME && !keyProbe.readable()

    /** После возврата со страницы разрешения план пересчитывается: точный или неточный будильник (12.23, 12.24). */
    fun exactAlarm(): ExactAlarmRationaleViewModel =
        ExactAlarmRationaleViewModel(AndroidExactAlarmAccess(context), reminders.replanner)

    /** Отзыв согласия выключает напоминания: `replan()` без действующего согласия отменяет будильники. */
    private inner class ReplanningConsentSettings(private val delegate: ConsentSettings) : ConsentSettings by delegate {
        override suspend fun revoke(): Boolean = delegate.revoke().also { if (it) replanReminders() }
    }

    fun about(): AboutViewModel = AboutViewModel(library = { content.library }, showDebug = BuildConfig.DEBUG)

    /** Последний завершённый вечерний диалог; План_на_завтра из него показывает главный экран (13.5). */
    private suspend fun lastEvening(): HomePlanInput {
        val header = try {
            sessions.list().firstOrNull { it.kind == RecordKind.EVENING && it.endedAt != null }
        } catch (e: Exception) {
            null
        } ?: return HomePlanInput(null)
        val record = try {
            sessions.get(header.id) as? EveningRecord
        } catch (e: Exception) {
            null
        }
        return HomePlanInput(record)
    }
}
