package app.companion.escalation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.companion.core.escalation.CallLauncher
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.CuratorNotifier
import app.companion.core.escalation.HelpContacts
import app.companion.core.time.Timestamp

/**
 * TODO 27.2: заменить на `NoOpCuratorNotifier` и `EscalationModule`.
 * Канала автоматического уведомления Куратора в этой версии нет (О2): `available = false`, ничего не отправляется,
 * сеть не используется (6.8).
 */
class PendingCuratorNotifier : CuratorNotifier {
    override val available: Boolean = false
    override suspend fun notify(scenarioName: String, at: Timestamp): Boolean = false
}

/**
 * TODO 27.2: заменить на `AndroidCallLauncher`.
 * Минимальная версия: открывает системное приложение «Телефон» с номером роли (`ACTION_DIAL`, без `CALL_PHONE`, 2.5).
 * Номер не пишется в журналы. Если номер не задан или приложения «Телефон» нет, ничего не происходит.
 */
class DialCallLauncher(
    context: Context,
    private val contacts: () -> HelpContacts,
) : CallLauncher {
    private val context = context.applicationContext

    override fun dial(role: ContactRole) {
        val number = contacts().numberFor(role) ?: return
        val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // На устройстве нет приложения «Телефон»; кнопки остаются на экране.
        }
    }
}
