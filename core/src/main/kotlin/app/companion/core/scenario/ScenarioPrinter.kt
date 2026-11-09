package app.companion.core.scenario

import app.companion.core.model.Language
import app.companion.core.model.PromptVariants
import app.companion.core.model.Scenario
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Печатает Сценарии обратно в файлы библиотеки (9.11). Имя файла `{id}.json`, вывод — pretty JSON.
 * Порядок ключей фиксирован порядком полей [ScenarioDto]; необязательные поля со значением null не выводятся.
 * Разбор вывода через [ScenarioParser] даёт эквивалентный набор (9.12).
 */
class ScenarioPrinter {
    fun print(scenarios: List<Scenario>): List<ScenarioFile> =
        scenarios.map { ScenarioFile("${it.id.value}.json", JSON.encodeToString(it.toDto()) + "\n") }

    private fun Scenario.toDto() = ScenarioDto(
        id = id.value,
        name = name.tags(),
        signs = signs.map { SignDto(it.id.value, it.label.tags()) },
        baseLevel = baseLevel.name,
        elevation = elevation?.let { e -> ElevationDto(e.level.name, e.elevatingSigns.map { it.value }) },
        staticPrompt = staticPrompt.prompts(),
        staticPromptWithoutHelpline = staticPromptWithoutHelpline?.prompts(),
        safeAction = safeAction.tags(),
        safeInaction = safeInaction.tags(),
        escalation = escalation,
        eveningQuestions = eveningQuestions.tags(),
        sources = sources,
        riskFactors = riskFactors.map { it.name },
        reviewStatus = reviewStatus.name,
    )

    private fun <V> Map<Language, V>.tags(): Map<String, V> = entries.associate { it.key.tag to it.value }

    private fun Map<Language, PromptVariants>.prompts(): Map<String, PromptVariantsDto> =
        entries.associate { it.key.tag to PromptVariantsDto(it.value.informal, it.value.formal) }

    private companion object {
        @OptIn(ExperimentalSerializationApi::class)
        val JSON = Json {
            prettyPrint = true
            prettyPrintIndent = "  "
            explicitNulls = false
            encodeDefaults = true
        }
    }
}
