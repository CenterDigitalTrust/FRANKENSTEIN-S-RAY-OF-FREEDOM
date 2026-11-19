package app.companion.sensors

import android.content.Context
import android.content.Intent
import app.companion.core.session.PauseDuration
import app.companion.core.session.SessionEvent

/** Команда Sensor_Service из Intent: кнопки приложения и Индикатора_датчиков. */
sealed interface ServiceCommand {
    /** «Начать» (3.1). Условия запуска сервис берёт из [SensorServiceDependencies.startConditions]. */
    data object Start : ServiceCommand
    data object Pause : ServiceCommand
    data class PauseFor(val duration: PauseDuration) : ServiceCommand
    data object Resume : ServiceCommand
    data object Stop : ServiceCommand

    /** Пользователь смахнул Индикатор_датчиков (`deleteIntent`, 4.10, конфликт 4). */
    data object IndicatorDismissed : ServiceCommand

    /** Событие машины состояний; для [Start] его собирает сервис. */
    fun toEvent(): SessionEvent? = when (this) {
        Start -> null
        Pause -> SessionEvent.Pause
        is PauseFor -> SessionEvent.PauseFor(duration)
        Resume -> SessionEvent.Resume
        Stop -> SessionEvent.Stop
        IndicatorDismissed -> SessionEvent.IndicatorGone
    }
}

/**
 * Действия Intent для [SensorService] и построители Intent.
 *
 * «Начать» отправляется из Companion_App на переднем плане через [send] (`startService`): сервис сам
 * вызывает `startForeground` до захвата (4.2) или останавливается, если сессию начать нельзя (3.8, 4.9).
 * Кнопки Индикатора_датчиков приходят как `PendingIntent.getService` в уже работающий сервис.
 */
object ServiceActions {
    private const val PREFIX = "app.companion.sensors.action."

    const val START = PREFIX + "START"
    const val PAUSE = PREFIX + "PAUSE"
    const val PAUSE_FOR = PREFIX + "PAUSE_FOR"
    const val RESUME = PREFIX + "RESUME"
    const val STOP = PREFIX + "STOP"
    const val INDICATOR_DISMISSED = PREFIX + "INDICATOR_DISMISSED"

    /** Срок паузы в минутах для [PAUSE_FOR]: 15, 30 или 60 (3.6). */
    const val EXTRA_PAUSE_MINUTES = "app.companion.sensors.extra.PAUSE_MINUTES"

    fun intent(context: Context, action: String): Intent =
        Intent(context, SensorService::class.java).setAction(action)

    fun start(context: Context): Intent = intent(context, START)
    fun pause(context: Context): Intent = intent(context, PAUSE)
    fun pauseFor(context: Context, duration: PauseDuration): Intent =
        intent(context, PAUSE_FOR).putExtra(EXTRA_PAUSE_MINUTES, duration.minutes)
    fun resume(context: Context): Intent = intent(context, RESUME)
    fun stop(context: Context): Intent = intent(context, STOP)
    fun indicatorDismissed(context: Context): Intent = intent(context, INDICATOR_DISMISSED)

    /** Отправляет команду сервису. */
    fun send(context: Context, intent: Intent) {
        context.startService(intent)
    }

    /** Разбирает действие Intent; null, если действие неизвестно или срок паузы не 15/30/60 минут. */
    fun parse(action: String?, pauseMinutes: Long?): ServiceCommand? = when (action) {
        START -> ServiceCommand.Start
        PAUSE -> ServiceCommand.Pause
        PAUSE_FOR -> PauseDuration.entries.firstOrNull { it.minutes == pauseMinutes }?.let(ServiceCommand::PauseFor)
        RESUME -> ServiceCommand.Resume
        STOP -> ServiceCommand.Stop
        INDICATOR_DISMISSED -> ServiceCommand.IndicatorDismissed
        else -> null
    }
}
