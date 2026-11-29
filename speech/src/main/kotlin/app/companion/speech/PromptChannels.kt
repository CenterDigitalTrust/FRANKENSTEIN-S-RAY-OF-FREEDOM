package app.companion.speech

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.net.Uri
import app.companion.core.speech.PromptChannel

/** Вибрация Тихого_уведомления_подсказки: в пределах 200–500 мс (8.9, 8.10). */
const val PROMPT_VIBRATION_MS = 300L

/**
 * Каналы уведомлений Подсказок (конфликт 10). Звук и вибрацию на Android 8+ задаёт канал, поэтому
 * разрешение `VIBRATE` не нужно, а «Не беспокоить» приложение не обходит: нет `setBypassDnd`.
 *
 * - [PROMPTS] («Подсказки»): звук `res/raw/prompt_chime.ogg` 0,5 с с `USAGE_NOTIFICATION`, вибрация `[0, 300]` мс.
 * - [PROMPTS_QUIET] («Подсказки без звука»): без звука, вибрация `[0, 300]` мс.
 *
 * Оба канала `IMPORTANCE_HIGH`, на экране блокировки `VISIBILITY_PRIVATE`. После создания Пользователь может
 * изменить звук и вибрацию в настройках Android; [ensure] этого не отменяет: повторный
 * `createNotificationChannel` меняет только название и описание.
 */
object PromptChannels {
    const val PROMPTS = "prompts"
    const val PROMPTS_QUIET = "prompts_quiet"

    /** Одна вибрация [PROMPT_VIBRATION_MS] без задержки. */
    val VIBRATION_PATTERN: LongArray get() = longArrayOf(0L, PROMPT_VIBRATION_MS)

    /**
     * Звук канала [PROMPTS]: собственный короткий сигнал. Системный звук по умолчанию не используется:
     * его длительность зависит от устройства и может превысить 2 с (8.9). Чтобы перейти на системный звук,
     * замените тело на `android.provider.Settings.System.DEFAULT_NOTIFICATION_URI`. Действует только для
     * ещё не созданного канала: созданный канал свой звук не меняет.
     */
    fun soundUri(context: Context): Uri = Uri.Builder()
        .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
        .authority(context.packageName)
        .appendPath(R.raw.prompt_chime.toString())
        .build()

    fun id(channel: PromptChannel): String = when (channel) {
        PromptChannel.PROMPTS -> PROMPTS
        PromptChannel.PROMPTS_QUIET -> PROMPTS_QUIET
    }

    /**
     * Создаёт оба канала до первой публикации; безопасно вызывать повторно (например, после смены языка,
     * чтобы обновить названия). Вызывается из `SensorService.onCreate` и при необходимости из
     * [AndroidSilentPromptNotifier] перед публикацией.
     */
    fun ensure(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val prompts = NotificationChannel(
            PROMPTS,
            context.getString(R.string.prompt_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.prompt_channel_description)
            setSound(
                soundUri(context),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            applyCommon()
        }
        val quiet = NotificationChannel(
            PROMPTS_QUIET,
            context.getString(R.string.prompt_quiet_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.prompt_quiet_channel_description)
            setSound(null, null)
            applyCommon()
        }
        manager.createNotificationChannels(listOf(prompts, quiet))
    }

    private fun NotificationChannel.applyCommon() {
        enableVibration(true)
        vibrationPattern = VIBRATION_PATTERN
        lockscreenVisibility = Notification.VISIBILITY_PRIVATE
    }
}
