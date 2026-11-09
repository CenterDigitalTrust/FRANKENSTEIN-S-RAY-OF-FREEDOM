package app.companion.core.record

import app.companion.core.time.Timestamp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Событие открытой Записи_сессии. Пишется в журнал для восстановления после сбоя (14.10)
 * и применяется к записи в памяти. Набор полей ограничен полями записи (14.5).
 */
@Serializable
sealed interface RecordEvent {
    val at: Timestamp

    @Serializable @SerialName("pause_started")
    data class PauseStarted(override val at: Timestamp) : RecordEvent

    @Serializable @SerialName("pause_ended")
    data class PauseEnded(override val at: Timestamp, val exit: PauseExit) : RecordEvent

    @Serializable @SerialName("trigger")
    data class Trigger(val entry: TriggerEntry) : RecordEvent { override val at: Timestamp get() = entry.at }

    /**
     * Пользователь отклонил произнесённую Подсказку командой «Всё в порядке» (10.10): срабатывание
     * [scenarioId] со временем [triggerAt] отмечается как «отклонено Пользователем».
     */
    @Serializable @SerialName("trigger_dismissed")
    data class TriggerDismissed(override val at: Timestamp, val scenarioId: String, val triggerAt: Timestamp) : RecordEvent

    @Serializable @SerialName("agenda")
    data class Agenda(val entry: AgendaEntry) : RecordEvent { override val at: Timestamp get() = entry.at }

    @Serializable @SerialName("replacement")
    data class Replacement(val event: ReplacementEvent) : RecordEvent { override val at: Timestamp get() = event.at }

    @Serializable @SerialName("escalation")
    data class Escalation(val event: EscalationEvent) : RecordEvent { override val at: Timestamp get() = event.at }

    @Serializable @SerialName("positive")
    data class Positive(override val at: Timestamp) : RecordEvent

    @Serializable @SerialName("remark")
    data class Remark(override val at: Timestamp) : RecordEvent

    @Serializable @SerialName("turn")
    data class Turn(val turn: DialogueTurn) : RecordEvent { override val at: Timestamp get() = turn.at }

    @Serializable @SerialName("situation")
    data class Situation(val entry: SituationEntry) : RecordEvent { override val at: Timestamp get() = entry.at }

    @Serializable @SerialName("rating")
    data class Rating(override val at: Timestamp, val rating: DayRating) : RecordEvent

    @Serializable @SerialName("plan")
    data class Plan(override val at: Timestamp, val plan: TomorrowPlanRecord) : RecordEvent

    @Serializable @SerialName("summary")
    data class Summary(override val at: Timestamp, val summary: DaySummaryRecord) : RecordEvent

    @Serializable @SerialName("recommendation_marked")
    data class RecommendationMarked(override val at: Timestamp, val recommendationId: String, val mark: RecommendationMark) : RecordEvent
}

@Serializable
enum class RecommendationMark { NOT_SUITABLE, DONE }
