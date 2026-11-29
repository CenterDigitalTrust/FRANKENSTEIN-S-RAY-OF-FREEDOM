package app.companion.speech

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.media.AudioManager
import app.companion.core.model.Language
import app.companion.core.speech.DeviceAlertState
import app.companion.core.speech.NotifyEffect
import app.companion.core.speech.PromptChannel
import app.companion.core.speech.PromptNotificationTracker
import app.companion.core.speech.RingerMode
import app.companion.core.speech.SilentPromptNotifier
import java.util.concurrent.ConcurrentHashMap

/** `AudioManager.getRingerMode()` → [RingerMode]; неизвестное значение считается обычным режимом. */
fun ringerModeOf(mode: Int): RingerMode = when (mode) {
    AudioManager.RINGER_MODE_SILENT -> RingerMode.SILENT
    AudioManager.RINGER_MODE_VIBRATE -> RingerMode.VIBRATE
    else -> RingerMode.NORMAL
}

/** «Не беспокоить» включён ⇔ `getCurrentInterruptionFilter() != INTERRUPTION_FILTER_ALL` (конфликт 10). */
fun dndActiveOf(filter: Int): Boolean = filter != NotificationManager.INTERRUPTION_FILTER_ALL

/**
 * [SilentPromptNotifier] на системных уведомлениях (заменяет `AndroidFallbackNotifier`; 8.9–8.11, 8.13, 8.14, 10.13).
 *
 * Состояние устройства — `AudioManager.getRingerMode()`, `NotificationManager.getCurrentInterruptionFilter()` и
 * [LockStateMonitor]; содержимое — `SilentPromptPolicy.spec`; логика публикации и перепубликации —
 * [SilentPromptPublisher]. Каждое уведомление: свой id из [PromptNotificationTracker.PROMPT_IDS], канал из
 * [PromptChannels], `CATEGORY_REMINDER`, `VISIBILITY_PRIVATE` с нейтральной публичной версией и
 * `setGroup("prompts")`. Текст Подсказки в уведомление не попадает, пока экран заблокирован или выключен.
 * Приложение режим звука не меняет и «Не беспокоить» не обходит: нет `setBypassDnd`, вибрацию задаёт канал,
 * разрешение `VIBRATE` не нужно.
 *
 * [neutralTitle] — «Подсказка от Спутника» на Выбранном_языке из языкового набора
 * (`SilentPromptPolicy.neutralTitle(pack)`); [contentIntent] открывает Companion_App, где текст есть в
 * Записи_сессии, если процесс завершился до разблокировки (ОД6).
 */
class AndroidSilentPromptNotifier(
    context: Context,
    neutralTitle: (Language) -> String,
    private val smallIcon: Int = android.R.drawable.ic_dialog_info,
    private val contentIntent: PendingIntent? = null,
    lock: LockWatch = LockStateMonitor(context),
) : SilentPromptNotifier {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(NotificationManager::class.java)
    private val audio = appContext.getSystemService(AudioManager::class.java)

    /** Время первой публикации каждого id: перепубликация не меняет время уведомления. */
    private val postedAt = ConcurrentHashMap<Int, Long>()

    private val sink = object : PromptNotificationSink {
        override fun canPost(channel: PromptChannel): Boolean = try {
            manager.areNotificationsEnabled() && channelEnabled(PromptChannels.id(channel))
        } catch (e: RuntimeException) {
            false
        }

        override fun post(effect: NotifyEffect): Boolean = try {
            manager.notify(effect.id, build(effect))
            true
        } catch (e: RuntimeException) {
            // SecurityException без POST_NOTIFICATIONS и прочие отказы системы: Подсказка не доставлена (10.13).
            false
        }

        override fun activeIds(): Set<Int> = try {
            manager.activeNotifications.mapNotNullTo(mutableSetOf()) { status ->
                status.id.takeIf { it in PromptNotificationTracker.PROMPT_IDS && status.tag == null }
            }
        } catch (e: RuntimeException) {
            emptySet()
        }
    }

    private val publisher = SilentPromptPublisher(
        sink = sink,
        alertState = {
            DeviceAlertState(
                locked = lock.lockedNow(),
                ringer = ringerModeOf(audio.ringerMode),
                dndActive = dndActiveOf(manager.currentInterruptionFilter),
            )
        },
        lock = lock,
        neutralTitle = neutralTitle,
        now = { System.currentTimeMillis() },
    )

    override suspend fun show(text: String, language: Language): Boolean = publisher.show(text, language)

    private fun channelEnabled(id: String): Boolean {
        if (manager.getNotificationChannel(id) == null) PromptChannels.ensure(appContext)
        val channel = manager.getNotificationChannel(id) ?: return false
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun build(effect: NotifyEffect): Notification {
        val spec = effect.spec
        val channelId = PromptChannels.id(spec.channel)
        val time = if (spec.alert) {
            System.currentTimeMillis().also { postedAt[effect.id] = it }
        } else {
            postedAt[effect.id] ?: System.currentTimeMillis()
        }
        val publicVersion = Notification.Builder(appContext, channelId)
            .setSmallIcon(smallIcon)
            .setContentTitle(spec.publicTitle)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setWhen(time)
            .build()
        val builder = Notification.Builder(appContext, channelId)
            .setSmallIcon(smallIcon)
            .setContentTitle(spec.title)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setGroup(GROUP)
            .setOnlyAlertOnce(!spec.alert)
            .setAutoCancel(true)
            .setWhen(time)
            .setShowWhen(true)
        spec.text?.let { text ->
            builder.setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
        }
        contentIntent?.let(builder::setContentIntent)
        return builder.build()
    }

    companion object {
        /** Общая группа уведомлений Подсказок. */
        const val GROUP = "prompts"
    }
}
