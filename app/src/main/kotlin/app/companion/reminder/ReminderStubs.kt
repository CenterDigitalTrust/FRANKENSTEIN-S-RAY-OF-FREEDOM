package app.companion.reminder

import app.companion.core.reminder.ReminderKey
import app.companion.core.reminder.ReminderKeyAt
import app.companion.sensors.session.SessionReminders
import app.companion.ui.settings.ReminderReplanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * TODO 27.3: Вечернее_напоминание на Android (`EveningReminderScheduler`, `ReminderReceiver`, `ReminderNotifier`,
 * `AndroidReminderEffects`, `ReminderController`). До неё напоминаний нет: план пуст, пересчёт и отмена ничего
 * не делают. Вечерний диалог можно начать с главного экрана.
 */
object PendingReminders {
    /** Sensor_Service не показывает напоминание во время сессии (12.25): ничего не запланировано. */
    val session: SessionReminders = object : SessionReminders {
        private val planned = MutableStateFlow<ReminderKeyAt?>(null)
        override val nextPlanned: StateFlow<ReminderKeyAt?> = planned.asStateFlow()
        override suspend fun fire(key: ReminderKey): Boolean = false
    }

    /** `ReminderController.replan()` после смены времени или разрешения на точный будильник. */
    val replanner: ReminderReplanner = ReminderReplanner { }

    /** После «Удалить все данные»: отменить будильники и уведомления напоминаний. */
    fun cancelAll() = Unit
}
