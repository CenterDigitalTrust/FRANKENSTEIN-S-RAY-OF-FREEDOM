package app.companion.core.scenario

import kotlinx.serialization.Serializable

/**
 * Файловое представление Сценария (scenarios/schema/scenario.schema.json).
 * Все поля необязательны на уровне разбора: отсутствие обязательного поля сообщает [ScenarioValidator]
 * как [ScenarioError.MissingField] с именем поля, а не как синтаксическую ошибку.
 * Ключи карт — теги языков ("uk", "ru", "en").
 */
@Serializable
data class ScenarioDto(
    val id: String? = null,
    val name: Map<String, String>? = null,
    val signs: List<SignDto>? = null,
    val baseLevel: String? = null,
    val elevation: ElevationDto? = null,
    val staticPrompt: Map<String, PromptVariantsDto>? = null,
    val staticPromptWithoutHelpline: Map<String, PromptVariantsDto>? = null,
    val safeAction: Map<String, String>? = null,
    val safeInaction: Map<String, String>? = null,
    val escalation: Boolean? = null,
    val eveningQuestions: Map<String, List<String>>? = null,
    val sources: List<String>? = null,
    val riskFactors: List<String>? = null,
    val reviewStatus: String? = null,
)

@Serializable
data class SignDto(val id: String? = null, val label: Map<String, String>? = null)

@Serializable
data class ElevationDto(val level: String? = null, val elevatingSigns: List<String>? = null)

@Serializable
data class PromptVariantsDto(val informal: String? = null, val formal: String? = null)
