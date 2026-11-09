package app.companion.core.escalation

/** Открывает набор номера для роли (`ACTION_DIAL` с `tel:` в `:app`). Номер берётся из [HelpContacts]. */
interface CallLauncher {
    fun dial(role: ContactRole)
}
