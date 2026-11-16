package app.companion.speech

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import app.companion.core.model.Language

/**
 * [PromptFallbackNotifier] на системных уведомлениях (8.7, 8.8): полный текст Подсказки в `BigTextStyle`.
 *
 * Канал [channelId] создаёт `:app`, настроив вибрацию через [applyFallbackVibration]: с Android 8 вибрацию
 * уведомления задаёт канал, и разрешение `VIBRATE` приложению не нужно. Без канала или без разрешения
 * `POST_NOTIFICATIONS` уведомление не показывается и [show] возвращает `false`.
 */
class AndroidFallbackNotifier(
    context: Context,
    private val channelId: String,
    private val smallIcon: Int = android.R.drawable.ic_dialog_info,
    private val notificationId: Int = DEFAULT_NOTIFICATION_ID,
) : PromptFallbackNotifier {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(NotificationManager::class.java)

    override fun show(text: String, language: Language): Boolean {
        if (!manager.areNotificationsEnabled()) return false
        val channel = manager.getNotificationChannel(channelId) ?: return false
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        val notification = Notification.Builder(appContext, channelId)
            .setSmallIcon(smallIcon)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .build()
        return try {
            manager.notify(notificationId, notification)
            true
        } catch (e: SecurityException) {
            false
        }
    }

    companion object {
        const val DEFAULT_NOTIFICATION_ID = 2201

        /** Одна вибрация [FALLBACK_VIBRATION_MS] мс без задержки. */
        val VIBRATION_PATTERN: LongArray = longArrayOf(0L, FALLBACK_VIBRATION_MS)

        /** Настраивает канал уведомлений-замен речи; вызывается из `:app` до `createNotificationChannel`. */
        fun applyFallbackVibration(channel: NotificationChannel): NotificationChannel = channel.apply {
            enableVibration(true)
            vibrationPattern = VIBRATION_PATTERN
        }
    }
}
