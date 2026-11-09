package app.companion.core.llm

import app.companion.core.model.AddressForm
import app.companion.core.model.Level
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Четыре задачи, для которых разрешён запрос к языковой модели (16.1). */
@Serializable
enum class LlmTask { DAYTIME_PROMPT, EVENING_TURN, SITUATION_ANALYSIS, PLAN_TOMORROW }

/**
 * Тело запроса к языковой модели. Только поля разрешённого перечня (16.5, 16.8): идентификатор и название
 * Сценария, Уровень, текстовые метки Признаков, время ЧЧ:ММ, Выбранный_язык, форма обращения, правила
 * общения (11.3), собственный текст Пользователя из текущего вечернего диалога и Сводка_истории.
 * Полей для кадров, аудио, дневных расшифровок, речи Посторонних, местоположения и идентификаторов
 * устройства нет. `task`, `agenda` и `eveningStage` — служебные поля протокола из того же перечня.
 */
@Serializable
data class LlmPayload(
    val task: LlmTask,
    val scenarioId: String? = null,
    val scenarioName: String? = null,
    val level: Level? = null,
    val signLabels: List<String> = emptyList(),
    val timeOfDay: String? = null,
    val language: String,
    val addressForm: AddressForm,
    val rules: CommunicationRules,
    val userText: String? = null,
    val historySummary: String? = null,
    val agenda: List<AgendaItemPayload> = emptyList(),
    val eveningStage: Int? = null,
) {
    companion object {
        /** Разрешённые ключи верхнего уровня JSON-тела. */
        val ALLOWED_KEYS: Set<String> = setOf(
            "task", "scenarioId", "scenarioName", "level", "signLabels", "timeOfDay", "language",
            "addressForm", "rules", "userText", "historySummary", "agenda", "eveningStage",
        )
        val AGENDA_ITEM_KEYS: Set<String> = setOf("scenarioId", "scenarioName", "level", "signLabels", "timeOfDay")
        val RULES_KEYS: Set<String> = setOf("maxSentences", "actions", "supports", "requireAssumption", "forbidAccusations")

        /** Предел длины Сводки_истории в запросе. */
        const val MAX_HISTORY_SUMMARY = 2000
    }
}

/** Элемент Повестки_вечера в запросе: поля из того же перечня, без признака успеха и сырых данных. */
@Serializable
data class AgendaItemPayload(
    val scenarioId: String,
    val scenarioName: String,
    val level: Level,
    val signLabels: List<String>,
    val timeOfDay: String,
)

/** Правила общения 11.3 и разрешённые Список_действий и Список_опор Выбранного_языка. */
@Serializable
data class CommunicationRules(
    val maxSentences: Int = 2,
    val actions: List<String>,
    val supports: List<String>,
    val requireAssumption: Boolean,
    val forbidAccusations: Boolean = true,
)

/** Сериализация тела запроса и разбор ответов: значения по умолчанию пишутся, null-поля опускаются. */
val LlmJson: Json = Json {
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = false
}
