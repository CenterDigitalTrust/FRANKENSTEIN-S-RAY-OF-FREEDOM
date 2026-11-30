package app.companion.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import app.companion.MainActivity
import app.companion.R
import app.companion.core.model.Language
import java.util.Locale

/** Каналы уведомлений, которые создаёт `:app`. Каналы Подсказок создаёт `PromptChannels` из `:speech`. */
object AppChannels {
    /** Индикатор_датчиков Sensor_Service (4.1). Без звука: уведомление постоянное. */
    const val INDICATOR = "sensor_indicator"

    /** Сообщение о сессии, которую остановил Android (5.5). */
    const val INFO = "session_status"

    /** Вопрос «Это наушники или очки?» (конфликт 8). */
    const val AUDIO = "audio_devices"

    /**
     * Уведомления помощи: оранжевое предложение связаться с Куратором (18.3) и красный Уровень (18.4).
     * `IMPORTANCE_HIGH` — heads-up уведомление с Кнопками_звонка (конфликт 5).
     */
    const val HELP = "help_alerts"

    /** Вечернее_напоминание (12.1, конфликт 6): `IMPORTANCE_HIGH`, как у будильника. */
    const val EVENING_REMINDER = "evening_reminder"

    /** Создаёт или обновляет каналы; имена на языке системы. Пользователь может менять каналы в настройках Android. */
    fun ensure(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannels(
            listOf(
                channel(context, INDICATOR, R.string.channel_indicator_name, R.string.channel_indicator_description, NotificationManager.IMPORTANCE_LOW),
                channel(context, INFO, R.string.channel_info_name, R.string.channel_info_description, NotificationManager.IMPORTANCE_DEFAULT),
                channel(context, AUDIO, R.string.channel_audio_name, R.string.channel_audio_description, NotificationManager.IMPORTANCE_DEFAULT),
                channel(context, HELP, R.string.channel_help_name, R.string.channel_help_description, NotificationManager.IMPORTANCE_HIGH),
                channel(
                    context,
                    EVENING_REMINDER,
                    R.string.channel_reminder_name,
                    R.string.channel_reminder_description,
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            ),
        )
    }

    private fun channel(context: Context, id: String, name: Int, description: Int, importance: Int) =
        NotificationChannel(id, context.getString(name), importance).apply {
            this.description = context.getString(description)
            setShowBadge(false)
        }
}

/** Ресурсы на Выбранном_языке, а не на языке системы (19.3). */
fun Context.localized(language: Language): Context {
    val config = Configuration(resources.configuration)
    config.setLocale(Locale.forLanguageTag(language.tag))
    return createConfigurationContext(config)
}

/** Явные `PendingIntent` приложения. */
object AppIntents {
    /** Открывает Companion_App (MainActivity) поверх текущей задачи. */
    fun openApp(context: Context, requestCode: Int = 0): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
