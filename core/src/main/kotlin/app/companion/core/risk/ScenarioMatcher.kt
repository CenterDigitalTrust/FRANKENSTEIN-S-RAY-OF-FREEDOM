package app.companion.core.risk

import app.companion.core.model.Level
import app.companion.core.model.Scenario
import app.companion.core.model.SignId
import app.companion.core.scenario.ScenarioLibrary

/** Выбранный Сценарий, его Уровень и Признаки из набора, которые с ним совпали. */
data class Match(val scenario: Scenario, val level: Level, val matchedSigns: Set<SignId>)

/** Выбор Сценария по набору Признаков (10.1, 10.8, 10.9, 10.11). */
class ScenarioMatcher(private val library: ScenarioLibrary) {
    /**
     * Сценарий совпал, если хотя бы один его Признак есть в наборе.
     * Уровень = elevation.level, если есть повышающий Признак, иначе baseLevel.
     * Выбор: максимальный Уровень, при равенстве — лексикографически наименьший id.
     * Без совпадений — `null`. Результат зависит только от множества Признаков, не от их порядка.
     */
    fun select(signs: Set<SignId>): Match? {
        if (signs.isEmpty()) return null
        return library.scenarios
            .mapNotNull { match(it, signs) }
            .minWithOrNull(compareByDescending<Match> { it.level.rank }.thenBy { it.scenario.id.value })
    }

    private fun match(scenario: Scenario, signs: Set<SignId>): Match? {
        val matched = scenario.signs.mapTo(LinkedHashSet()) { it.id }.filterTo(LinkedHashSet()) { it in signs }
        if (matched.isEmpty()) return null
        val elevation = scenario.elevation
        val level = if (elevation != null && elevation.elevatingSigns.any { it in signs }) elevation.level else scenario.baseLevel
        return Match(scenario, level, matched)
    }
}
