package app.companion.sensors.session

import app.companion.core.model.SignId
import app.companion.core.reminder.ReminderController
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderKeyAt
import app.companion.core.risk.RiskAgent
import app.companion.core.session.IndicatorModel
import app.companion.core.session.Sensor
import app.companion.core.session.SessionMessage
import app.companion.sensors.camera.CameraStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Камера сессии: CameraController + ImageLabelSignSource. Наружу уходят только Признаки (6.12). */
interface CameraPort {
    val status: StateFlow<CameraStatus>

    /** Признаки из Анонимизированных_кадров. */
    val signs: Flow<Set<SignId>>
    fun start()
    fun stop()
    fun setFrameRate(fps: Int)
}

/** Режим экономии заряда (5.6). */
interface BatteryPort {
    val economy: StateFlow<Boolean>
    val frameRate: StateFlow<Int>
    fun start()
    fun stop()
}

/** Индикатор_датчиков: постоянное уведомление сервиса переднего плана. */
interface IndicatorPort {
    /** Первый показ (`startForeground`) до захвата (4.2). false — показ запрещён системой (4.9). */
    fun show(model: IndicatorModel, sensors: Set<Sensor>): Boolean
    fun update(model: IndicatorModel)
    fun remove()
}

/** Сигнал возобновления не длиннее 1 с (3.6). */
fun interface Beeper {
    fun beep()
}

/** Вход Risk_Agent: Признаки и фрагменты дневной расшифровки. */
interface RiskInput {
    suspend fun onSigns(signs: Set<SignId>)

    /** Фрагмент расшифровки; Risk_Agent сразу извлекает Признаки и отбрасывает текст (6.9). */
    suspend fun onTranscript(fragment: String)
}

/** Вечернее_напоминание во время Активной_сессии (12.25, конфликт 6). */
interface SessionReminders {
    val nextPlanned: StateFlow<ReminderKeyAt?>

    /** Общий путь с будильником: показ занимается в Журнале_напоминаний, дубль получает отказ. */
    suspend fun fire(key: ReminderKey): Boolean
}

/** Сообщения Пользователю; текст на Выбранном_языке подставляет UI. */
fun interface SessionMessages {
    fun show(message: SessionMessage, sensor: Sensor?)
}

fun RiskAgent.asRiskInput(): RiskInput = object : RiskInput {
    override suspend fun onSigns(signs: Set<SignId>) = this@asRiskInput.onSigns(signs)
    override suspend fun onTranscript(fragment: String) = this@asRiskInput.onTranscript(fragment)
}

fun ReminderController.asSessionReminders(): SessionReminders = object : SessionReminders {
    override val nextPlanned: StateFlow<ReminderKeyAt?> get() = this@asSessionReminders.nextPlanned
    override suspend fun fire(key: ReminderKey): Boolean = this@asSessionReminders.fire(key)
}
