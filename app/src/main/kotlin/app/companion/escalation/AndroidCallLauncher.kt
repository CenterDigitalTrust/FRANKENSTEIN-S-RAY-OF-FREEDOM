package app.companion.escalation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.companion.core.escalation.CallLauncher
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.HelpContacts

/**
 * Кнопка_звонка: открывает системное приложение «Телефон» с подставленным номером роли (`ACTION_DIAL`).
 * Звонок начинает сам Пользователь, поэтому разрешение `CALL_PHONE` не нужно (2.5).
 *
 * Номер берётся из [contacts] в момент нажатия: Куратор и Доверенное_лицо из настроек, линия помощи и
 * экстренные службы из Конфигурации_контактов_помощи (18.12). Номер не пишется в журналы и записи (18.10).
 * Если номер не задан или приложения «Телефон» нет, ничего не происходит: кнопки остаются на экране.
 */
class AndroidCallLauncher(
    context: Context,
    private val contacts: () -> HelpContacts,
) : CallLauncher {
    private val context = context.applicationContext

    override fun dial(role: ContactRole) {
        val number = contacts().numberFor(role)?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // На устройстве нет приложения «Телефон».
        } catch (e: SecurityException) {
            // Система не дала открыть «Телефон» из фона; кнопки остаются на экране помощи.
        }
    }
}
