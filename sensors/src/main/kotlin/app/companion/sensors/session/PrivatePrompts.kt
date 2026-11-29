package app.companion.sensors.session

import app.companion.core.risk.RiskAgent
import app.companion.core.speech.PrivatePromptOutput
import app.companion.core.speech.RouteState
import app.companion.core.speech.SilentPromptNotifier
import app.companion.core.speech.VoiceOutput
import app.companion.core.time.Clock

/**
 * Соавторы приватного вывода Подсказок (8.1, 8.3, 8.4, 8.9, 8.11, 8.14). Реализации живут в `:speech`
 * (`TtsVoiceOutput`, `PrivateAudioRoute`, `AndroidSilentPromptNotifier`, `LockStateMonitor`) и подключаются
 * в `:app`; `:sensors` от `:speech` не зависит и видит только типы `:core` и операции.
 */
interface PrivatePromptPorts {
    /** `TtsVoiceOutput`. Используется только внутри [PrivatePromptOutput]; Подсказки сюда напрямую не идут. */
    val voiceOutput: VoiceOutput

    /** Тихое_уведомление_подсказки (`AndroidSilentPromptNotifier`). */
    val silentPrompts: SilentPromptNotifier

    /**
     * Фактический маршрут речи перед каждой Подсказкой: `PrivateAudioRoute.current()` (конфликт 8).
     * Вызывается на главном потоке.
     */
    fun promptRoute(): RouteState

    /** Громкость Voice_Output из настроек, 0..100 % (8.5, 8.9). */
    fun voiceVolumePercent(): Int

    /** Начало Активной_сессии: `PrivateAudioRoute.start()` — слежение за подключением и отключением наушников (8.4). */
    fun startAudioRoute()

    /** Конец Активной_сессии: `PrivateAudioRoute.stop()`. */
    fun stopAudioRoute()

    /**
     * Начало Активной_сессии: `LockStateMonitor` следит за блокировкой экрана (8.11, 8.14, конфликт 9).
     * Не заменяет обработчик, который зарегистрировал `AndroidSilentPromptNotifier`.
     */
    fun holdLockWatch()

    /**
     * Конец Активной_сессии: сессия больше не держит `LockStateMonitor`. Если ещё показаны уведомления
     * Подсказок, монитор продолжает работать, пока они не будут закрыты: после разблокировки в них
     * появляется полный текст (8.14).
     */
    fun releaseLockWatch()
}

/** Приватный вывод на время Активной_сессии. */
interface PrivateOutputPort {
    /** Вызывается после показа Индикатора_датчиков и до включения датчиков. */
    fun start()

    /** Вызывается при завершении Активной_сессии; повторный вызов безопасен. */
    fun stop()
}

/** [PrivateOutputPort]: маршрут и слежение за блокировкой на время сессии. */
fun PrivatePromptPorts.sessionOutput(): PrivateOutputPort = object : PrivateOutputPort {
    override fun start() {
        try {
            startAudioRoute()
        } finally {
            holdLockWatch()
        }
    }

    override fun stop() {
        try {
            stopAudioRoute()
        } finally {
            releaseLockWatch()
        }
    }
}

/**
 * Единственный путь дневной Подсказки сессии: [PrivatePromptOutput] на [PrivatePromptPorts.voiceOutput]
 * с маршрутом [PrivatePromptPorts.promptRoute] — речь только в Приватный_аудиовывод, иначе
 * Тихое_уведомление_подсказки (8.1, 8.3, 8.4, 8.7–8.9).
 */
fun PrivatePromptPorts.promptOutput(clock: Clock): PrivatePromptOutput = PrivatePromptOutput(
    voice = voiceOutput,
    route = ::promptRoute,
    volumePercent = ::voiceVolumePercent,
    silent = silentPrompts,
    clock = clock,
)

/**
 * [RiskInput] сессии: Risk_Agent из [agent], построенный на [promptOutput]. Тип параметра [agent] —
 * [PrivatePromptOutput], поэтому Risk_Agent сессии не получает [VoiceOutput] в роли вывода Подсказок.
 */
fun PrivatePromptPorts.riskInput(clock: Clock, agent: (PrivatePromptOutput) -> RiskAgent): RiskInput =
    agent(promptOutput(clock)).asRiskInput()
