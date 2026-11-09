package app.companion.core.record

import app.companion.core.time.Timestamp

/**
 * Сборка Записи_сессии из потока [RecordEvent]. Используется [SessionRecorder] при закрытии и хранилищами
 * при восстановлении после сбоя (14.10), поэтому обе ветки дают одинаковую запись из одних событий.
 * События, не относящиеся к виду записи, пропускаются.
 */
object RecordAssembler {

    /** Открытая запись (`endedAt == null`) из событий в порядке их добавления. */
    fun build(header: OpenRecordHeader, events: List<RecordEvent>): SessionRecord {
        val empty: SessionRecord = when (header.kind) {
            RecordKind.ACTIVE_SESSION -> ActiveSessionRecord(
                id = header.id, startedAt = header.startedAt, endedAt = null, closeReason = null,
                pauses = emptyList(), triggers = emptyList(), agenda = emptyList(),
                replacements = emptyList(), escalations = emptyList(), positiveCount = 0,
            )
            RecordKind.EVENING -> EveningRecord(
                id = header.id, startedAt = header.startedAt, endedAt = null, closeReason = null,
                rating = DayRating.NotSet, turns = emptyList(), situations = emptyList(),
                positiveCount = 0, remarkCount = 0, replacements = emptyList(), escalations = emptyList(),
                plan = null, summary = null,
            )
        }
        return events.fold(empty, ::apply)
    }

    /** Закрывает запись: время окончания, причина; незакрытая Пауза завершается в момент окончания. */
    fun close(record: SessionRecord, endedAt: Timestamp, reason: CloseReason): SessionRecord = when (record) {
        is ActiveSessionRecord -> record.copy(
            endedAt = endedAt,
            closeReason = reason,
            pauses = record.pauses.map { if (it.end == null) it.copy(end = endedAt, exit = PauseExit.STOPPED) else it },
        )
        is EveningRecord -> record.copy(endedAt = endedAt, closeReason = reason)
    }

    /**
     * Восстановление после сбоя (5.5, 14.10): время окончания = время последнего события
     * (или время начала, если событий нет), причина [CloseReason.CRASH_RECOVERED].
     */
    fun recover(header: OpenRecordHeader, events: List<RecordEvent>): SessionRecord {
        val last = events.maxByOrNull { it.at.epochSeconds }?.at
        val end = if (last == null || last.epochSeconds < header.startedAt.epochSeconds) header.startedAt else last
        return close(build(header, events), end, CloseReason.CRASH_RECOVERED)
    }

    fun apply(record: SessionRecord, event: RecordEvent): SessionRecord = when (record) {
        is ActiveSessionRecord -> applyActive(record, event)
        is EveningRecord -> applyEvening(record, event)
    }

    private fun applyActive(r: ActiveSessionRecord, e: RecordEvent): ActiveSessionRecord = when (e) {
        is RecordEvent.PauseStarted ->
            if (r.pauses.lastOrNull()?.let { it.end == null } == true) r // Пауза уже идёт
            else r.copy(pauses = r.pauses + PausePeriod(e.at, null, null))
        is RecordEvent.PauseEnded -> {
            val last = r.pauses.lastOrNull()
            if (last == null || last.end != null) r
            else r.copy(pauses = r.pauses.dropLast(1) + last.copy(end = e.at, exit = e.exit))
        }
        is RecordEvent.Trigger -> r.copy(triggers = r.triggers + e.entry)
        is RecordEvent.TriggerDismissed -> {
            val idx = r.triggers.indexOfLast {
                it.scenarioId == e.scenarioId && it.at == e.triggerAt && it.outcome == TriggerOutcome.SPOKEN
            }
            if (idx < 0) r
            else r.copy(triggers = r.triggers.toMutableList().also { it[idx] = it[idx].copy(dismissedByUser = true) })
        }
        is RecordEvent.Agenda -> r.copy(agenda = r.agenda + e.entry)
        is RecordEvent.Replacement -> r.copy(replacements = r.replacements + e.event)
        is RecordEvent.Escalation -> r.copy(escalations = r.escalations + e.event)
        is RecordEvent.Positive -> r.copy(positiveCount = r.positiveCount + 1)
        else -> r
    }

    private fun applyEvening(r: EveningRecord, e: RecordEvent): EveningRecord = when (e) {
        is RecordEvent.Turn -> r.copy(turns = r.turns + e.turn)
        is RecordEvent.Situation -> r.copy(situations = r.situations + e.entry)
        is RecordEvent.Rating -> r.copy(rating = e.rating)
        is RecordEvent.Plan -> r.copy(plan = e.plan)
        is RecordEvent.Summary -> r.copy(summary = e.summary)
        is RecordEvent.RecommendationMarked -> r.copy(plan = r.plan?.let { plan ->
            plan.copy(recommendations = plan.recommendations.map { rec ->
                if (rec.id != e.recommendationId) rec
                else when (e.mark) {
                    RecommendationMark.NOT_SUITABLE -> rec.copy(notSuitableAt = e.at)
                    RecommendationMark.DONE -> rec.copy(doneAt = e.at)
                }
            })
        })
        is RecordEvent.Replacement -> r.copy(replacements = r.replacements + e.event)
        is RecordEvent.Escalation -> r.copy(escalations = r.escalations + e.event)
        is RecordEvent.Positive -> r.copy(positiveCount = r.positiveCount + 1)
        is RecordEvent.Remark -> r.copy(remarkCount = r.remarkCount + 1)
        else -> r
    }
}
