package app.companion.ui.help

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.EscalationPolicy
import app.companion.core.escalation.HelpContacts
import app.companion.core.model.Level
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Экран помощи поверх [HelpController].
 *
 * При эскалации (оранжевый или красный Уровень) кнопки приходят из `EscalationManager`, нажатие уходит
 * в `HelpUi.dialedRoles`, а номер набирает `EscalationManager` через `CallLauncher`.
 * Если Пользователь открыл экран сам, показываются все роли с заданным номером по [EscalationPolicy]
 * (18.11, 18.13, конфликт 7), а нажатие вызывает [dial] (`ACTION_DIAL` в `:app`) без записи эскалации.
 * [contacts] читает номера только для выбора кнопок; в состояние экрана номера не попадают.
 */
class HelpViewModel(
    private val controller: HelpController,
    private val contacts: () -> HelpContacts,
    private val dial: (ContactRole) -> Unit,
    private val policy: EscalationPolicy = EscalationPolicy(),
) : ViewModel() {

    val state: StateFlow<HelpUiState> = controller.state
        .map(::withManualButtons)
        .stateIn(viewModelScope, SharingStarted.Eagerly, withManualButtons(controller.state.value))

    /** Нажата Кнопка_звонка; кнопки, которых сейчас нет на экране, игнорируются. */
    fun onCall(role: ContactRole) {
        val current = withManualButtons(controller.state.value)
        if (role !in current.buttons) return
        if (current.mode == HelpMode.NONE) dial(role) else controller.onCall(role)
    }

    fun onFeelsBetter() = controller.onFeelsBetter()

    /** Пользователь уходит с экрана. */
    fun onClose() = controller.close()

    private fun withManualButtons(s: HelpUiState): HelpUiState =
        if (s.mode != HelpMode.NONE) s else s.copy(buttons = policy.buttons(Level.RED, contacts()).toList())
}
