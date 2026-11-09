package app.companion.core.scenario

import app.companion.core.lang.ForbiddenCategory
import app.companion.core.model.Language

/** Файл Сценария: имя (`S02-alcohol.json`) и содержимое. */
data class ScenarioFile(val fileName: String, val content: String)

/**
 * Ошибка разбора или проверки Сценария (9.5–9.9). Всегда содержит имя файла и, если удалось определить,
 * идентификатор Сценария. Поля указываются путём в JSON: `staticPrompt.uk.formal`, `signs[2].label`.
 */
sealed interface ScenarioError {
    val fileName: String
    val scenarioId: String?

    data class Syntax(override val fileName: String, override val scenarioId: String?, val message: String) : ScenarioError
    data class MissingField(override val fileName: String, override val scenarioId: String?, val field: String) : ScenarioError
    data class OutOfBounds(override val fileName: String, override val scenarioId: String?, val field: String, val detail: String) : ScenarioError
    data class MissingTranslation(override val fileName: String, override val scenarioId: String?, val field: String, val language: Language) : ScenarioError
    data class InvalidElevation(override val fileName: String, override val scenarioId: String?, val detail: String) : ScenarioError
    data class RedWithoutEscalation(override val fileName: String, override val scenarioId: String?) : ScenarioError
    data class ForbiddenInPrompt(
        override val fileName: String,
        override val scenarioId: String?,
        val language: Language,
        val category: ForbiddenCategory,
        val field: String,
    ) : ScenarioError
    data class UnknownSubstitution(
        override val fileName: String,
        override val scenarioId: String?,
        val language: Language,
        val placeholder: String,
        val field: String,
    ) : ScenarioError
    data class DuplicateId(override val fileName: String, override val scenarioId: String, val files: List<String>) : ScenarioError
}
