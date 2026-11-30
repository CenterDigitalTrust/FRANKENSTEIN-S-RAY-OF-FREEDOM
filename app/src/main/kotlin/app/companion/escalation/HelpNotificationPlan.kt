package app.companion.escalation

import app.companion.core.escalation.ContactRole
import app.companion.ui.help.CuratorLine
import app.companion.ui.help.HelpMode
import app.companion.ui.help.HelpUiState

/** Уровень уведомления помощи: оранжевое предложение связаться (18.3) или красный Уровень (18.4). */
enum class HelpNoticeLevel { ORANGE, RED }

/** Кнопка уведомления помощи. Только роли: номера в уведомление не попадают (18.10). */
sealed interface HelpNoticeAction {
    data class Call(val role: ContactRole) : HelpNoticeAction
    data object FeelsBetter : HelpNoticeAction
}

/**
 * Содержимое уведомления помощи, построенное из состояния `HelpController`. Фразы поддержки сюда не входят:
 * уведомлениями они не публикуются, на экране помощи они показываются текстом (18.14, Д10).
 */
data class HelpNotice(
    val level: HelpNoticeLevel,
    val actions: List<HelpNoticeAction>,
    /** Оранжевый Уровень: предложение связаться текстом (18.3); null — нейтральный текст из ресурсов. */
    val offerText: String?,
    /** «Куратор не уведомлён» (18.6). */
    val curatorNotNotified: Boolean,
) {
    companion object {
        /** Android показывает в развёрнутом уведомлении не больше трёх кнопок. */
        const val MAX_ACTIONS = 3

        /**
         * Если Кнопок_звонка красного Уровня больше [MAX_ACTIONS], в уведомление попадают роли в этом порядке
         * предпочтения; полный набор всегда есть на экране помощи, который открывается нажатием на уведомление.
         */
        val RED_PRIORITY = listOf(ContactRole.CURATOR, ContactRole.TRUSTED_PERSON, ContactRole.EMERGENCY, ContactRole.HELPLINE)

        /** null — эскалации нет (экран открыт Пользователем или закрыт): уведомления помощи не нужны. */
        fun of(state: HelpUiState): HelpNotice? = when (state.mode) {
            HelpMode.NONE -> null
            HelpMode.ORANGE_OFFER -> HelpNotice(
                level = HelpNoticeLevel.ORANGE,
                actions = state.buttons.take(MAX_ACTIONS).map { HelpNoticeAction.Call(it) },
                offerText = state.offerText?.takeIf { it.isNotBlank() },
                curatorNotNotified = false,
            )
            HelpMode.RED_HELP -> {
                val chosen = RED_PRIORITY.filter { it in state.buttons }.take(MAX_ACTIONS).toSet()
                val calls = state.buttons.filter { it in chosen }.map { HelpNoticeAction.Call(it) }
                val feelsBetter = state.showFeelsBetter && !state.feelsBetter && calls.size < MAX_ACTIONS
                HelpNotice(
                    level = HelpNoticeLevel.RED,
                    actions = if (feelsBetter) calls + HelpNoticeAction.FeelsBetter else calls,
                    offerText = null,
                    curatorNotNotified = state.curator == CuratorLine.NOT_NOTIFIED,
                )
            }
        }
    }
}

/** Что сделать с уведомлениями помощи. */
sealed interface HelpNotificationStep {
    /**
     * Показать [notice] с идентификатором [id]. [fresh] — новый эпизод: прежние уведомления помощи убираются,
     * новое уведомление звучит и всплывает (heads-up). Иначе то же уведомление обновляется без повторного
     * сигнала (`setOnlyAlertOnce`, 18.14). [openScreen] — открыть экран помощи, если приложение на переднем плане
     * (конфликт 5).
     */
    data class Post(val id: Int, val notice: HelpNotice, val fresh: Boolean, val openScreen: Boolean) : HelpNotificationStep

    /** Убрать уведомления помощи: Пользователь закрыл экран помощи. */
    data object Clear : HelpNotificationStep

    /** Ничего не менять. */
    data object Keep : HelpNotificationStep
}

/**
 * Решает, когда показать новое уведомление помощи, а когда обновить уже показанное. Без Android,
 * поэтому проверяется JVM-тестами. Не потокобезопасен: `HelpNotifier` вызывает его под блокировкой.
 *
 * - Красный Уровень: всегда новое уведомление с [RED_ID] и открытие экрана помощи (18.4, конфликт 5).
 * - Оранжевый Уровень: новое уведомление с [ORANGE_ID] (18.3). Если `EscalationManager` вызывает
 *   `showOrangeOffer` второй раз с текстом после оборванного голосового предложения, обновляется то же
 *   уведомление без нового сигнала. Второй вызов узнаётся так: показано оранжевое уведомление без текста
 *   с теми же кнопками, и с его показа прошло не больше [orangeUpdateWindowMillis].
 * - Пока открыт красный Уровень, оранжевое предложение уведомление не меняет (как и в `HelpController`).
 * - Изменения состояния без новой эскалации («Мне лучше», «Куратор не уведомлён») обновляют показанное
 *   уведомление без сигнала; закрытие экрана помощи убирает уведомления.
 */
class HelpNotificationPlanner(
    private val orangeUpdateWindowMillis: Long = ORANGE_UPDATE_WINDOW_MILLIS,
) {
    private var shown: HelpNotice? = null
    private var shownAtMillis: Long = 0

    /** После `HelpController.showOrangeOffer`; [state] — состояние контроллера после вызова. */
    fun onOrange(state: HelpUiState, nowMillis: Long): HelpNotificationStep {
        val notice = HelpNotice.of(state)
        if (notice?.level != HelpNoticeLevel.ORANGE) return HelpNotificationStep.Keep
        val previous = shown
        val textAdded = previous != null &&
            previous.level == HelpNoticeLevel.ORANGE &&
            previous.offerText == null &&
            notice.offerText != null &&
            previous.actions == notice.actions &&
            nowMillis - shownAtMillis in 0..orangeUpdateWindowMillis
        shown = notice
        if (!textAdded) shownAtMillis = nowMillis
        return HelpNotificationStep.Post(ORANGE_ID, notice, fresh = !textAdded, openScreen = false)
    }

    /** После `HelpController.showRedHelp`. */
    fun onRed(state: HelpUiState, nowMillis: Long): HelpNotificationStep {
        val notice = HelpNotice.of(state)
        if (notice?.level != HelpNoticeLevel.RED) return HelpNotificationStep.Keep
        shown = notice
        shownAtMillis = nowMillis
        return HelpNotificationStep.Post(RED_ID, notice, fresh = true, openScreen = true)
    }

    /** Любое другое изменение состояния `HelpController`: новых эпизодов здесь не бывает. */
    fun onState(state: HelpUiState): HelpNotificationStep {
        val notice = HelpNotice.of(state)
        val previous = shown ?: return HelpNotificationStep.Keep
        if (notice == null) {
            shown = null
            return HelpNotificationStep.Clear
        }
        if (notice.level != previous.level || notice == previous) return HelpNotificationStep.Keep
        shown = notice
        return HelpNotificationStep.Post(idOf(notice.level), notice, fresh = false, openScreen = false)
    }

    companion object {
        const val ORANGE_ID = 1401
        const val RED_ID = 1402
        const val ORANGE_UPDATE_WINDOW_MILLIS = 60_000L

        fun idOf(level: HelpNoticeLevel): Int = when (level) {
            HelpNoticeLevel.ORANGE -> ORANGE_ID
            HelpNoticeLevel.RED -> RED_ID
        }
    }
}

/** Запрос из уведомления помощи. */
sealed interface HelpRequest {
    /** Открыть экран помощи (нажатие на уведомление). */
    data object Open : HelpRequest

    /** Кнопка_звонка: открыть экран помощи и набор номера роли через `HelpController.onCall`. */
    data class Call(val role: ContactRole) : HelpRequest

    /** «Мне лучше» (18.8). */
    data object FeelsBetter : HelpRequest
}

/** Действия и extras явных `PendingIntent` уведомления помощи. Разбор вынесен сюда для JVM-тестов. */
object HelpRequests {
    const val ACTION_OPEN = "app.companion.help.action.OPEN"
    const val ACTION_CALL = "app.companion.help.action.CALL"
    const val ACTION_FEELS_BETTER = "app.companion.help.action.FEELS_BETTER"
    const val EXTRA_ROLE = "app.companion.help.extra.ROLE"

    /** null — действие чужое или роль неизвестна: ничего не делается. */
    fun parse(action: String?, role: String?): HelpRequest? = when (action) {
        ACTION_OPEN -> HelpRequest.Open
        ACTION_FEELS_BETTER -> HelpRequest.FeelsBetter
        ACTION_CALL -> ContactRole.entries.firstOrNull { it.name == role }?.let { HelpRequest.Call(it) }
        else -> null
    }

    /** Код запроса `PendingIntent`: свой для каждой кнопки, чтобы extras разных ролей не смешивались. */
    fun requestCode(request: HelpRequest): Int = when (request) {
        HelpRequest.Open -> 1410
        HelpRequest.FeelsBetter -> 1411
        is HelpRequest.Call -> 1420 + request.role.ordinal
    }
}
