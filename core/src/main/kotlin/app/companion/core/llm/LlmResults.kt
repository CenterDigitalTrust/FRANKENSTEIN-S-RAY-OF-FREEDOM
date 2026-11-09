package app.companion.core.llm

import app.companion.core.escalation.ContactRole
import kotlinx.serialization.Serializable

/** Итог запроса: ответ модели или требование перейти в Базовый_режим (16.4, 16.6). */
sealed interface LlmResult<out T> {
    data class Ok<T>(val value: T) : LlmResult<T>
    data class BaseModeRequired(val reason: BaseModeReason) : LlmResult<Nothing>
}

/** Причина Базового_режима. */
enum class BaseModeReason { NO_KEY, NO_CONSENT, NO_NETWORK, KEY_INVALID, TIMEOUT, HTTP_ERROR, NETWORK_ERROR, BAD_FORMAT }

/** Режим клиента для статуса в настройках (16.4). */
sealed interface LlmMode {
    data object Online : LlmMode
    data class BaseMode(val reason: BaseModeReason) : LlmMode
}

@Serializable
data class DaytimeReply(val text: String)

@Serializable
enum class TurnKind { QUESTION, POSITIVE, REMARK, ANSWER }

@Serializable
data class EveningTurnReply(
    val kind: TurnKind,
    val text: String,
    val isLegalQuestion: Boolean,
    val dangerSignal: Boolean,
    val aboutScenario: Boolean,
)

@Serializable
data class SituationReply(val advice: String, val dangerSignal: Boolean, val isLegalQuestion: Boolean)

@Serializable
data class PlannedRecommendation(val text: String, val scenarioId: String?)

@Serializable
data class PlanReply(
    val recommendations: List<PlannedRecommendation>,
    val callRole: ContactRole,
    val avoid: List<String>,
)
