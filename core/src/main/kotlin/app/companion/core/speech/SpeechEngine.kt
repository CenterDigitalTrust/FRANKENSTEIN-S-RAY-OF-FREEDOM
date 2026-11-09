package app.companion.core.speech

import app.companion.core.model.Language
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Состояние распознавания речи (7.3–7.5, 8.2). */
enum class SpeechStatus {
    /** Распознавание идёт. */
    ACTIVE,

    /** Распознавание приостановлено: идёт речь Voice_Output (8.2) или пауза сессии. */
    PAUSED,

    /** Офлайн-распознавание Выбранного_языка не установлено на устройстве (7.4). */
    UNAVAILABLE_LANGUAGE,

    /** Три сбоя подряд, распознавание выключено до конца сессии (7.5). */
    TEMPORARILY_UNAVAILABLE,

    /** Микрофон занят другим приложением или звонком (5.8). */
    MIC_BUSY,
}

/**
 * Офлайн-распознавание речи. Реализация на Android `SpeechRecognizer` живёт в `:speech` (задача 22.1).
 * Фрагменты расшифровки не сохраняются: потребитель сразу извлекает из них Признаки и отбрасывает текст.
 */
interface SpeechEngine {
    /** Непустые фрагменты расшифровки (7.2). */
    val fragments: Flow<String>

    /** Уровень громкости микрофона в дБ для LoudnessAnalyzer. */
    val rms: Flow<Float>

    /** Текущее состояние и доступность распознавания. */
    val status: StateFlow<SpeechStatus>

    /** Запускает распознавание на [language]. */
    fun start(language: Language)

    /** Приостанавливает распознавание, например на время речи Voice_Output (8.2). */
    fun pause()

    /** Останавливает распознавание и освобождает микрофон. */
    fun stop()
}
