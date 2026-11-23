package app.companion.core.speech

import app.companion.core.model.Language
import kotlinx.coroutines.flow.StateFlow

/** Куда можно выводить речь. Решение «речь или Тихое_уведомление_подсказки» принимает [PromptOutput]. */
enum class OutputRoute {
    /** Дневные Подсказки и фразы поддержки: только Приватный_аудиовывод (5.7, 8.3). */
    PRIVATE_ONLY,

    /** Вечерний диалог и прочие ответы: встроенный динамик или любое устройство (Д9). */
    ANY,
}

/** Готовность движка синтеза для языка. [UNAVAILABLE] — нет голоса языка, отказ движка или инициализация > 5 с (8.7). */
enum class TtsReadiness { INITIALIZING, READY, UNAVAILABLE }

/** Итог произнесения текста. */
sealed interface SpeakResult {
    /** Речь закончилась. */
    data object Completed : SpeakResult

    /** Речь не началась за 3 с (10.13). */
    data object NotStarted : SpeakResult

    /** Только [OutputRoute.PRIVATE_ONLY]: маршрут перестал быть приватным, речь остановлена без переключения (8.4). */
    data object RouteLost : SpeakResult

    /** Ошибка синтеза до или во время речи, отказ или окончательная потеря аудиофокуса (8.8). */
    data object Failed : SpeakResult
}

/** Голосовой вывод. Реализация на Android TTS живёт в `:speech`. */
interface VoiceOutput {
    /**
     * Возвращается после окончания речи. Запасной путь (Тихое_уведомление_подсказки) — в [PromptOutput],
     * а не здесь. [SpeakResult.NotStarted] — речь не началась за 3 с (10.13).
     */
    suspend fun speak(text: String, language: Language, route: OutputRoute): SpeakResult

    fun stop()

    /** Готовность движка для [language] в момент вызова (8.7, 8.9). */
    fun readiness(language: Language): TtsReadiness

    /** true только пока звучит речь; на это время распознаватель остановлен (8.2). */
    val speaking: StateFlow<Boolean>
}
