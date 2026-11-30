package app.companion.reminder

import app.companion.core.reminder.ReminderEffect
import app.companion.core.reminder.ReminderEffects

/**
 * Исполнитель эффектов `ReminderController` на устройстве: будильники через [alarms]
 * ([EveningReminderScheduler]), уведомление через [notifications] ([ReminderNotifier]).
 * Эффекты `Log` записывает сам `ReminderController` в Журнал_напоминаний, здесь они пропускаются.
 * Эффекты выполняются в порядке, который задал `ReminderPolicy` (сначала отмена, потом новый будильник).
 */
class AndroidReminderEffects(
    private val alarms: ReminderAlarmPort,
    private val notifications: ReminderNotificationPort,
) : ReminderEffects {

    override suspend fun execute(effects: List<ReminderEffect>) {
        for (effect in effects) {
            when (effect) {
                is ReminderEffect.ScheduleAlarm -> alarms.schedule(ReminderAlarms.request(effect, alarms.canScheduleExactAlarms()))
                is ReminderEffect.CancelAlarm -> alarms.cancelFire()
                is ReminderEffect.ScheduleDeadline -> alarms.schedule(ReminderAlarms.request(effect))
                is ReminderEffect.ShowNotification -> notifications.show(effect.key, effect.snoozeAllowed)
                is ReminderEffect.CancelNotification -> notifications.cancel()
                is ReminderEffect.Log -> Unit
            }
        }
    }

    /** Отменяет будильники показа и срока и убирает уведомление: «Удалить все данные» или напоминания выключены. */
    fun cancelAll() {
        alarms.cancelFire()
        alarms.cancelDeadline()
        notifications.cancel()
    }
}
