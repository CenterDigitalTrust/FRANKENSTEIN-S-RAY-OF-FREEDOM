package app.companion.core.reminder

import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.Serializable

/** Показ Вечернего_напоминания: сутки D исходного запланированного времени и номер показа 1..3. */
data class ReminderKey(val day: LocalDate, val ordinal: Int) {
    init {
        require(ordinal in 1..ReminderPolicy.MAX_SNOOZES + 1) { "ordinal must be 1..${ReminderPolicy.MAX_SNOOZES + 1}" }
    }
}

/** Состояние Вечернего_напоминания одних суток D (диаграмма состояний в design.md). */
sealed interface ReminderState {
    val day: LocalDate

    /** Первый показ запланирован на [firstAt]. */
    data class Scheduled(override val day: LocalDate, val firstAt: Instant) : ReminderState

    /** Показано напоминание номер [ordinal]; [snoozeOffered] — есть ли кнопка «Отложить на 1 час». */
    data class Shown(override val day: LocalDate, val ordinal: Int, val shownAt: Instant, val snoozeOffered: Boolean) : ReminderState

    /** Использовано [snoozesUsed] отложений (1..2); следующий показ номер snoozesUsed + 1 в [nextAt]. */
    data class Snoozed(override val day: LocalDate, val snoozesUsed: Int, val nextAt: Instant) : ReminderState

    /** Итог «начат» (конечное состояние). */
    data class Started(override val day: LocalDate, val at: Instant) : ReminderState

    /** Итог «пропущен» (конечное состояние). */
    data class Missed(override val day: LocalDate, val at: Instant, val reason: MissReason) : ReminderState
}

/** Причина итога «пропущен» (12.21). */
@Serializable
enum class MissReason { DISMISSED_WITHOUT_SNOOZE, DISMISSED_FINAL, NOT_STARTED_BY_DEADLINE }

sealed interface ReminderEvent {
    /** Срабатывание показа [key]: будильник Android или таймер Sensor_Service. */
    data class Fire(val key: ReminderKey) : ReminderEvent

    /** Кнопка «Отложить на 1 час» (12.19). */
    data object Snooze : ReminderEvent

    /** Кнопка «Начать» или нажатие на само напоминание (12.1). */
    data object Start : ReminderEvent

    /** Вечерний диалог начат любым путём, в том числе из приложения (12.22). */
    data object DialogueStarted : ReminderEvent

    /** Уведомление смахнуто. */
    data object Dismiss : ReminderEvent

    /** Наступил срок итога «не начат» ([ReminderPolicy.deadline]). */
    data object DeadlineReached : ReminderEvent
}

sealed interface ReminderEffect {
    data class ScheduleAlarm(val key: ReminderKey, val at: Instant) : ReminderEffect
    data class CancelAlarm(val key: ReminderKey) : ReminderEffect
    data class ShowNotification(val key: ReminderKey, val snoozeAllowed: Boolean) : ReminderEffect
    data class CancelNotification(val key: ReminderKey) : ReminderEffect
    data class ScheduleDeadline(val day: LocalDate, val at: Instant) : ReminderEffect
    data class Log(val entry: ReminderLogEntry) : ReminderEffect
}
