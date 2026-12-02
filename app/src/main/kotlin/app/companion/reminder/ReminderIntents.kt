package app.companion.reminder

import android.app.AlarmManager
import android.content.Intent
import app.companion.core.reminder.ReminderEffect
import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderPolicy
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Что должен сделать `ReminderReceiver` по пришедшему Intent. */
sealed interface ReminderCommand {
    /** Смена часового пояса, времени или разрешения на Точный_будильник: `replan()` (конфликт 6). */
    data object Replan : ReminderCommand

    /** Будильник показа (12.1). */
    data class Fire(val key: ReminderKey) : ReminderCommand

    /** Будильник срока итога «не начат» (12.21). */
    data class Deadline(val day: LocalDate) : ReminderCommand

    /** «Отложить на 1 час» (12.19). */
    data class Snooze(val key: ReminderKey) : ReminderCommand

    /** Уведомление смахнуто (`deleteIntent`, 12.21). */
    data class Dismiss(val key: ReminderKey) : ReminderCommand
}

/**
 * Действия и extras явных `PendingIntent` Вечернего_напоминания и разбор пришедших Intent. Без вызовов Android
 * (константы Android подставляются при компиляции), поэтому проверяется JVM-тестами.
 */
object ReminderIntents {
    const val ACTION_FIRE = "app.companion.reminder.action.FIRE"
    const val ACTION_DEADLINE = "app.companion.reminder.action.DEADLINE"
    const val ACTION_SNOOZE = "app.companion.reminder.action.SNOOZE"
    const val ACTION_DISMISSED = "app.companion.reminder.action.DISMISSED"

    /** «Начать» и нажатие на уведомление: `PendingIntent.getActivity` на `MainActivity` (12.1). */
    const val ACTION_START = "app.companion.reminder.action.START"

    /** Сутки D в формате ISO (`2026-05-01`). */
    const val EXTRA_DAY = "app.companion.reminder.extra.DAY"

    /** Номер показа 1..3. */
    const val EXTRA_ORDINAL = "app.companion.reminder.extra.ORDINAL"

    /** Системные сообщения, после которых план пересчитывается (конфликт 6). `RECEIVE_BOOT_COMPLETED` нет в 2.5. */
    val REPLAN_ACTIONS: Set<String> = setOf(
        Intent.ACTION_TIMEZONE_CHANGED,
        // Значение константы — "android.intent.action.TIME_SET".
        Intent.ACTION_TIME_CHANGED,
        AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
    )

    /** Коды запросов `PendingIntent`: по одному на тип будильника и на кнопку (design.md, `EveningReminderScheduler`). */
    const val REQUEST_FIRE = 1501
    const val REQUEST_DEADLINE = 1502
    const val REQUEST_START = 1511
    const val REQUEST_SNOOZE = 1512
    const val REQUEST_DISMISSED = 1513

    /** Идентификатор уведомления: одновременно показывается не больше одного Вечернего_напоминания. */
    const val NOTIFICATION_ID = 1520

    /** null — действие чужое или extras повреждены: ничего не делается. */
    fun parse(action: String?, day: String?, ordinal: Int): ReminderCommand? {
        if (action == null) return null
        if (action in REPLAN_ACTIONS) return ReminderCommand.Replan
        return when (action) {
            ACTION_FIRE -> key(day, ordinal)?.let { ReminderCommand.Fire(it) }
            ACTION_SNOOZE -> key(day, ordinal)?.let { ReminderCommand.Snooze(it) }
            ACTION_DISMISSED -> key(day, ordinal)?.let { ReminderCommand.Dismiss(it) }
            ACTION_DEADLINE -> day(day)?.let { ReminderCommand.Deadline(it) }
            else -> null
        }
    }

    /** Ключ показа из extras «Начать»; null — Intent не от Вечернего_напоминания. */
    fun startKey(action: String?, day: String?, ordinal: Int): ReminderKey? =
        if (action == ACTION_START) key(day, ordinal) else null

    fun key(day: String?, ordinal: Int): ReminderKey? {
        val date = day(day) ?: return null
        if (ordinal !in 1..ReminderPolicy.MAX_SNOOZES + 1) return null
        return ReminderKey(date, ordinal)
    }

    private fun day(value: String?): LocalDate? = value?.let {
        try {
            LocalDate.parse(it)
        } catch (e: DateTimeParseException) {
            null
        }
    }
}

/** Как поставить будильник показа (конфликт 6, 12.24). */
enum class AlarmMode {
    /** `setExactAndAllowWhileIdle(RTC_WAKEUP, …)`: в заданную минуту даже в Doze. */
    EXACT,

    /** `setAndAllowWhileIdle(RTC_WAKEUP, …)`: Android может сдвинуть срабатывание на несколько минут. */
    INEXACT,
}

/** Будильник для `AlarmManager`: тип, способ, время и extras. */
data class AlarmRequest(
    val action: String,
    val requestCode: Int,
    val mode: AlarmMode,
    val atMillis: Long,
    val day: LocalDate,
    /** 0 для будильника срока. */
    val ordinal: Int,
)

/** Выбор способа и параметров будильника. Без Android, проверяется JVM-тестами. */
object ReminderAlarms {
    /**
     * Точный будильник только при разрешении (`canScheduleExactAlarms()`), иначе неточный (12.24).
     * На API 30 [EveningReminderScheduler.canScheduleExactAlarms] всегда `true`: будильник всегда точный (12.26).
     */
    fun showMode(canScheduleExact: Boolean): AlarmMode = if (canScheduleExact) AlarmMode.EXACT else AlarmMode.INEXACT

    /**
     * Будильник показа ставится точным, если разрешено. Срок итога «не начат» (23:59) всегда неточный: сдвиг
     * на несколько минут ничего не меняет для Пользователя, а диалог, начатый до фиксации итога, засчитывается
     * для суток D (конфликт 6).
     */
    fun request(effect: ReminderEffect.ScheduleAlarm, canScheduleExact: Boolean): AlarmRequest = AlarmRequest(
        action = ReminderIntents.ACTION_FIRE,
        requestCode = ReminderIntents.REQUEST_FIRE,
        mode = showMode(canScheduleExact),
        atMillis = effect.at.toEpochMilli(),
        day = effect.key.day,
        ordinal = effect.key.ordinal,
    )

    fun request(effect: ReminderEffect.ScheduleDeadline): AlarmRequest = AlarmRequest(
        action = ReminderIntents.ACTION_DEADLINE,
        requestCode = ReminderIntents.REQUEST_DEADLINE,
        mode = AlarmMode.INEXACT,
        atMillis = effect.at.toEpochMilli(),
        day = effect.day,
        ordinal = 0,
    )
}

/** Кнопка Вечернего_напоминания. */
enum class ReminderAction { START, SNOOZE }

object ReminderNotices {
    /** «Начать» всегда; «Отложить на 1 час» только пока отложения остались (12.20). */
    fun actions(snoozeAllowed: Boolean): List<ReminderAction> =
        if (snoozeAllowed) listOf(ReminderAction.START, ReminderAction.SNOOZE) else listOf(ReminderAction.START)
}
