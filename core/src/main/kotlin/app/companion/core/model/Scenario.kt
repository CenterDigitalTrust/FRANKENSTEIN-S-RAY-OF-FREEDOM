package app.companion.core.model

/** Сценарий библиотеки (9.1). Ограничения на поля проверяет ScenarioValidator. */
data class Scenario(
    val id: ScenarioId,
    val name: Localized,
    val signs: List<Sign>,                       // 1..50
    val baseLevel: Level,
    val elevation: Elevation?,                   // повышенный Уровень + повышающие Признаки
    val staticPrompt: Map<Language, PromptVariants>,
    val safeAction: Localized,
    val safeInaction: Localized,
    val escalation: Boolean,
    val eveningQuestions: Map<Language, List<String>>,  // 1..5
    val sources: List<String>,                   // id из config/sources.json, непустой
    val riskFactors: List<RiskFactor>,           // необязательный, может быть пустым
    val reviewStatus: ReviewStatus = ReviewStatus.DRAFT,
    /** Вариант без номера линии помощи (18.13), без подстановок. Необязательный. */
    val staticPromptWithoutHelpline: Map<Language, PromptVariants>? = null,
)

data class Elevation(val level: Level, val elevatingSigns: List<SignId>)

enum class ReviewStatus { DRAFT, REVIEWED }

enum class RiskFactor {
    ANTISOCIAL_HISTORY,
    ANTISOCIAL_PERSONALITY,
    ANTISOCIAL_ATTITUDES,
    ANTISOCIAL_PEERS,
    FAMILY,
    EDUCATION_WORK,
    LEISURE,
    SUBSTANCE_USE,
}
