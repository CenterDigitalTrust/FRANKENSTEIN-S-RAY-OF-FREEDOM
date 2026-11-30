package app.companion.notifications

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import app.companion.R
import app.companion.core.model.Language

/**
 * Уведомление после запуска процесса, если прошлую Активную_сессию остановил Android (5.5): данные сохранены,
 * можно начать новую сессию. Нажатие открывает Companion_App; сессия сама не начинается (3.1).
 */
class InterruptedSessionNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun show(language: Language) {
        val texts = context.localized(language)
        val notification = Notification.Builder(context, AppChannels.INFO)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(texts.getString(R.string.interrupted_title))
            .setContentText(texts.getString(R.string.interrupted_text))
            .setStyle(Notification.BigTextStyle().bigText(texts.getString(R.string.interrupted_text)))
            .setContentIntent(AppIntents.openApp(context, REQUEST_CODE))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        try {
            manager?.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // Уведомления запрещены: сообщение остаётся на главном экране (HomeUiState.interrupted).
        }
    }

    fun cancel() {
        manager?.cancel(NOTIFICATION_ID)
    }

    private companion object {
        const val NOTIFICATION_ID = 1101
        const val REQUEST_CODE = 1101
    }
}
