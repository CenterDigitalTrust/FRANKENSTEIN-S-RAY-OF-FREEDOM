package app.companion.core.reminder

import app.companion.core.reminder.ReminderEffect.CancelAlarm
import app.companion.core.reminder.ReminderEffect.CancelNotification
import app.companion.core.reminder.ReminderEffect.Log
import app.companion.core.reminder.ReminderEffect.ScheduleAlarm
import app.companion.core.reminder.ReminderEffect.ScheduleDeadline
import app.companion.core.reminder.ReminderEffect.ShowNotification
import app.companion.core.time.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Чистый автомат Вечернего_напоминания (12.1, 12.19–12.22; конфликт 6 в design.md). */
object ReminderPolicy {
    /** Не более 2 отложений за сутки; третье напоминание без кнопки «Отложить» (12.20). */
    const val MAX_SNOOZES = 2

    /** Длина одного отложения (12.19). */
    val SNOOZE: Duration = Duration.ofMinutes(60)

    /** Время_вечернего_диалога по умолчанию. */
    val DEFAULT_TIME: LocalTime = LocalTime.of(21, 0)

    /** Срок «не начат до 23:59» (12.21). */
    val DEADLINE_TIME: LocalTime = LocalTime.of(23, 59)

    /**
     * Время первого показа суток [day]: [day] + [time] в зоне [zone] по правилам ZonedDateTime.of.
     * Несуществующее местное время (переход на летнее) сдвигается вперёд на длину разрыва,
     * неоднозначное (переход на зимнее) берёт более ранний сдвиг, то есть первое из двух вхождений.
     */
    fun firstFireAt(day: LocalDate, time: LocalTime, zone: ZoneId): Instant =
        ZonedDateTime.of(day, time, zone).toInstant()

    /**
     * Какие сутки планировать сейчас: сегодня, если первый показ сегодня ещё впереди (или ровно сейчас),
     * а в журнале сегодняшних суток нет ни показа, ни итога; иначе завтра.
     */
    fun dayToPlan(now: Instant, time: LocalTime, zone: ZoneId, log: ReminderLog?): LocalDate {
        val today = now.atZone(zone).toLocalDate()
        val todayTouched = log != null && log.day == today && (log.outcome != null || log.shows.isNotEmpty())
        return if (!todayTouched && !firstFireAt(today, time, zone).isBefore(now)) today else today.plusDays(1)
    }

    /** Начальное состояние суток [day] и эффекты планирования первого показа. */
    fun plan(day: LocalDate, time: LocalTime, zone: ZoneId): Pair<ReminderState, List<ReminderEffect>> {
        val state = ReminderState.Scheduled(day, firstFireAt(day, time, zone))
        return state to listOf(
            ScheduleAlarm(ReminderKey(day, 1), state.firstAt),
            ScheduleDeadline(day, deadline(state, zone)!!),
        )
    }

    /**
     * Срок итога «не начат» (12.21): 23:59 суток D в [zone]. Если ожидаемый или последний показ суток D
     * приходится на 23:59 или позже (переход через полночь), срок равен времени этого показа + [SNOOZE].
     * Для конечных состояний — null.
     */
    fun deadline(state: ReminderState, zone: ZoneId): Instant? {
        val endOfDay = ZonedDateTime.of(state.day, DEADLINE_TIME, zone).toInstant()
        val showAt = when (state) {
            is ReminderState.Scheduled -> state.firstAt
            is ReminderState.Shown -> state.shownAt
            is ReminderState.Snoozed -> state.nextAt
            is ReminderState.Started, is ReminderState.Missed -> return null
        }
        return if (showAt.isBefore(endOfDay)) endOfDay else showAt.plus(SNOOZE)
    }

    /**
     * Чистый переход. Неподходящее событие оставляет состояние и даёт пустой список эффектов:
     * Fire с неожидаемым ключом (дубли, устаревшие будильники), Snooze без кнопки «Отложить»,
     * DeadlineReached раньше [deadline], любые события в Started и Missed.
     * Каждый переход в Shown, Snoozed, Started, Missed выдаёт ровно один эффект Log.
     */
    fun reduce(
        state: ReminderState,
        event: ReminderEvent,
        now: Instant,
        zone: ZoneId,
    ): Pair<ReminderState, List<ReminderEffect>> {
        val unchanged = state to emptyList<ReminderEffect>()
        val day = state.day
        val ts = Timestamp.of(now, zone)
        return when (state) {
            is ReminderState.Started, is ReminderState.Missed -> unchanged

            is ReminderState.Scheduled -> when (event) {
                is ReminderEvent.Fire -> if (event.key == ReminderKey(day, 1)) show(day, 1, now, zone) else unchanged
                ReminderEvent.Start, ReminderEvent.DialogueStarted ->
                    started(day, now, ts, listOf(CancelAlarm(ReminderKey(day, 1))))
                ReminderEvent.DeadlineReached -> missedByDeadline(state, now, ts, zone, listOf(CancelAlarm(ReminderKey(day, 1))))
                ReminderEvent.Snooze, ReminderEvent.Dismiss -> unchanged
            }

            is ReminderState.Shown -> {
                val key = ReminderKey(day, state.ordinal)
                when (event) {
                    ReminderEvent.Snooze -> if (!state.snoozeOffered) unchanged else {
                        val next = ReminderState.Snoozed(day, state.ordinal, now.plus(SNOOZE))
                        next to listOf(
                            CancelNotification(key),
                            ScheduleAlarm(ReminderKey(day, state.ordinal + 1), next.nextAt),
                            ScheduleDeadline(day, deadline(next, zone)!!),
                            Log(ReminderLogEntry.Snoozed(ts)),
                        )
                    }
                    ReminderEvent.Start, ReminderEvent.DialogueStarted -> started(day, now, ts, listOf(CancelNotification(key)))
                    ReminderEvent.Dismiss -> {
                        val reason = if (state.snoozeOffered) MissReason.DISMISSED_WITHOUT_SNOOZE else MissReason.DISMISSED_FINAL
                        missed(day, now, ts, reason, emptyList())
                    }
                    ReminderEvent.DeadlineReached -> missedByDeadline(state, now, ts, zone, listOf(CancelNotification(key)))
                    is ReminderEvent.Fire -> unchanged
                }
            }

            is ReminderState.Snoozed -> {
                val nextKey = ReminderKey(day, state.snoozesUsed + 1)
                when (event) {
                    is ReminderEvent.Fire -> if (event.key == nextKey) show(day, nextKey.ordinal, now, zone) else unchanged
                    ReminderEvent.Start, ReminderEvent.DialogueStarted -> started(day, now, ts, listOf(CancelAlarm(nextKey)))
                    // Срок продлён до показа + SNOOZE; срабатывает только если отложенный показ потерян.
                    ReminderEvent.DeadlineReached -> missedByDeadline(state, now, ts, zone, listOf(CancelAlarm(nextKey)))
                    ReminderEvent.Snooze, ReminderEvent.Dismiss -> unchanged
                }
            }
        }
    }

    private fun show(day: LocalDate, ordinal: Int, now: Instant, zone: ZoneId): Pair<ReminderState, List<ReminderEffect>> {
        val key = ReminderKey(day, ordinal)
        val snoozeAllowed = ordinal <= MAX_SNOOZES
        val next = ReminderState.Shown(day, ordinal, now, snoozeAllowed)
        return next to listOf(
            ShowNotification(key, snoozeAllowed),
            CancelAlarm(key),
            ScheduleDeadline(day, deadline(next, zone)!!),
            Log(ReminderLogEntry.Shown(ReminderShow(ordinal, Timestamp.of(now, zone), snoozeAllowed))),
        )
    }

    private fun started(day: LocalDate, now: Instant, ts: Timestamp, cancels: List<ReminderEffect>) =
        ReminderState.Started(day, now) to
            cancels + Log(ReminderLogEntry.Outcome(ReminderOutcome.STARTED, ts, null))

    private fun missed(day: LocalDate, now: Instant, ts: Timestamp, reason: MissReason, cancels: List<ReminderEffect>) =
        ReminderState.Missed(day, now, reason) to
            cancels + Log(ReminderLogEntry.Outcome(ReminderOutcome.MISSED, ts, reason))

    private fun missedByDeadline(
        state: ReminderState,
        now: Instant,
        ts: Timestamp,
        zone: ZoneId,
        cancels: List<ReminderEffect>,
    ): Pair<ReminderState, List<ReminderEffect>> {
        val due = deadline(state, zone) ?: return state to emptyList()
        if (now.isBefore(due)) return state to emptyList()
        return missed(state.day, now, ts, MissReason.NOT_STARTED_BY_DEADLINE, cancels)
    }
}
