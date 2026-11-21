package app.companion.ui.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.companion.core.session.IndicatorModel
import app.companion.core.session.IndicatorStatus
import app.companion.core.session.PauseDuration
import app.companion.core.session.Sensor
import app.companion.core.session.SessionEffect
import app.companion.core.session.SessionMessage
import app.companion.core.speech.SpeechStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Управление Активной_сессией. Реализует `:app`, отправляя `ServiceActions` в Sensor_Service
 * (`:ui` не зависит от `:sensors`).
 */
interface SessionControls {
    fun pause()
    fun pauseFor(duration: PauseDuration)
    fun resume()
    fun stop()
}

/** Кнопки экрана сессии (3.2–3.6, 4.7). */
enum class SessionButton { PAUSE, PAUSE_15, PAUSE_30, PAUSE_60, RESUME, STOP }

/** Статусы датчиков и голосовых функций (5.4, 5.8, 7.4, 7.5, 8.7). */
enum class SessionStatusNote {
    CAMERA_UNAVAILABLE,
    MIC_UNAVAILABLE,
    BATTERY_ECONOMY,
    VOICE_UNAVAILABLE_LANGUAGE,
    VOICE_TEMPORARILY_UNAVAILABLE,

    /** TextToSpeech недоступен: Подсказки приходят текстовым уведомлением с вибрацией (8.7). */
    TEXT_PROMPTS,
}

/** Сообщения Пользователю по кодам [SessionMessage]; остаются на экране, пока их не закроют (2.2, 2.3). */
enum class SessionNotice {
    CONSENT_REQUIRED,
    NOTIFICATIONS_REQUIRED,
    NO_SENSORS,
    NO_CAMERA,
    NO_MIC,
    CAMERA_REVOKED,
    MIC_REVOKED,
    ALL_REVOKED,
    RESUME_FAILED_CAMERA,
    RESUME_FAILED_MIC,
    ;

    companion object {
        /** Сообщение для кода [message]; null, если для кода нужен датчик, а [sensor] не указан. */
        fun of(message: SessionMessage, sensor: Sensor?): SessionNotice? = when (message) {
            SessionMessage.CONSENT_REQUIRED -> CONSENT_REQUIRED
            SessionMessage.NOTIFICATIONS_REQUIRED -> NOTIFICATIONS_REQUIRED
            SessionMessage.NO_SENSORS_AVAILABLE -> NO_SENSORS
            SessionMessage.ALL_SENSORS_REVOKED -> ALL_REVOKED
            SessionMessage.SENSOR_UNAVAILABLE -> bySensor(sensor, NO_CAMERA, NO_MIC)
            SessionMessage.SENSOR_REVOKED -> bySensor(sensor, CAMERA_REVOKED, MIC_REVOKED)
            SessionMessage.RESUME_FAILED -> bySensor(sensor, RESUME_FAILED_CAMERA, RESUME_FAILED_MIC)
        }

        private fun bySensor(sensor: Sensor?, camera: SessionNotice, mic: SessionNotice): SessionNotice? = when (sensor) {
            Sensor.CAMERA -> camera
            Sensor.MIC -> mic
            null -> null
        }
    }
}

data class SessionUiState(
    /** Активная_сессия идёт или стоит на Паузе. */
    val active: Boolean = false,
    /** «На паузе» (4.7). */
    val paused: Boolean = false,
    val cameraActive: Boolean = false,
    val micActive: Boolean = false,
    val buttons: List<SessionButton> = emptyList(),
    val statuses: List<SessionStatusNote> = emptyList(),
    val notices: List<SessionNotice> = emptyList(),
)

/**
 * Экран сессии. [indicator] — модель Индикатора_датчиков из `IndicatorMapper` (null, если сессия не идёт),
 * [speechStatus] — состояние Speech_Engine, [ttsUnavailable] — Voice_Output перешёл на текстовые уведомления,
 * [messages] — сообщения Sensor_Service. Кнопки вызывают [controls].
 */
class SessionViewModel(
    indicator: Flow<IndicatorModel?>,
    speechStatus: Flow<SpeechStatus>,
    ttsUnavailable: Flow<Boolean>,
    messages: Flow<SessionEffect.ShowMessage>,
    private val controls: SessionControls,
) : ViewModel() {

    private val notices = MutableStateFlow<List<SessionNotice>>(emptyList())

    val state: StateFlow<SessionUiState> =
        combine(indicator, speechStatus, ttsUnavailable, notices) { model, speech, noTts, shown ->
            uiState(model, speech, noTts, shown)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionUiState())

    init {
        viewModelScope.launch {
            messages.collect { msg ->
                val notice = SessionNotice.of(msg.message, msg.sensor) ?: return@collect
                notices.update { if (notice in it) it else it + notice }
            }
        }
    }

    /** Нажатие кнопки; кнопки, которых сейчас нет на экране, игнорируются. */
    fun onButton(button: SessionButton) {
        if (button !in state.value.buttons) return
        when (button) {
            SessionButton.PAUSE -> controls.pause()
            SessionButton.PAUSE_15 -> controls.pauseFor(PauseDuration.MIN_15)
            SessionButton.PAUSE_30 -> controls.pauseFor(PauseDuration.MIN_30)
            SessionButton.PAUSE_60 -> controls.pauseFor(PauseDuration.MIN_60)
            SessionButton.RESUME -> controls.resume()
            SessionButton.STOP -> controls.stop()
        }
    }

    fun onDismissNotice(notice: SessionNotice) = notices.update { it - notice }

    private fun uiState(
        model: IndicatorModel?,
        speech: SpeechStatus,
        noTts: Boolean,
        shown: List<SessionNotice>,
    ): SessionUiState {
        if (model == null) return SessionUiState(notices = shown)
        val buttons = if (model.paused) {
            listOf(SessionButton.RESUME, SessionButton.STOP)
        } else {
            listOf(SessionButton.PAUSE, SessionButton.PAUSE_15, SessionButton.PAUSE_30, SessionButton.PAUSE_60, SessionButton.STOP)
        }
        val notes = buildSet {
            if (IndicatorStatus.CAMERA_UNAVAILABLE in model.statuses) add(SessionStatusNote.CAMERA_UNAVAILABLE)
            if (IndicatorStatus.MIC_UNAVAILABLE in model.statuses) add(SessionStatusNote.MIC_UNAVAILABLE)
            if (IndicatorStatus.BATTERY_ECONOMY in model.statuses) add(SessionStatusNote.BATTERY_ECONOMY)
            when (speech) {
                SpeechStatus.UNAVAILABLE_LANGUAGE -> add(SessionStatusNote.VOICE_UNAVAILABLE_LANGUAGE)
                SpeechStatus.TEMPORARILY_UNAVAILABLE -> add(SessionStatusNote.VOICE_TEMPORARILY_UNAVAILABLE)
                SpeechStatus.MIC_BUSY -> add(SessionStatusNote.MIC_UNAVAILABLE)
                SpeechStatus.ACTIVE, SpeechStatus.PAUSED -> Unit
            }
            if (noTts) add(SessionStatusNote.TEXT_PROMPTS)
        }
        return SessionUiState(
            active = true,
            paused = model.paused,
            cameraActive = model.cameraActive,
            micActive = model.micActive,
            buttons = buttons,
            statuses = SessionStatusNote.entries.filter { it in notes },
            notices = shown,
        )
    }
}
