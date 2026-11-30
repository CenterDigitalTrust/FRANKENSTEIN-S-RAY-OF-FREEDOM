package app.companion.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.companion.di.ApplicationScope
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Приёмник Вечернего_напоминания (конфликт 6).
 *
 * - Свои действия приходят только явными `PendingIntent` с `FLAG_IMMUTABLE`: будильник показа
 *   ([ReminderIntents.ACTION_FIRE]), срок итога ([ReminderIntents.ACTION_DEADLINE]), «Отложить на 1 час»
 *   ([ReminderIntents.ACTION_SNOOZE]) и смахивание ([ReminderIntents.ACTION_DISMISSED]).
 * - Системные сообщения `ACTION_TIMEZONE_CHANGED`, `ACTION_TIME_CHANGED` (`TIME_SET`) и
 *   `ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` вызывают `replan()`. В манифесте `exported="false"`:
 *   такой приёмник получает сообщения системы и самого приложения, но не других приложений.
 *   `RECEIVE_BOOT_COMPLETED` нет в 2.5: после перезагрузки план восстанавливается при запуске приложения.
 *
 * Работа с хранилищем идёт через `goAsync()` в корутине с тайм-аутом 9 с (Android даёт приёмнику около 10 с).
 * Activity отсюда не открывается: «Начать» ведёт прямо на `MainActivity` (ограничение Android 12+).
 */
class ReminderReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun reminders(): EveningReminders

        @ApplicationScope
        fun scope(): CoroutineScope
    }

    override fun onReceive(context: Context, intent: Intent) {
        val command = ReminderIntents.parse(
            action = intent.action,
            day = intent.getStringExtra(ReminderIntents.EXTRA_DAY),
            ordinal = intent.getIntExtra(ReminderIntents.EXTRA_ORDINAL, 0),
        ) ?: return
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, Dependencies::class.java)
        val reminders = deps.reminders()
        val pending = goAsync()
        deps.scope().launch {
            try {
                withTimeoutOrNull(TIMEOUT_MILLIS) {
                    when (command) {
                        ReminderCommand.Replan -> reminders.replan()
                        is ReminderCommand.Fire -> reminders.fire(command.key)
                        is ReminderCommand.Deadline -> reminders.deadline(command.day)
                        is ReminderCommand.Snooze -> reminders.snooze(command.key)
                        is ReminderCommand.Dismiss -> reminders.dismiss(command.key)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Событие потеряно; план пересчитается при следующем запуске приложения.
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 9_000L
    }
}
