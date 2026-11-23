package app.companion.core.escalation

import kotlinx.coroutines.flow.Flow

/** Уведомления и экран помощи (heads-up уведомление с кнопками и HelpScreen, конфликт 5). */
interface HelpUi {
    /**
     * Оранжевый Уровень: уведомление с Кнопкой_звонка «Куратор» (18.3). [offerText] ≠ null — предложение связаться
     * текстом, когда оно не произнесено в Приватный_аудиовывод; null — предложение звучит голосом или ещё звучит.
     */
    fun showOrangeOffer(buttons: Set<ContactRole>, offerText: String?)

    /** Красный Уровень: уведомление высокого приоритета и экран помощи (18.4). null — отправка Куратору ещё идёт. */
    fun showRedHelp(buttons: Set<ContactRole>, curatorStatus: CuratorNotifyStatus?)

    /** Фраза поддержки текстом на экране помощи, без звука и без повторного сигнала (18.14, Д10). */
    fun showSupportPhrase(text: String)

    /** Сообщение «Куратор не уведомлён»; Кнопки_звонка остаются на экране (18.6). */
    fun showCuratorNotNotified()

    /** Нажата кнопка «Мне лучше». */
    val userFeelsBetter: Flow<Unit>

    /** Нажата Кнопка_звонка; набор номера запускает [EscalationManager] через [CallLauncher]. */
    val dialedRoles: Flow<ContactRole>
}
