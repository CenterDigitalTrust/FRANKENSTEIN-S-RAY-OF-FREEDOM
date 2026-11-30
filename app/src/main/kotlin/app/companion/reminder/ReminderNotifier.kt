package app.companion.reminder

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import app.companion.MainActivity
import app.companion.R
import app.companion.core.model.Language
import app.companion.core.reminder.ReminderKey
import app.companion.notifications.AppChannels
import app.companion.notifications.localized

/** Уведомление Вечернего_напоминания. Интерфейс отделяет [AndroidReminderEffects] от Android для JVM-тестов. */
interface ReminderNotificationPort {
    fun show(key: ReminderKey, snoozeAllowed: Boolean)
    fun cancel()
}

/**
 * Вечернее_напоминание (12.1, 12.19–12.21, конфликт 6). Канал [AppChannels.EVENING_REMINDER] (`IMPORTANCE_HIGH`),
 * `CATEGORY_REMINDER`, уведомление смахиваемое.
 *
 * - «Начать» и нажатие на уведомление — `PendingIntent.getActivity` прямо на `MainActivity` с действием
 *   [ReminderIntents.ACTION_START]: с Android 12 открыть Activity из приёмника после нажатия на уведомление
 *   (trampoline) нельзя. `MainActivity` открывает экран вечернего диалога.
 * - «Отложить на 1 час» — явный broadcast [ReminderIntents.ACTION_SNOOZE] в [ReminderReceiver], только пока
 *   отложения остались ([ReminderNotices.actions], 12.20); третье напоминание приходит только с «Начать».
 * - Смахивание — `deleteIntent` [ReminderIntents.ACTION_DISMISSED]: итог «пропущен» записывает `ReminderPolicy`.
 *   Android не отправляет `deleteIntent`, когда уведомление убирает само приложение или нажатие на него.
 *
 * Тексты спокойные и нейтральные, на Выбранном_языке. На заблокированном экране — только название приложения.
 * Все `PendingIntent` явные, с `FLAG_IMMUTABLE`.
 */
class ReminderNotifier(
    context: Context,
    private val language: () -> Language,
) : ReminderNotificationPort {
    private val context = context.applicationContext
    private val manager = this.context.getSystemService(NotificationManager::class.java)

    override fun show(key: ReminderKey, snoozeAllowed: Boolean) {
        val texts = context.localized(language())
        val title = texts.getString(R.string.reminder_title)
        val body = texts.getString(R.string.reminder_text)
        val publicVersion = Notification.Builder(context, AppChannels.EVENING_REMINDER)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(texts.getString(R.string.app_name))
            .build()
        val start = start(key)
        val builder = Notification.Builder(context, AppChannels.EVENING_REMINDER)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(start)
            .setDeleteIntent(broadcast(ReminderIntents.ACTION_DISMISSED, ReminderIntents.REQUEST_DISMISSED, key))
            .setAutoCancel(true)
            .setOngoing(false)
            .setShowWhen(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
        val icon = Icon.createWithResource(context, SMALL_ICON)
        for (action in ReminderNotices.actions(snoozeAllowed)) {
            val built = when (action) {
                ReminderAction.START ->
                    Notification.Action.Builder(icon, texts.getString(R.string.reminder_start), start)
                ReminderAction.SNOOZE ->
                    Notification.Action.Builder(
                        icon,
                        texts.getString(R.string.reminder_snooze),
                        broadcast(ReminderIntents.ACTION_SNOOZE, ReminderIntents.REQUEST_SNOOZE, key),
                    )
            }
            builder.addAction(built.build())
        }
        try {
            manager?.notify(ReminderIntents.NOTIFICATION_ID, builder.build())
        } catch (e: SecurityException) {
            // Уведомления запрещены: вечерний диалог можно начать с главного экрана.
        }
    }

    override fun cancel() {
        manager?.cancel(ReminderIntents.NOTIFICATION_ID)
    }

    private fun start(key: ReminderKey): PendingIntent = PendingIntent.getActivity(
        context,
        ReminderIntents.REQUEST_START,
        Intent(context, MainActivity::class.java)
            .setAction(ReminderIntents.ACTION_START)
            .putExtra(ReminderIntents.EXTRA_DAY, key.day.toString())
            .putExtra(ReminderIntents.EXTRA_ORDINAL, key.ordinal)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun broadcast(action: String, requestCode: Int, key: ReminderKey): PendingIntent = PendingIntent.getBroadcast(
        context,
        requestCode,
        Intent(context, ReminderReceiver::class.java)
            .setAction(action)
            .putExtra(ReminderIntents.EXTRA_DAY, key.day.toString())
            .putExtra(ReminderIntents.EXTRA_ORDINAL, key.ordinal),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        val SMALL_ICON = android.R.drawable.ic_popup_reminder
    }
}
