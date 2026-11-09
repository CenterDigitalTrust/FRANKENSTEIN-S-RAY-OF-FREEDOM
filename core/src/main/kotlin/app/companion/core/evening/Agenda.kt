package app.companion.core.evening

import app.companion.core.model.Level
import app.companion.core.model.ScenarioId
import app.companion.core.time.Timestamp

/**
 * Элемент Повестки_вечера: сработавший днём Сценарий, его Уровень, текстовые метки Признаков и время.
 * Расшифровок речи, кадров и других сырых данных здесь нет (6.12, 14.5).
 */
data class AgendaItem(
    val scenarioId: ScenarioId,
    val scenarioName: String,
    val level: Level,
    val signLabels: List<String>,
    val at: Timestamp,
    val success: Boolean,
)
