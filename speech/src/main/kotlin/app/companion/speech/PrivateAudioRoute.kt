package app.companion.speech

import android.content.Context
import app.companion.core.speech.AudioDeviceAnswers
import app.companion.core.speech.AudioOutputClassifier
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice
import app.companion.core.speech.RouteState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Источник состояния аудиовывода. Методы, кроме событий [Listener], вызываются только с главного потока. */
interface AudioRouteSource {
    /** События могут приходить с любого потока. */
    interface Listener {
        /** Подключено устройство вывода (или колбэк только что зарегистрирован). */
        fun onDevicesAdded()

        /** Отключены устройства вывода [removed]. */
        fun onDevicesRemoved(removed: List<OutputDevice>)

        /** `ACTION_AUDIO_BECOMING_NOISY`: звук вот-вот уйдёт на встроенный динамик. */
        fun onBecomingNoisy()

        /** Сменился режим `AudioManager` (звонок). */
        fun onModeChanged()
    }

    /** Есть ли фактический маршрут речи (`true` на API 33+; ниже используется [AudioOutputClassifier.routeFromConnected]). */
    val supportsActualRoute: Boolean get() = true

    /** Все подключённые устройства вывода (`getDevices(GET_DEVICES_OUTPUTS)`). */
    fun connectedOutputs(): List<OutputDevice>

    /** Фактический маршрут речи (`getAudioDevicesForAttributes(USAGE_ASSISTANT, CONTENT_TYPE_SPEECH)`). */
    fun routeDevices(): List<OutputDevice>

    /** Идёт телефонный звонок или VoIP-разговор (`MODE_IN_CALL`, `MODE_IN_COMMUNICATION`). */
    fun inCall(): Boolean

    fun start(listener: Listener)

    fun stop()
}

/**
 * Приватный маршрут речи (роль `PrivateAudioRoute`, конфликт 8; Требования 8.3, 8.4, 5.8).
 *
 * - [state] — фактический маршрут [AudioRouteSource.routeDevices], классифицированный [AudioOutputClassifier]
 *   с ответами [AudioDeviceAnswers.answers]. Маршрут пересчитывается при каждом изменении устройств,
 *   при каждом изменении ответов и в [current] перед каждой Подсказкой.
 * - Переход `Private → NotPrivate`, отключение устройства из приватного маршрута и `ACTION_AUDIO_BECOMING_NOISY`
 *   сразу вызывают [onPrivateRouteLost] — обычно `TtsVoiceOutput.onPrivateRouteLost()`: Подсказка прекращается
 *   и не продолжается через другое устройство (8.4).
 * - Устройство маршрута без ответа Пользователя ([RouteState.NotPrivate.needsAnswer]) передаётся
 *   [onDeviceQuestion] («Это наушники или очки?») один раз за подключение: повторно — только после того,
 *   как устройство пропало из подключённых и подключилось снова. Пока ответа нет, маршрут не приватный.
 * - [inCall] — звонок по аудиорежиму, без `READ_PHONE_STATE` (5.8).
 *
 * Колбэки вызываются на главном потоке и только между [start] и [stop].
 */
class PrivateAudioRoute(
    private val source: AudioRouteSource,
    private val answers: AudioDeviceAnswers,
    private val mainThread: MainThread,
    private val scope: CoroutineScope,
    private val onPrivateRouteLost: () -> Unit,
    private val onDeviceQuestion: (OutputDevice) -> Unit,
) {
    constructor(
        context: Context,
        answers: AudioDeviceAnswers,
        scope: CoroutineScope,
        onPrivateRouteLost: () -> Unit,
        onDeviceQuestion: (OutputDevice) -> Unit,
    ) : this(AndroidAudioRouteSource(context), answers, HandlerMainThread(), scope, onPrivateRouteLost, onDeviceQuestion)

    private val _state = MutableStateFlow<RouteState>(RouteState.NotPrivate(emptyList()))
    val state: StateFlow<RouteState> = _state.asStateFlow()

    private val _inCall = MutableStateFlow(false)
    val inCall: StateFlow<Boolean> = _inCall.asStateFlow()

    private var running = false
    private var answersJob: Job? = null

    /** Устройства, о которых уже спросили за их текущее подключение. */
    private val asked = mutableSetOf<DeviceKey>()

    private val listener = object : AudioRouteSource.Listener {
        override fun onDevicesAdded() = mainThread.post { if (running) refresh() }

        override fun onDevicesRemoved(removed: List<OutputDevice>) = mainThread.post {
            if (!running) return@post
            val routeKeys = (_state.value as? RouteState.Private)?.devices.orEmpty().map { it.key }.toSet()
            val reported = refresh()
            if (!reported && removed.any { it.key in routeKeys }) onPrivateRouteLost()
        }

        override fun onBecomingNoisy() = mainThread.post {
            if (!running) return@post
            onPrivateRouteLost()
            refresh(reportLoss = false)
        }

        override fun onModeChanged() = mainThread.post { if (running) _inCall.value = source.inCall() }
    }

    fun start() = mainThread.post {
        if (running) return@post
        running = true
        source.start(listener)
        _inCall.value = source.inCall()
        refresh()
        answersJob = scope.launch {
            answers.answers.collect { mainThread.post { if (running) refresh() } }
        }
    }

    fun stop() = mainThread.post {
        if (!running) return@post
        running = false
        answersJob?.cancel()
        answersJob = null
        source.stop()
    }

    /**
     * Перечитывает фактический маршрут и возвращает его; вызывается на главном потоке перед каждой Подсказкой
     * (`TtsVoiceOutput(route = { privateAudioRoute.current() })`).
     */
    fun current(): RouteState {
        refresh()
        return _state.value
    }

    /** Пересчитывает [state]; возвращает `true`, если сообщил о потере приватного маршрута. */
    private fun refresh(reportLoss: Boolean = true): Boolean {
        val connected = source.connectedOutputs()
        val routeDevices = if (source.supportsActualRoute) source.routeDevices() else emptyList()
        val route = if (source.supportsActualRoute) {
            AudioOutputClassifier.route(routeDevices, answers.answers.value)
        } else {
            AudioOutputClassifier.routeFromConnected(connected, answers.answers.value)
        }
        val was = _state.value
        _state.value = route
        if (!running) return false

        val lost = reportLoss && was is RouteState.Private && route !is RouteState.Private
        if (lost) onPrivateRouteLost()

        val present = connected.mapTo(mutableSetOf()) { it.key }
        routeDevices.mapTo(present) { it.key }
        asked.retainAll(present)
        if (route is RouteState.NotPrivate) {
            route.needsAnswer.filter { asked.add(it.key) }.forEach(onDeviceQuestion)
        }
        return lost
    }
}
