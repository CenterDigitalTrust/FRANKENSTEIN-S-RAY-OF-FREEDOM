package app.companion.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/** Будильники Вечернего_напоминания. Интерфейс отделяет [AndroidReminderEffects] от `AlarmManager` для JVM-тестов. */
interface ReminderAlarmPort {
    fun schedule(request: AlarmRequest)

    /** Отменяет ожидающий будильник показа. */
    fun cancelFire()

    /** Отменяет ожидающий будильник срока. */
    fun cancelDeadline()

    fun canScheduleExactAlarms(): Boolean
}

/**
 * Эффекты `ScheduleAlarm`, `CancelAlarm`, `ScheduleDeadline` на `AlarmManager` (конфликт 6, 12.1, 12.24).
 *
 * - Показ: `setExactAndAllowWhileIdle(RTC_WAKEUP, …)`, если `canScheduleExactAlarms()`, иначе `setAndAllowWhileIdle`;
 *   в настройках при этом показывается предупреждение 12.24. На API 30 всегда точный (12.26). Если разрешение отозвали между проверкой и вызовом,
 *   `SecurityException` переводит на неточный будильник. `USE_EXACT_ALARM` не используется.
 * - Срок итога «не начат»: всегда `setAndAllowWhileIdle` ([ReminderAlarms.request]).
 * - `PendingIntent.getBroadcast` явный (компонент [ReminderReceiver]), `FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT`,
 *   код запроса по типу будильника, extras — сутки D и номер показа. Поэтому одновременно ожидается не больше
 *   одного будильника показа и одного будильника срока: новый будильник того же типа заменяет прежний.
 *   `ReminderPolicy` отменяет будильник показа только для ожидаемого ключа, то есть для того, что сейчас стоит.
 */
class EveningReminderScheduler(context: Context) : ReminderAlarmPort {
    private val context = context.applicationContext
    private val alarms = this.context.getSystemService(AlarmManager::class.java)

    /**
     * На API 30 разрешения на Точный_будильник нет: `setExactAndAllowWhileIdle` доступен всегда, поэтому
     * `true` без проверки, без экрана пояснения и без предупреждения 12.24 (12.26, Д14).
     */
    override fun canScheduleExactAlarms(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return try {
            alarms?.canScheduleExactAlarms() == true
        } catch (e: RuntimeException) {
            false
        }
    }

    override fun schedule(request: AlarmRequest) {
        val manager = alarms ?: return
        val pending = broadcast(request.action, request.requestCode) { intent ->
            intent.putExtra(ReminderIntents.EXTRA_DAY, request.day.toString())
            intent.putExtra(ReminderIntents.EXTRA_ORDINAL, request.ordinal)
        }
        when (request.mode) {
            AlarmMode.EXACT -> try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, request.atMillis, pending)
            } catch (e: SecurityException) {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, request.atMillis, pending)
            }
            AlarmMode.INEXACT -> manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, request.atMillis, pending)
        }
    }

    override fun cancelFire() = cancel(ReminderIntents.ACTION_FIRE, ReminderIntents.REQUEST_FIRE)

    override fun cancelDeadline() = cancel(ReminderIntents.ACTION_DEADLINE, ReminderIntents.REQUEST_DEADLINE)

    private fun cancel(action: String, requestCode: Int) {
        val pending = broadcast(action, requestCode) {}
        alarms?.cancel(pending)
        pending.cancel()
    }

    private fun broadcast(action: String, requestCode: Int, extras: (Intent) -> Unit): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).setAction(action)
        extras(intent)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
