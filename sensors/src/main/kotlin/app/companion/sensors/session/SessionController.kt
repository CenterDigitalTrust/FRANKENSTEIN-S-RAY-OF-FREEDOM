package app.companion.sensors.session

import app.companion.core.model.Language
import app.companion.core.model.SignId
import app.companion.core.record.RecordKind
import app.companion.core.record.SessionRecorder
import app.companion.core.reminder.ReminderKey
import app.companion.core.session.IndicatorMapper
import app.companion.core.session.IndicatorModel
import app.companion.core.session.IndicatorStatus
import app.companion.core.session.Sensor
import app.companion.core.session.SessionEffect
import app.companion.core.session.SessionEvent
import app.companion.core.session.SessionMessage
import app.companion.core.session.SessionState
import app.companion.core.session.SessionStateMachine
import app.companion.core.signs.LoudnessAnalyzer
import app.companion.core.signs.SignWindow
import app.companion.core.speech.SpeechEngine
import app.companion.core.speech.SpeechStatus
import app.companion.core.time.Clock
import app.companion.sensors.ServiceCommand
import app.companion.sensors.camera.CameraStatus
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Оркестрация Активной_сессии без Android. Команды и внутренние события обрабатываются по одному
 * через очередь: [SessionStateMachine.reduce], затем исполнение эффектов.
 *
 * - Индикатор_датчиков показывается до первого включения датчика (4.2); если показ запрещён,
 *   сессия не начинается (4.9).
 * - Признаки из Кадров и громкости идут через [SignWindow] в [RiskInput.onSigns], фрагменты речи —
 *   в [RiskInput.onTranscript]; только пока сессия идёт и не на Паузе.
 * - При завершении датчики выключаются, Индикатор убирается, окно Признаков и анализ громкости
 *   очищаются, обработка фрагментов отменяется, затем закрывается Запись_сессии (3.5, 4.6, 6.11).
 * - Пока сессия идёт (в том числе на Паузе), таймер показывает Вечернее_напоминание через
 *   [SessionReminders.fire] в запланированную минуту, каждый ключ не больше одного раза (12.25).
 * - Приватный вывод Подсказок ([PrivateOutputPort]: маршрут аудио и слежение за блокировкой) запускается
 *   после показа Индикатора до включения датчиков и останавливается при завершении сессии
 *   (8.3, 8.4, 8.11, 8.14).
 */
class SessionController(
    private val camera: CameraPort,
    private val battery: BatteryPort,
    private val speech: SpeechEngine,
    private val indicator: IndicatorPort,
    private val beeper: Beeper,
    private val recorder: SessionRecorder,
    private val risk: RiskInput,
    private val privateOutput: PrivateOutputPort,
    private val window: SignWindow,
    private val loudness: LoudnessAnalyzer,
    private val reminders: SessionReminders,
    private val messages: SessionMessages,
    private val clock: Clock,
    scope: CoroutineScope,
    private val language: () -> Language,
    private val startConditions: suspend () -> SessionEvent.Start,
    /** Сессия не идёт и сервис можно остановить. */
    private val onFinished: () -> Unit,
    private val resumeTimeoutMs: Long = RESUME_TIMEOUT_MS,
) {
    private sealed interface Input {
        data class Command(val command: ServiceCommand) : Input
        data class Event(val event: SessionEvent) : Input
    }

    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val scope = CoroutineScope(scope.coroutineContext + job)
    private val inbox = Channel<Input>(Channel.UNLIMITED)

    private val _state = MutableStateFlow<SessionState>(SessionState.Idle)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    /** Задачи текущей сессии: связка датчиков, Индикатор, батарея, напоминание. */
    private var sessionJob: Job? = null

    /** Обработка Признаков и фрагментов в Risk_Agent; отменяется при остановке (6.11). */
    private var riskJob = SupervisorJob(job)
    private var pauseTimer: Job? = null
    private var resumeWatch: Job? = null
    private var lastModel: IndicatorModel? = null
    private val firedReminders = mutableSetOf<ReminderKey>()
    private var privateOutputStarted = false

    init {
        this.scope.launch {
            try {
                for (input in inbox) process(input)
            } finally {
                stopSessionJobs()
                stopPrivateOutput()
                job.complete()
            }
        }
    }

    fun submit(command: ServiceCommand) {
        inbox.trySend(Input.Command(command))
    }

    /** Android остановил Sensor_Service (`onDestroy`): сессия закрывается «прервано системой» (4.10, 5.5). */
    fun shutdown() {
        inbox.trySend(Input.Event(SessionEvent.SystemStopped))
        inbox.close()
    }

    private fun post(event: SessionEvent) {
        inbox.trySend(Input.Event(event))
    }

    private suspend fun process(input: Input) {
        val event = when (input) {
            is Input.Event -> input.event
            is Input.Command -> input.command.toEvent() ?: guarded { startConditions() } ?: SessionEvent.Start(
                cameraAvailable = false, micAvailable = false, consentValid = false, notificationsAllowed = false,
            )
        }
        dispatch(event)
    }

    private suspend fun dispatch(event: SessionEvent) {
        val before = _state.value
        val (next, effects) = SessionStateMachine.reduce(before, event, clock.timestamp())
        val starting = next is SessionState.Running && (before is SessionState.Idle || before is SessionState.Ended)
        if (starting) {
            next as SessionState.Running
            val model = modelFor(next)
            val shown = model != null && guarded { indicator.show(model, next.sensors) } == true
            if (!shown) {
                // Без Индикатора_датчиков датчики не включаются и запись не создаётся (4.9).
                messages.show(SessionMessage.NOTIFICATIONS_REQUIRED, null)
                onFinished()
                return
            }
            lastModel = model
            _state.value = next
            beginSession()
            effects.forEach { execute(it) }
            return
        }
        _state.value = next
        if (next is SessionState.Ended && before !is SessionState.Ended) {
            // Сначала выключить датчики и убрать Индикатор (≤ 1 с), потом сохранять запись.
            effects.filterIsInstance<SessionEffect.DisableSensor>().forEach { execute(it) }
            endSession()
            effects.filterNot { it is SessionEffect.DisableSensor }.forEach { execute(it) }
            onFinished()
            return
        }
        effects.forEach { execute(it) }
        if (next is SessionState.Paused && next.resuming != null && (before as? SessionState.Paused)?.resuming == null) {
            watchResume(next.before.sensors)
        }
        if (next is SessionState.Paused && next.resuming == null) resumeWatch?.cancel()
        if (next is SessionState.Idle || next is SessionState.Ended) onFinished() // сессия не началась (3.8, 1.4)
    }

    private suspend fun execute(effect: SessionEffect) {
        when (effect) {
            is SessionEffect.EnableSensor -> when (effect.sensor) {
                Sensor.CAMERA -> guarded { camera.start() }
                Sensor.MIC -> {
                    loudness.reset()
                    guarded { speech.start(language()) }
                }
            }
            is SessionEffect.DisableSensor -> when (effect.sensor) {
                Sensor.CAMERA -> guarded { camera.stop() }
                Sensor.MIC -> {
                    guarded { speech.stop() }
                    loudness.reset()
                }
            }
            is SessionEffect.StartPauseTimer -> {
                pauseTimer?.cancel()
                val waitMs = effect.until.epochSeconds * 1_000 - clock.now().toEpochMilli()
                pauseTimer = scope.launch {
                    delay(waitMs.coerceAtLeast(0))
                    post(SessionEvent.PauseExpired)
                }
            }
            SessionEffect.CancelPauseTimer -> {
                pauseTimer?.cancel()
                pauseTimer = null
            }
            SessionEffect.PlayResumeBeep -> guarded { beeper.beep() }
            SessionEffect.OpenRecord -> guarded { recorder.open(RecordKind.ACTIVE_SESSION) }
            is SessionEffect.Record -> guarded { recorder.append(effect.event) }
            is SessionEffect.CloseRecord -> guarded { if (recorder.isOpen) recorder.close(effect.reason) }
            is SessionEffect.ShowMessage -> guarded { messages.show(effect.message, effect.sensor) }
        }
    }

    /** Датчики после выхода из Паузы: успех, если все включились за [resumeTimeoutMs] (3.4, 3.10). */
    private fun watchResume(sensors: Set<Sensor>) {
        resumeWatch?.cancel()
        resumeWatch = scope.launch {
            val ok = withTimeoutOrNull(resumeTimeoutMs) {
                if (Sensor.CAMERA in sensors) camera.status.first { it == CameraStatus.ACTIVE }
                if (Sensor.MIC in sensors) speech.status.first { it == SpeechStatus.ACTIVE }
            }
            if (ok != null) {
                post(SessionEvent.SensorsEnabled)
            } else {
                val failed = when {
                    Sensor.CAMERA in sensors && camera.status.value != CameraStatus.ACTIVE -> Sensor.CAMERA
                    else -> Sensor.MIC
                }
                post(SessionEvent.ResumeFailed(failed))
            }
        }
    }

    private fun beginSession() {
        sessionJob?.cancel()
        firedReminders.clear()
        riskJob = SupervisorJob(job)
        val session = SupervisorJob(job)
        sessionJob = session
        val s = CoroutineScope(scope.coroutineContext + session)
        // Маршрут и блокировка известны до первой Подсказки сессии (8.3, 8.11).
        if (!privateOutputStarted) {
            privateOutputStarted = true
            guarded { privateOutput.start() }
        }
        guarded { battery.start() }

        s.launch { battery.frameRate.collect { guarded { camera.setFrameRate(it) } } }
        s.launch {
            combine(_state, camera.status, speech.status, battery.economy) { st, cam, mic, eco -> modelFor(st, cam, mic, eco) }
                .collect { model ->
                    if (model != null && model != lastModel) {
                        lastModel = model
                        guarded { indicator.update(model) }
                    }
                }
        }
        s.launch { camera.signs.collect { signs -> if (isRunning()) forwardSigns(signs) } }
        s.launch {
            speech.rms.collect { rms ->
                if (isRunning()) loudness.onRms(rms)?.let { forwardSigns(setOf(it)) }
            }
        }
        s.launch {
            speech.fragments.collect { fragment ->
                if (isRunning()) launchRisk { risk.onTranscript(fragment) }
            }
        }
        s.launch {
            reminders.nextPlanned.collectLatest { next ->
                if (next == null || next.key in firedReminders) return@collectLatest
                val waitMs = Duration.between(clock.now(), next.at).toMillis()
                if (waitMs > 0) delay(waitMs)
                if (firedReminders.add(next.key)) guarded { reminders.fire(next.key) }
            }
        }
    }

    /** Остановка датчиков (повторный вызов безопасен) и очистка памяти не позже 1 с (6.11). */
    private fun endSession() {
        stopSessionJobs()
        guarded { camera.stop() }
        guarded { speech.stop() }
        guarded { battery.stop() }
        guarded { indicator.remove() }
        stopPrivateOutput()
        lastModel = null
    }

    /** Подсказки сессии уже отменены; уведомления Подсказок остаются, блокировку отслеживает их владелец. */
    private fun stopPrivateOutput() {
        if (!privateOutputStarted) return
        privateOutputStarted = false
        guarded { privateOutput.stop() }
    }

    private fun stopSessionJobs() {
        sessionJob?.cancel()
        sessionJob = null
        riskJob.cancelChildren()
        pauseTimer?.cancel()
        pauseTimer = null
        resumeWatch?.cancel()
        resumeWatch = null
        window.clear()
        loudness.reset()
    }

    private fun forwardSigns(signs: Set<SignId>) {
        if (signs.isEmpty()) return
        val current = window.add(signs)
        launchRisk { risk.onSigns(current) }
    }

    private fun launchRisk(block: suspend () -> Unit) {
        CoroutineScope(scope.coroutineContext + riskJob).launch { guarded { block() } }
    }

    private fun isRunning() = _state.value is SessionState.Running

    private fun modelFor(st: SessionState): IndicatorModel? =
        modelFor(st, camera.status.value, speech.status.value, battery.economy.value)

    private fun modelFor(st: SessionState, cam: CameraStatus, mic: SpeechStatus, economy: Boolean): IndicatorModel? {
        val running = st as? SessionState.Running
        val camUnavailable = running?.camera == true && cam == CameraStatus.UNAVAILABLE
        val micUnavailable = running?.mic == true && mic in MIC_UNAVAILABLE
        val statuses = buildSet {
            if (camUnavailable) add(IndicatorStatus.CAMERA_UNAVAILABLE)
            if (micUnavailable) add(IndicatorStatus.MIC_UNAVAILABLE)
            if (economy) add(IndicatorStatus.BATTERY_ECONOMY)
        }
        val model = IndicatorMapper.map(st, statuses) ?: return null
        return model.copy(
            cameraActive = model.cameraActive && !camUnavailable,
            micActive = model.micActive && !micUnavailable,
        )
    }

    private inline fun <T> guarded(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Сбой одного соавтора не прерывает сессию; подробности не пишутся (6.12).
        null
    }

    companion object {
        /** Срок включения датчиков после Паузы (3.4, 3.10). */
        const val RESUME_TIMEOUT_MS = 2_000L

        private val MIC_UNAVAILABLE = setOf(
            SpeechStatus.MIC_BUSY,
            SpeechStatus.TEMPORARILY_UNAVAILABLE,
            SpeechStatus.UNAVAILABLE_LANGUAGE,
        )
    }
}
