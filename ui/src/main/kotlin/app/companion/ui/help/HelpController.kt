package app.companion.ui.help

import app.companion.core.escalation.ContactRole
import app.companion.core.escalation.CuratorNotifyStatus
import app.companion.core.escalation.HelpUi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Что показывает экран помощи. */
enum class HelpMode {
    /** Экран открыт Пользователем сам, без эскалации. */
    NONE,

    /** Оранжевый Уровень: только кнопка «Куратор» (18.3). */
    ORANGE_OFFER,

    /** Красный Уровень: все заданные Кнопки_звонка и «Мне лучше» (18.4, 18.8). */
    RED_HELP,
}

/** Строка о уведомлении Куратора (18.6, 18.10). */
enum class CuratorLine {
    /** Уведомление не включено или итог ещё неизвестен. */
    NONE,
    SENT,

    /** «Куратор не уведомлён»; Кнопки_звонка остаются (18.6). */
    NOT_NOTIFIED,
}

/** Состояние экрана помощи. Содержит только роли, номеров телефонов здесь нет (18.10). */
data class HelpUiState(
    val mode: HelpMode = HelpMode.NONE,
    /** Кнопки_звонка в порядке «Куратор», «Доверенное лицо», «Линия помощи», «Экстренные службы». */
    val buttons: List<ContactRole> = emptyList(),
    val curator: CuratorLine = CuratorLine.NONE,
    /** Нажата «Мне лучше». */
    val feelsBetter: Boolean = false,
    /** Показывать кнопку «Мне лучше» (только красный Уровень, 18.8). */
    val showFeelsBetter: Boolean = false,
    /**
     * Последняя фраза поддержки красного Уровня, показанная текстом, потому что она не прозвучала
     * в Приватный_аудиовывод (18.14, Д10). Текст из `lang/<язык>.json`, уже прошедший Response_Filter.
     */
    val supportPhrase: String? = null,
    /** Предложение связаться с Куратором текстом на оранжевом Уровне (18.3); null — оно звучит голосом. */
    val offerText: String? = null,
)

/**
 * Реализация [HelpUi] для экрана помощи. Живёт столько же, сколько процесс: `:app` создаёт один экземпляр,
 * передаёт его в `EscalationManager` (обычно вместе с heads-up уведомлением, конфликт 5) и в [HelpViewModel].
 *
 * Номер набирает `EscalationManager` через `CallLauncher`, когда получает роль из [dialedRoles],
 * поэтому здесь набора номера нет. Кнопки уведомления могут вызывать [onCall] и [onFeelsBetter] напрямую.
 */
class HelpController : HelpUi {
    private val mutableState = MutableStateFlow(HelpUiState())
    val state: StateFlow<HelpUiState> = mutableState.asStateFlow()

    private val feelsBetterEvents = MutableSharedFlow<Unit>(extraBufferCapacity = EVENT_BUFFER)
    private val dialEvents = MutableSharedFlow<ContactRole>(extraBufferCapacity = EVENT_BUFFER)

    override val userFeelsBetter: Flow<Unit> = feelsBetterEvents.asSharedFlow()
    override val dialedRoles: Flow<ContactRole> = dialEvents.asSharedFlow()

    /**
     * Оранжевый Уровень (18.3). [offerText] ≠ null — предложение связаться показывается текстом рядом с кнопкой
     * «Куратор». После оборванного голосового предложения `EscalationManager` вызывает метод второй раз с текстом:
     * состояние просто обновляется. Открытый экран красного Уровня оранжевое предложение не заменяет:
     * на нём уже есть кнопка «Куратор» и остальные Кнопки_звонка.
     */
    override fun showOrangeOffer(buttons: Set<ContactRole>, offerText: String?) {
        mutableState.update { current ->
            if (current.mode == HelpMode.RED_HELP) {
                current
            } else {
                HelpUiState(
                    mode = HelpMode.ORANGE_OFFER,
                    buttons = ordered(buttons),
                    offerText = offerText?.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    /**
     * Фраза поддержки текстом, без звука (18.14, Д10). Хранится только последняя фраза. Вне экрана
     * красного Уровня (например, Пользователь уже закрыл экран) фраза не сохраняется, чтобы не появиться
     * при следующем открытии экрана без эскалации.
     */
    override fun showSupportPhrase(text: String) {
        if (text.isBlank()) return
        mutableState.update { current ->
            if (current.mode == HelpMode.RED_HELP) current.copy(supportPhrase = text) else current
        }
    }

    override fun showRedHelp(buttons: Set<ContactRole>, curatorStatus: CuratorNotifyStatus?) {
        mutableState.value = HelpUiState(
            mode = HelpMode.RED_HELP,
            buttons = ordered(buttons),
            curator = when (curatorStatus) {
                CuratorNotifyStatus.SENT -> CuratorLine.SENT
                CuratorNotifyStatus.NOT_DELIVERED -> CuratorLine.NOT_NOTIFIED
                CuratorNotifyStatus.NOT_ENABLED, null -> CuratorLine.NONE
            },
            showFeelsBetter = true,
        )
    }

    override fun showCuratorNotNotified() {
        mutableState.update { it.copy(curator = CuratorLine.NOT_NOTIFIED) }
    }

    /**
     * Нажата Кнопка_звонка эскалации. Роль уходит в [dialedRoles]: фразы поддержки останавливаются,
     * нажатие записывается, номер набирается. Возвращает false, если такой кнопки сейчас нет.
     */
    fun onCall(role: ContactRole): Boolean {
        val current = mutableState.value
        if (current.mode == HelpMode.NONE || role !in current.buttons) return false
        dialEvents.tryEmit(role)
        return true
    }

    /** «Мне лучше»: фразы поддержки останавливаются (18.8), кнопки остаются на экране. */
    fun onFeelsBetter() {
        mutableState.update { it.copy(feelsBetter = true) }
        feelsBetterEvents.tryEmit(Unit)
    }

    /** Пользователь закрыл экран: следующее открытие без эскалации начинается с чистого состояния. */
    fun close() {
        mutableState.value = HelpUiState()
    }

    private fun ordered(buttons: Set<ContactRole>): List<ContactRole> = ContactRole.entries.filter { it in buttons }

    private companion object {
        const val EVENT_BUFFER = 16
    }
}
