package app.companion.speech

import app.companion.core.model.Language
import app.companion.core.speech.DeviceAlertState
import app.companion.core.speech.NotifyEffect
import app.companion.core.speech.PromptChannel
import app.companion.core.speech.PromptNotificationTracker
import app.companion.core.speech.SilentPromptNotifier
import app.companion.core.speech.SilentPromptPolicy

/** Системные уведомления Подсказок. Методы потокобезопасны. */
interface PromptNotificationSink {
    /** Уведомления приложению разрешены и канал [channel] не отключён Пользователем. */
    fun canPost(channel: PromptChannel): Boolean

    /** Публикует или перепубликует уведомление под [NotifyEffect.id]; `false` — система отказала. */
    fun post(effect: NotifyEffect): Boolean

    /** Id уведомлений Подсказок, которые ещё показаны (`getActiveNotifications()`). */
    fun activeIds(): Set<Int>
}

/**
 * Логика Тихого_уведомления_подсказки без Android (8.9–8.11, 8.13, 8.14, 10.13; конфликты 9, 10).
 *
 * - [show]: состояние устройства [alertState] (режим звука, «Не беспокоить», блокировка) → [SilentPromptPolicy.spec]
 *   через [PromptNotificationTracker.onPost] → публикация с новым id. `false`, если уведомления запрещены,
 *   канал отключён или система отказала в публикации; тогда в трекере ничего не остаётся (10.13).
 * - Смена блокировки из [lock]: каждое ещё активное уведомление перепубликуется под тем же id с `alert = false`
 *   (`setOnlyAlertOnce`), без текста при блокировке и с полным текстом после разблокировки, в том же вызове
 *   колбэка, то есть в пределах 1 с (8.11, 8.14).
 * - [lock] работает, пока в трекере есть тексты: запускается при публикации и останавливается, когда после
 *   смены блокировки активных уведомлений Подсказок не осталось.
 *
 * Публикация и перепубликация сериализуются, поэтому смена блокировки во время [show] не оставит текст
 * на экране блокировки: после публикации состояние перечитывается и при расхождении сразу перепубликуется.
 * `getActiveNotifications()` может не сразу увидеть только что опубликованное уведомление, поэтому id,
 * опубликованные не раньше чем [RECENT_POST_MS] назад, считаются активными.
 */
class SilentPromptPublisher(
    private val sink: PromptNotificationSink,
    private val alertState: () -> DeviceAlertState,
    private val lock: LockWatch,
    private val neutralTitle: (Language) -> String,
    private val now: () -> Long,
) : SilentPromptNotifier {

    @Volatile
    private var language: Language? = null

    private val tracker = PromptNotificationTracker(neutralTitle = { neutralTitle(language ?: Language.EN) })
    private val recent = LinkedHashMap<Int, Long>()
    private val guard = Any()
    private val onLockChange: (Boolean) -> Unit = { locked -> relock(locked) }

    override suspend fun show(text: String, language: Language): Boolean = synchronized(guard) {
        this.language = language
        lock.start(onLockChange)
        val state = alertState()
        val channel = SilentPromptPolicy.spec(text, neutralTitle(language), state, alert = true).channel
        if (!sink.canPost(channel)) return@synchronized stopIfIdle(false)
        val effect = tracker.onPost(text, state)
        if (!sink.post(effect)) {
            tracker.forget(effect.id)
            return@synchronized stopIfIdle(false)
        }
        recent[effect.id] = now()
        val lockedNow = lock.lockedNow()
        if (lockedNow != state.locked) relockLocked(lockedNow)
        true
    }

    /** Id, для которых в памяти есть текст. */
    fun trackedIds(): Set<Int> = tracker.trackedIds()

    private fun relock(locked: Boolean) = synchronized(guard) { relockLocked(locked) }

    private fun relockLocked(locked: Boolean) {
        val at = now()
        recent.values.removeAll { at - it > RECENT_POST_MS }
        val active = sink.activeIds() + recent.keys
        tracker.onLockChanged(alertState().copy(locked = locked), active).forEach { sink.post(it) }
        stopIfIdle(Unit)
    }

    private fun <T> stopIfIdle(result: T): T {
        if (tracker.trackedIds().isEmpty()) lock.stop()
        return result
    }

    companion object {
        /** Сколько только что опубликованное уведомление считается активным без `getActiveNotifications()`. */
        const val RECENT_POST_MS = 1_000L
    }
}
