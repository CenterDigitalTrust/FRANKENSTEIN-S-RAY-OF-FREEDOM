package app.companion.core.speech

import app.companion.core.model.Language
import kotlinx.coroutines.flow.StateFlow

/** Итог произнесения текста. */
sealed interface SpeakResult {
    /** Речь закончилась. */
    data object Completed : SpeakResult

    /** Речь не началась за 3 с (10.13). */
    data object NotStarted : SpeakResult

    /** Ошибка синтеза; [fallbackShown] — текст показан уведомлением вместо речи. */
    data class Failed(val fallbackShown: Boolean) : SpeakResult
}

/** Голосовой вывод. Реализация на Android TTS живёт в `:speech`. */
interface VoiceOutput {
    /** Возвращается после окончания речи. NotStarted — не началась за 3 с (10.13). */
    suspend fun speak(text: String, language: Language): SpeakResult

    fun stop()

    /** true, пока идёт речь; на это время распознаватель остановлен (8.2). */
    val speaking: StateFlow<Boolean>
}
