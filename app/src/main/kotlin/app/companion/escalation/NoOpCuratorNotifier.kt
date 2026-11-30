package app.companion.escalation

import app.companion.core.escalation.CuratorNotifier
import app.companion.core.time.Timestamp

/**
 * Канала автоматического уведомления Куратора в версии для хакатона нет (О2): сервера нет.
 * `available = false`, поэтому `EscalationManager` не вызывает [notify], а в записи статус «не включено»;
 * переключатель Согласия_на_уведомление_куратора в настройках неактивен. Ничего не отправляется, сеть
 * не используется (6.8).
 */
class NoOpCuratorNotifier : CuratorNotifier {
    override val available: Boolean = false

    override suspend fun notify(scenarioName: String, at: Timestamp): Boolean = false
}
