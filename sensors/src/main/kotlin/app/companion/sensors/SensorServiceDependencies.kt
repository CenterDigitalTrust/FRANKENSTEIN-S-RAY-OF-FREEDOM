package app.companion.sensors

import android.app.PendingIntent
import android.content.Context
import app.companion.core.model.Language
import app.companion.core.record.SessionRecorder
import app.companion.core.risk.RiskAgent
import app.companion.core.session.IndicatorModel
import app.companion.core.session.SessionEvent
import app.companion.core.signs.SignDetectorConfig
import app.companion.core.signs.SignWindow
import app.companion.core.speech.PrivatePromptOutput
import app.companion.core.speech.SpeechEngine
import app.companion.core.time.Clock
import app.companion.sensors.session.IndicatorStrings
import app.companion.sensors.session.PrivatePromptPorts
import app.companion.sensors.session.SessionMessages
import app.companion.sensors.session.SessionReminders
import kotlinx.coroutines.CoroutineScope

/**
 * Соавторы [SensorService] из других модулей. Заполняет `:app` (Hilt, задача 27.1) через [install]
 * в `Application.onCreate`; `:sensors` не зависит от `:data`, `:speech` и `:app`.
 *
 * Операции приватного вывода Подсказок ([PrivatePromptPorts]) `:app` реализует объектами `:speech`:
 * `TtsVoiceOutput`, `PrivateAudioRoute`, `AndroidSilentPromptNotifier`, `LockStateMonitor`.
 */
interface SensorServiceDependencies : PrivatePromptPorts {
    val clock: Clock

    /** Область процесса: закрытие записи доходит до конца и после `onDestroy` сервиса. */
    val applicationScope: CoroutineScope
    val recorder: SessionRecorder
    val speech: SpeechEngine

    /**
     * Risk_Agent сессии на приватном выводе [output] (8.1, 8.3): строится с тем же [signWindow]. Сервис
     * вызывает один раз в `onCreate`; Подсказки этого Risk_Agent идут только через [output].
     */
    fun riskAgent(output: PrivatePromptOutput): RiskAgent
    val signWindow: SignWindow
    val signConfig: SignDetectorConfig

    /** См. `ReminderController.asSessionReminders()`. */
    val reminders: SessionReminders
    val messages: SessionMessages

    /** Канал Индикатора_датчиков; создаётся в `:app`. */
    val indicatorChannelId: String
    val indicatorSmallIcon: Int

    fun language(): Language
    fun indicatorStrings(): IndicatorStrings

    /** Нажатие на Индикатор открывает Companion_App; null — без перехода. */
    fun contentIntent(context: Context): PendingIntent?

    /**
     * Создаёт каналы уведомлений Подсказок до первой публикации; вызывается из `SensorService.onCreate`.
     * `:app` вызывает здесь `PromptChannels.ensure(context)` из `:speech`, от которого `:sensors` не зависит.
     */
    fun ensurePromptChannels(context: Context)

    /** Условия «Начать»: разрешения датчиков, Согласие, разрешение уведомлений (1.4, 2.6, 3.8). */
    suspend fun startConditions(): SessionEvent.Start

    /**
     * Модель Индикатора_датчиков после каждого показа и обновления; null — Индикатор убран, сессия не идёт.
     * `:app` показывает по ней состояние сессии на экранах (задача 27.1). По умолчанию ничего не делает.
     */
    fun onIndicator(model: IndicatorModel?) {}

    companion object {
        @Volatile
        private var installed: SensorServiceDependencies? = null

        fun install(dependencies: SensorServiceDependencies) {
            installed = dependencies
        }

        fun get(): SensorServiceDependencies =
            checkNotNull(installed) { "SensorServiceDependencies are not installed" }
    }
}
