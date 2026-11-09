package app.companion.core.scenario

import app.companion.core.model.Scenario
import app.companion.core.model.ScenarioId

interface ScenarioLibrary {
    /** Отсортированы по id. */
    val scenarios: List<Scenario>
    val loadErrors: List<ScenarioError>
    val usedBuiltIn: Boolean
    fun byId(id: ScenarioId): Scenario?
}

/** Библиотека в памяти. Сценарии с повторяющимся id отбрасываются: остаётся первый из переданных. */
class InMemoryScenarioLibrary(
    scenarios: List<Scenario>,
    override val loadErrors: List<ScenarioError> = emptyList(),
    override val usedBuiltIn: Boolean = false,
) : ScenarioLibrary {
    private val index: Map<ScenarioId, Scenario> = scenarios.distinctBy { it.id }.associateBy { it.id }
    override val scenarios: List<Scenario> = index.values.sortedBy { it.id.value }
    override fun byId(id: ScenarioId): Scenario? = index[id]

    companion object {
        fun from(result: ParseResult, usedBuiltIn: Boolean = false): InMemoryScenarioLibrary =
            InMemoryScenarioLibrary(result.scenarios, result.errors, usedBuiltIn)
    }
}
