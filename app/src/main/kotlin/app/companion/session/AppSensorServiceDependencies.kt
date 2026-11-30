package app.companion.session

import android.app.PendingIntent
import android.content.Context
import app.companion.R
import app.companion.audio.SharedLockWatch
import app.companion.content.AppContent
import app.companion.core.consent.ConsentPolicy
import app.companion.core.evening.AgendaCollector
import app.companion.core.escalation.EscalationManager
import app.companion.core.model.Language
import app.companion.core.permission.AppPermission
import app.companion.core.record.SessionRecorder
import app.companion.core.risk.PromptRateLimiter
import app.companion.core.risk.PromptSource
import app.companion.core.risk.RiskAgent
import app.companion.core.risk.ScenarioMatcher
import app.companion.core.session.IndicatorModel
import app.companion.core.session.SessionEvent
import app.companion.core.signs.DangerSignalDetector
import app.companion.core.signs.KeywordSignSource
import app.companion.core.signs.SignDetectorConfig
import app.companion.core.signs.SignWindow
import app.companion.core.speech.PrivatePromptOutput
import app.companion.core.speech.RouteState
import app.companion.core.speech.SilentPromptNotifier
import app.companion.core.speech.SpeechEngine
import app.companion.core.speech.VoiceOutput
import app.companion.core.time.Clock
import app.companion.data.settings.ConsentRepository
import app.companion.notifications.AppChannels
import app.companion.notifications.AppIntents
import app.companion.notifications.localized
import app.companion.sensors.SensorServiceDependencies
import app.companion.sensors.session.IndicatorStrings
import app.companion.sensors.session.SessionMessages
import app.companion.sensors.session.SessionReminders
import app.companion.speech.PrivateAudioRoute
import app.companion.speech.PromptChannels
import app.companion.state.AppState
import app.companion.ui.consent.ConsentText
import app.companion.ui.permission.AndroidPermissionStatus
import kotlinx.coroutines.CoroutineScope

/**
 * Зависимости Sensor_Service из `:app` (задача 27.1). Устанавливается в `CompanionApplication.onCreate`
 * через `SensorServiceDependencies.install`.
 *
 * Приватный вывод Подсказок (8.1, 8.3, 8.4, 8.9, 8.11, 8.14): речь — один `TtsVoiceOutput` с маршрутом
 * [PrivateAudioRoute.current]; без Приватного_аудиовывода — `AndroidSilentPromptNotifier`; блокировка экрана —
 * общий [SharedLockWatch], который держат и сессия, и уведомления Подсказок.
 * Risk_Agent строится на том же [signWindow], что и окно Признаков сервиса.
 */
class AppSensorServiceDependencies(
    private val context: Context,
    override val clock: Clock,
    override val applicationScope: CoroutineScope,
    override val recorder: SessionRecorder,
    override val speech: SpeechEngine,
    override val signWindow: SignWindow,
    override val voiceOutput: VoiceOutput,
    override val silentPrompts: SilentPromptNotifier,
    override val reminders: SessionReminders,
    private val monitor: SessionMonitor,
    private val route: PrivateAudioRoute,
    private val lockWatch: SharedLockWatch,
    private val state: AppState,
    private val consents: ConsentRepository,
    private val content: AppContent,
    private val matcher: ScenarioMatcher,
    private val limiter: PromptRateLimiter,
    private val prompts: PromptSource,
    private val escalation: EscalationManager,
    private val agenda: AgendaCollector,
    private val keywords: KeywordSignSource,
    private val danger: DangerSignalDetector,
) : SensorServiceDependencies {

    private val permissions = AndroidPermissionStatus(context)

    override val signConfig: SignDetectorConfig get() = content.signConfig
    override val messages: SessionMessages get() = monitor
    override val indicatorChannelId: String = AppChannels.INDICATOR
    override val indicatorSmallIcon: Int = android.R.drawable.ic_menu_camera

    override fun riskAgent(output: PrivatePromptOutput): RiskAgent = RiskAgent(
        matcher = matcher,
        limiter = limiter,
        prompts = prompts,
        output = output,
        escalation = escalation,
        recorder = recorder,
        agenda = agenda,
        clock = clock,
        context = state::dialogueContext,
        keywords = keywords,
        danger = danger,
        window = signWindow,
    )

    override fun language(): Language = state.language()

    override fun indicatorStrings(): IndicatorStrings {
        val texts = context.localized(state.language())
        return IndicatorStrings(
            title = texts.getString(R.string.indicator_title),
            pausedTitle = texts.getString(R.string.indicator_paused_title),
            cameraOn = texts.getString(R.string.indicator_camera_on),
            cameraOff = texts.getString(R.string.indicator_camera_off),
            micOn = texts.getString(R.string.indicator_mic_on),
            micOff = texts.getString(R.string.indicator_mic_off),
            cameraUnavailable = texts.getString(R.string.indicator_camera_unavailable),
            micUnavailable = texts.getString(R.string.indicator_mic_unavailable),
            batteryEconomy = texts.getString(R.string.indicator_battery_economy),
            pause = texts.getString(R.string.indicator_pause),
            resume = texts.getString(R.string.indicator_resume),
            stop = texts.getString(R.string.indicator_stop),
        )
    }

    override fun contentIntent(context: Context): PendingIntent = AppIntents.openApp(context, INDICATOR_REQUEST_CODE)

    override fun ensurePromptChannels(context: Context) = PromptChannels.ensure(context)

    /** Разрешения датчиков и уведомлений по системе, Информированное_согласие для текущей версии текста (1.4, 1.10). */
    override suspend fun startConditions(): SessionEvent.Start {
        val granted = permissions.snapshot().granted
        return SessionEvent.Start(
            cameraAvailable = AppPermission.CAMERA in granted,
            micAvailable = AppPermission.MICROPHONE in granted,
            consentValid = ConsentPolicy.canStartSession(consents.current(), ConsentText.VERSION),
            notificationsAllowed = AppPermission.NOTIFICATIONS in granted,
        )
    }

    override fun onIndicator(model: IndicatorModel?) = monitor.onIndicator(model)

    override fun promptRoute(): RouteState = route.current()

    override fun voiceVolumePercent(): Int = state.settings.value.ttsVolumePercent

    override fun startAudioRoute() = route.start()

    override fun stopAudioRoute() = route.stop()

    override fun holdLockWatch() = lockWatch.hold()

    override fun releaseLockWatch() = lockWatch.release()

    private companion object {
        const val INDICATOR_REQUEST_CODE = 1001
    }
}
