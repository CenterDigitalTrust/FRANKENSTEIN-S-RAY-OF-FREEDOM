package app.companion.llm

import app.companion.core.escalation.ContactRole
import app.companion.core.llm.DaytimeReply
import app.companion.core.llm.EveningTurnReply
import app.companion.core.llm.LlmTask
import app.companion.core.llm.PlanReply
import app.companion.core.llm.SituationReply
import app.companion.core.llm.TurnKind
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Формат ответа задачи: имя и строгая JSON-схема для `response_format` и сериализатор DTO `:core` (16.1). */
class ReplyFormat<T>(
    val task: LlmTask,
    val name: String,
    val schema: JsonObject,
    val serializer: KSerializer<T>,
)

/**
 * Строгие JSON-схемы четырёх ответов. Поля и типы совпадают с DTO из `:core` (`LlmResults.kt`):
 * все свойства обязательны, лишние запрещены (`additionalProperties: false`), nullable — через `["T","null"]`.
 */
object JsonSchemas {

    val DAYTIME: ReplyFormat<DaytimeReply> = ReplyFormat(
        LlmTask.DAYTIME_PROMPT, "daytime_reply",
        obj("text" to str()),
        DaytimeReply.serializer(),
    )

    val EVENING_TURN: ReplyFormat<EveningTurnReply> = ReplyFormat(
        LlmTask.EVENING_TURN, "evening_turn_reply",
        obj(
            "kind" to enumOf(TurnKind.entries.map { it.name }),
            "text" to str(),
            "isLegalQuestion" to bool(),
            "dangerSignal" to bool(),
            "aboutScenario" to bool(),
        ),
        EveningTurnReply.serializer(),
    )

    val SITUATION: ReplyFormat<SituationReply> = ReplyFormat(
        LlmTask.SITUATION_ANALYSIS, "situation_reply",
        obj("advice" to str(), "dangerSignal" to bool(), "isLegalQuestion" to bool()),
        SituationReply.serializer(),
    )

    /** `callRole` ограничен ролями Плана_на_завтра: Куратор или Доверенное_лицо. */
    val PLAN: ReplyFormat<PlanReply> = ReplyFormat(
        LlmTask.PLAN_TOMORROW, "plan_reply",
        obj(
            "recommendations" to array(obj("text" to str(), "scenarioId" to nullableStr())),
            "callRole" to enumOf(listOf(ContactRole.CURATOR.name, ContactRole.TRUSTED_PERSON.name)),
            "avoid" to array(str()),
        ),
        PlanReply.serializer(),
    )

    fun forTask(task: LlmTask): ReplyFormat<*> = when (task) {
        LlmTask.DAYTIME_PROMPT -> DAYTIME
        LlmTask.EVENING_TURN -> EVENING_TURN
        LlmTask.SITUATION_ANALYSIS -> SITUATION
        LlmTask.PLAN_TOMORROW -> PLAN
    }

    private fun obj(vararg props: Pair<String, JsonObject>): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(props.toMap()))
        put("required", JsonArray(props.map { JsonPrimitive(it.first) }))
        put("additionalProperties", false)
    }

    private fun str(): JsonObject = buildJsonObject { put("type", "string") }

    private fun nullableStr(): JsonObject = buildJsonObject {
        put("type", JsonArray(listOf(JsonPrimitive("string"), JsonPrimitive("null"))))
    }

    private fun bool(): JsonObject = buildJsonObject { put("type", "boolean") }

    private fun enumOf(values: List<String>): JsonObject = buildJsonObject {
        put("type", "string")
        put("enum", JsonArray(values.map { JsonPrimitive(it) }))
    }

    private fun array(items: JsonObject): JsonObject = buildJsonObject {
        put("type", "array")
        put("items", items)
    }
}
