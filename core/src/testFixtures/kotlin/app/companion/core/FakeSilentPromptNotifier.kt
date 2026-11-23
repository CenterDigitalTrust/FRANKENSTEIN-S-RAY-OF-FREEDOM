package app.companion.core

import app.companion.core.model.Language
import app.companion.core.speech.SilentPromptNotifier
import kotlinx.coroutines.delay

/**
 * Программируемый [SilentPromptNotifier]: [accept] `false` — публикация отклонена (уведомления запрещены),
 * [delayMs] — задержка публикации через `delay`. Каждый вызов пишется в [shown] с отметкой [now] в мс.
 */
class FakeSilentPromptNotifier(
    var accept: Boolean = true,
    var delayMs: Long = 0,
    private val now: () -> Long = { 0L },
) : SilentPromptNotifier {
    data class Shown(val text: String, val language: Language, val atMs: Long)

    private val lock = Any()
    private val log = mutableListOf<Shown>()

    /** Все вызовы [show] в порядке поступления, включая отклонённые. */
    val shown: List<Shown> get() = synchronized(lock) { log.toList() }

    override suspend fun show(text: String, language: Language): Boolean {
        synchronized(lock) { log += Shown(text, language, now()) }
        if (delayMs > 0) delay(delayMs)
        return accept
    }
}
