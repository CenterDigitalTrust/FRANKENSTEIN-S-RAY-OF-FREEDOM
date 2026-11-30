package app.companion.session

import android.content.Context
import app.companion.core.session.IndicatorModel
import app.companion.core.session.PauseDuration
import app.companion.core.session.Sensor
import app.companion.core.session.SessionEffect
import app.companion.core.session.SessionMessage
import app.companion.sensors.ServiceActions
import app.companion.sensors.session.SessionMessages
import app.companion.ui.home.SessionStatus
import app.companion.ui.session.SessionControls
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map

/**
 * Состояние Активной_сессии для экранов. Sensor_Service сообщает модель Индикатора_датчиков
 * (`SensorServiceDependencies.onIndicator`) и сообщения Пользователю ([messages]); экраны читают их здесь,
 * потому что `:ui` не зависит от `:sensors`.
 */
class SessionMonitor : SessionMessages {
    private val _indicator = MutableStateFlow<IndicatorModel?>(null)
    val indicator: StateFlow<IndicatorModel?> = _indicator.asStateFlow()

    val status: Flow<SessionStatus> = indicator.map(::statusOf)

    private val _messages = MutableSharedFlow<SessionEffect.ShowMessage>(
        extraBufferCapacity = MESSAGE_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val messages: Flow<SessionEffect.ShowMessage> = _messages.asSharedFlow()

    fun onIndicator(model: IndicatorModel?) {
        _indicator.value = model
    }

    override fun show(message: SessionMessage, sensor: Sensor?) {
        _messages.tryEmit(SessionEffect.ShowMessage(message, sensor))
    }

    companion object {
        private const val MESSAGE_BUFFER = 8

        fun statusOf(model: IndicatorModel?): SessionStatus = when {
            model == null -> SessionStatus.IDLE
            model.paused -> SessionStatus.PAUSED
            else -> SessionStatus.RUNNING
        }
    }
}

/** Кнопки экрана сессии отправляют команды в Sensor_Service (`startService`, 3.2–3.6). */
class ServiceSessionControls(context: Context) : SessionControls {
    private val context = context.applicationContext

    override fun pause() = ServiceActions.send(context, ServiceActions.pause(context))
    override fun pauseFor(duration: PauseDuration) = ServiceActions.send(context, ServiceActions.pauseFor(context, duration))
    override fun resume() = ServiceActions.send(context, ServiceActions.resume(context))
    override fun stop() = ServiceActions.send(context, ServiceActions.stop(context))

    /** «Начать» (3.1): условия запуска проверяет сам Sensor_Service. */
    fun start() = ServiceActions.send(context, ServiceActions.start(context))
}
