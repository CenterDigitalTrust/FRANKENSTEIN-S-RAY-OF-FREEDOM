package app.companion.core.escalation

import app.companion.core.time.Timestamp

/**
 * Канал автоматического уведомления Куратора. По умолчанию в `:app` — NoOp с `available = false` (О2).
 * Передаётся только факт красного Уровня, название Сценария и время (18.5).
 */
interface CuratorNotifier {
    val available: Boolean

    /** true — уведомление доставлено. Вызывается только для красного Уровня. */
    suspend fun notify(scenarioName: String, at: Timestamp): Boolean
}
