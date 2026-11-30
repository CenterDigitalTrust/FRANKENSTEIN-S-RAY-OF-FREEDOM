package app.companion.audio

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import app.companion.core.model.Language
import app.companion.core.speech.DeviceAnswer
import app.companion.core.speech.DeviceKey
import app.companion.core.speech.OutputDevice
import app.companion.notifications.AppChannels
import app.companion.notifications.AppIntents
import app.companion.notifications.localized
import app.companion.ui.R as UiR

/**
 * Ответ из кнопки уведомления: ключ устройства, имя для показа и ответ. Адреса устройства здесь нет.
 * Разбор и сборка Intent вынесены сюда, чтобы их можно было проверить без Android.
 */
data class AudioAnswer(val key: DeviceKey, val displayName: String, val answer: DeviceAnswer) {
    companion object {
        const val ACTION = "app.companion.audio.action.ANSWER"
        const val EXTRA_KEY = "app.companion.audio.extra.KEY"
        const val EXTRA_NAME = "app.companion.audio.extra.NAME"
        const val EXTRA_ANSWER = "app.companion.audio.extra.ANSWER"

        /** null, если действие чужое, ключ повреждён или ответ неизвестен: тогда ничего не сохраняется. */
        fun parse(action: String?, keyHex: String?, name: String?, answer: String?): AudioAnswer? {
            if (action != ACTION) return null
            val key = keyHex?.let { hex -> runCatching { DeviceKey(hex) }.getOrNull() } ?: return null
            val value = DeviceAnswer.entries.firstOrNull { it.name == answer } ?: return null
            return AudioAnswer(key, name.orEmpty(), value)
        }

        /** Код запроса `PendingIntent`: свой для каждого устройства и ответа. */
        fun requestCode(key: DeviceKey, answer: DeviceAnswer): Int = key.sha256Hex.hashCode() * 2 + answer.ordinal
    }
}

/**
 * Уведомление «„{имя устройства}“: это наушники или очки?» с кнопками «Да, наушники или очки» и
 * «Нет, колонка или другое» (конфликт 8, 8.3). Кнопки — явные `PendingIntent` на [AudioDeviceAnswerReceiver]
 * (`exported="false"`). Текст нейтральный, адрес устройства не показывается. Уведомление каждого устройства
 * имеет свой тег — `DeviceKey`, поэтому [cancel] убирает только его.
 */
class AudioDeviceQuestionNotifier(
    context: Context,
    private val language: () -> Language,
) {
    private val context = context.applicationContext
    private val manager = this.context.getSystemService(NotificationManager::class.java)

    fun show(device: OutputDevice) {
        val texts = context.localized(language())
        val name = device.displayName.trim().ifEmpty { texts.getString(UiR.string.audio_device_unnamed) }
        val title = texts.getString(UiR.string.audio_question_title, name)
        val body = texts.getString(UiR.string.audio_question_body)
        val icon = Icon.createWithResource(context, android.R.drawable.ic_lock_silent_mode_off)
        val notification = Notification.Builder(context, AppChannels.AUDIO)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(AppIntents.openApp(context, OPEN_REQUEST_CODE))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .addAction(Notification.Action.Builder(icon, texts.getString(UiR.string.audio_answer_private), answer(device, DeviceAnswer.PRIVATE)).build())
            .addAction(Notification.Action.Builder(icon, texts.getString(UiR.string.audio_answer_not_private), answer(device, DeviceAnswer.NOT_PRIVATE)).build())
            .build()
        try {
            manager?.notify(device.key.sha256Hex, NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // Уведомления запрещены: вопрос остаётся в диалоге приложения.
        }
    }

    fun cancel(key: DeviceKey) {
        manager?.cancel(key.sha256Hex, NOTIFICATION_ID)
    }

    private fun answer(device: OutputDevice, answer: DeviceAnswer): PendingIntent {
        val intent = Intent(context, AudioDeviceAnswerReceiver::class.java)
            .setAction(AudioAnswer.ACTION)
            .putExtra(AudioAnswer.EXTRA_KEY, device.key.sha256Hex)
            .putExtra(AudioAnswer.EXTRA_NAME, device.displayName)
            .putExtra(AudioAnswer.EXTRA_ANSWER, answer.name)
        return PendingIntent.getBroadcast(
            context,
            AudioAnswer.requestCode(device.key, answer),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private companion object {
        const val NOTIFICATION_ID = 1201
        const val OPEN_REQUEST_CODE = 1201
    }
}
