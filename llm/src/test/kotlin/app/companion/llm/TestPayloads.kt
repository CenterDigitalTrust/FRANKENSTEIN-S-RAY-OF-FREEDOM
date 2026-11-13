package app.companion.llm

import app.companion.core.llm.AgendaItemPayload
import app.companion.core.llm.CommunicationRules
import app.companion.core.llm.LlmPayload
import app.companion.core.llm.LlmTask
import app.companion.core.model.AddressForm
import app.companion.core.model.Level

/** Фиктивный ключ для тестов; настоящих ключей в проекте нет. */
const val TEST_KEY = "sk-test-0000"

private val rules = CommunicationRules(
    maxSentences = 2,
    actions = listOf("pause", "call"),
    supports = listOf("curator"),
    requireAssumption = true,
)

val daytimePayload = LlmPayload(
    task = LlmTask.DAYTIME_PROMPT,
    scenarioId = "S03",
    scenarioName = "Old company",
    level = Level.YELLOW,
    signLabels = listOf("group of people"),
    timeOfDay = "14:05",
    language = "en",
    addressForm = AddressForm.INFORMAL,
    rules = rules,
)

val eveningPayload = LlmPayload(
    task = LlmTask.EVENING_TURN,
    language = "uk",
    addressForm = AddressForm.FORMAL,
    rules = rules,
    userText = "I walked away",
    historySummary = "Two calm days",
    agenda = listOf(AgendaItemPayload("S03", "Old company", Level.YELLOW, listOf("group of people"), "14:05")),
    eveningStage = 2,
)

val situationPayload = LlmPayload(
    task = LlmTask.SITUATION_ANALYSIS,
    language = "ru",
    addressForm = AddressForm.INFORMAL,
    rules = rules.copy(maxSentences = 3),
    userText = "A friend invited me to a bar",
)

val planPayload = eveningPayload.copy(task = LlmTask.PLAN_TOMORROW, eveningStage = 5)
