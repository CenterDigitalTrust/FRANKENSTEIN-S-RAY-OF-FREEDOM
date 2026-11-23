package app.companion.core.record

import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.CuratorNotifyStatus
import app.companion.core.filter.TextType
import app.companion.core.model.Level
import app.companion.core.risk.SuppressionReason
import app.companion.core.risk.TextSource
import app.companion.core.speech.DeliveryMode
import app.companion.core.time.Timestamp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Запись_сессии содержит только поля из 14.2 и 14.3. Здесь нет и не должно быть аудио, видео, фото,
 * дневных расшифровок речи, речи Посторонних, местоположения, API_ключа и полных текстов запросов к OpenAI (14.5).
 */

/** Идентификатор Записи_сессии (UUID). */
@Serializable
@JvmInline
value class RecordId(val value: String) {
    override fun toString(): String = value
}

enum class RecordKind { ACTIVE_SESSION, EVENING }

/** Причина закрытия записи; SYSTEM_KILLED и CRASH_RECOVERED соответствуют отметке «прервано системой» (5.5). */
@Serializable
enum class CloseReason {
    USER_STOP, INDICATOR_GONE, SYSTEM_KILLED, CONSENT_REVOKED, PERMISSIONS_REVOKED,
    CRASH_RECOVERED, DIALOGUE_COMPLETED, DIALOGUE_FINISHED_EARLY,
}

@Serializable
sealed interface SessionRecord {
    val id: RecordId
    val startedAt: Timestamp
    val endedAt: Timestamp?
    val closeReason: CloseReason?
    val replacements: List<ReplacementEvent>
    val escalations: List<EscalationEvent>
    val positiveCount: Int
}

/** Запись Активной_сессии (14.2). */
@Serializable
@SerialName("active")
data class ActiveSessionRecord(
    override val id: RecordId,
    override val startedAt: Timestamp,
    override val endedAt: Timestamp?,
    override val closeReason: CloseReason?,
    val pauses: List<PausePeriod>,
    val triggers: List<TriggerEntry>,
    val agenda: List<AgendaEntry>,
    override val replacements: List<ReplacementEvent>,
    override val escalations: List<EscalationEvent>,
    override val positiveCount: Int,
) : SessionRecord

/** Период Паузы (2.7): начало, конец и причина выхода. */
@Serializable
data class PausePeriod(val start: Timestamp, val end: Timestamp?, val exit: PauseExit?)

@Serializable
enum class PauseExit { RESUME_PRESSED, TIMER_EXPIRED, STOPPED }

/**
 * Срабатывание Сценария (10.7). Текст Подсказки хранится только для SPOKEN.
 * [delivery] для SPOKEN: речью или Тихим_уведомлением_подсказки (10.16); в записях, сохранённых
 * до появления поля, его нет, и при чтении оно равно `null` (14.6).
 */
@Serializable
data class TriggerEntry(
    val at: Timestamp,
    val scenarioId: String,
    val level: Level,
    val signLabels: List<String>,
    val outcome: TriggerOutcome,
    val promptText: String?,
    val source: TextSource?,
    val suppression: SuppressionReason?,
    val dismissedByUser: Boolean = false,
    val delivery: DeliveryMode? = null,
)

@Serializable
enum class TriggerOutcome { SPOKEN, SUPPRESSED, NOT_SPOKEN, REJECTED_FORMAT }

/** Элемент Повестки_вечера (12.13). */
@Serializable
data class AgendaEntry(val scenarioId: String, val level: Level, val at: Timestamp, val success: Boolean)

/** Событие замены текста (11, 17): тип текста и категория нарушения. */
@Serializable
data class ReplacementEvent(val at: Timestamp, val textType: TextType, val category: String)

/** Событие эскалации (18.10). Только роли контактов, без номеров телефонов. */
@Serializable
data class EscalationEvent(
    val at: Timestamp,
    val level: Level,
    val scenarioId: String,
    val shownButtons: List<ContactRole>,
    val pressedRoles: List<ContactRole>,
    val curatorStatus: CuratorNotifyStatus,
)
