package app.companion.core.record

import app.companion.core.escalation.ContactRole
import app.companion.core.signing.SignedSummary
import app.companion.core.time.Timestamp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Запись вечернего диалога (14.3). */
@Serializable
@SerialName("evening")
data class EveningRecord(
    override val id: RecordId,
    override val startedAt: Timestamp,
    override val endedAt: Timestamp?,
    override val closeReason: CloseReason?,
    val rating: DayRating,
    val turns: List<DialogueTurn>,
    val situations: List<SituationEntry>,
    override val positiveCount: Int,
    val remarkCount: Int,
    override val replacements: List<ReplacementEvent>,
    override val escalations: List<EscalationEvent>,
    val plan: TomorrowPlanRecord?,
    val summary: DaySummaryRecord?,
) : SessionRecord

/** Оценка дня: целое 1..5 или «не указана». Значение вне диапазона отлавливает [RecordInvariants]. */
@Serializable
sealed interface DayRating {
    @Serializable
    @SerialName("value")
    data class Value(val v: Int) : DayRating

    @Serializable
    @SerialName("not_set")
    data object NotSet : DayRating
}

/** Реплика вечернего диалога; [skipped] отмечает пропущенный вопрос. */
@Serializable
data class DialogueTurn(
    val at: Timestamp,
    val speaker: Speaker,
    val type: TurnType,
    val text: String?,
    val skipped: Boolean,
    val source: TextSourceEvening,
)

@Serializable
enum class Speaker { AGENT, USER }

@Serializable
enum class TurnType { QUESTION, POSITIVE, REMARK, ANSWER, USER_REPLY, LAWYER_REDIRECT, WHY_EXPLANATION, SUPPORT }

@Serializable
enum class TextSourceEvening { LLM, BASE_MODE, USER }

@Serializable
data class SituationEntry(val at: Timestamp, val description: String, val advice: String, val source: TextSourceEvening)

@Serializable
data class TomorrowPlanRecord(
    val recommendations: List<RecommendationRecord>,
    val callRole: ContactRole,
    val avoid: List<String>,
    val source: TextSourceEvening,
)

/** Рекомендация с отметками «не подходит» и «выполнено» (13.6, 13.7). */
@Serializable
data class RecommendationRecord(val id: String, val text: String, val notSuitableAt: Timestamp?, val doneAt: Timestamp?)

/** Итог_дня: то, что подписывается (21). План внутри не содержит отметок. */
@Serializable
data class DaySummary(
    val rating: DayRating,
    val wentWell: List<String>,
    val difficult: List<String>,
    val plan: TomorrowPlanRecord?,
)

/** Итог_дня с подписью либо с отметкой «без подписи». */
@Serializable
data class DaySummaryRecord(val summary: DaySummary, val signature: SignedSummary?, val unsigned: Boolean)
