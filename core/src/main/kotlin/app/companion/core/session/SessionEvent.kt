package app.companion.core.session

import app.companion.core.record.CloseReason
import app.companion.core.record.PauseExit
import app.companion.core.record.RecordEvent
import app.companion.core.time.Timestamp

/** Датчик Активной_сессии. */
enum class Sensor { CAMERA, MIC }

/** Срок паузы, который может выбрать Пользователь (3.6). */
enum class PauseDuration(val minutes: Long) { MIN_15(15), MIN_30(30), MIN_60(60) }

/** Состояние Активной_сессии. Время хранится как [Timestamp] с точностью до секунды (3.7). */
sealed interface SessionState {
    data object Idle : SessionState

    /** Сессия идёт; [camera] и [mic] показывают, какие датчики активны. */
    data class Running(val camera: Boolean, val mic: Boolean) : SessionState {
        val sensors: Set<Sensor>
            get() = buildSet { if (camera) add(Sensor.CAMERA); if (mic) add(Sensor.MIC) }
    }

    /**
     * Пауза. [before] — датчики, активные перед Паузой (4.8); [until] — конец срока паузы или null.
     * [resuming] не null, пока датчики включаются после «Продолжить» или истечения срока; запись о
     * выходе из Паузы делается только после [SessionEvent.SensorsEnabled] (3.10).
     */
    data class Paused(
        val before: Running,
        val since: Timestamp,
        val until: Timestamp?,
        val resuming: PauseExit? = null,
    ) : SessionState

    data class Ended(val reason: CloseReason) : SessionState
}

sealed interface SessionEvent {
    /** «Начать» (3.1). Доступность датчиков проверяет вызывающий: разрешение есть и датчик не занят. */
    data class Start(
        val cameraAvailable: Boolean,
        val micAvailable: Boolean,
        val consentValid: Boolean,
        val notificationsAllowed: Boolean,
    ) : SessionEvent

    data object Pause : SessionEvent
    data class PauseFor(val duration: PauseDuration) : SessionEvent
    data object Resume : SessionEvent
    data object PauseExpired : SessionEvent

    /** Датчики включились после выхода из Паузы. */
    data object SensorsEnabled : SessionEvent

    /** Датчик [sensor] не включился за 2 секунды после выхода из Паузы (3.10). */
    data class ResumeFailed(val sensor: Sensor) : SessionEvent

    data object Stop : SessionEvent
    data object IndicatorGone : SessionEvent

    /** Отозваны разрешения на [sensors] в настройках Android (2.8). */
    data class PermissionRevoked(val sensors: Set<Sensor>) : SessionEvent {
        init { require(sensors.isNotEmpty()) { "no sensors revoked" } }
    }

    data object ConsentRevoked : SessionEvent

    /** Android остановил Sensor_Service (запись «прервано системой»). */
    data object SystemStopped : SessionEvent
}

/** Коды сообщений Пользователю; текст на Выбранном_языке подставляет UI. */
enum class SessionMessage {
    /** Согласие не получено: показать экран согласия (1.4). */
    CONSENT_REQUIRED,

    /** Нет разрешения на уведомления: без Индикатора_датчиков работа невозможна (2.6, 4.9). */
    NOTIFICATIONS_REQUIRED,

    /** Недоступны оба датчика: сессия невозможна, кнопка настроек (2.4, 3.8). */
    NO_SENSORS_AVAILABLE,

    /** Сессия идёт без датчика [SessionEffect.ShowMessage.sensor]: список недоступных функций (2.2, 2.3, 3.8). */
    SENSOR_UNAVAILABLE,

    /** Разрешение на датчик отозвано, сессия продолжается без него (2.8). */
    SENSOR_REVOKED,

    /** Отозваны оба разрешения, сессия завершена (2.8). */
    ALL_SENSORS_REVOKED,

    /** Датчик не удалось включить после Паузы (3.10). */
    RESUME_FAILED,
}

/** Эффекты, которые исполняет Sensor_Service. */
sealed interface SessionEffect {
    data class EnableSensor(val sensor: Sensor) : SessionEffect
    data class DisableSensor(val sensor: Sensor) : SessionEffect
    data class StartPauseTimer(val until: Timestamp) : SessionEffect
    data object CancelPauseTimer : SessionEffect

    /** Звуковой сигнал возобновления длительностью не более 1 секунды (3.6). */
    data object PlayResumeBeep : SessionEffect

    /** Открыть новую Запись_сессии (3.1). */
    data object OpenRecord : SessionEffect
    data class Record(val event: RecordEvent) : SessionEffect

    /** Закрыть Запись_сессии с причиной (3.5, 4.10). */
    data class CloseRecord(val reason: CloseReason) : SessionEffect
    data class ShowMessage(val message: SessionMessage, val sensor: Sensor? = null) : SessionEffect
}
