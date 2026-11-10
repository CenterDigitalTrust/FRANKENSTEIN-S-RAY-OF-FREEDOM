package app.companion.core.consent

import app.companion.core.time.Timestamp
import java.time.Duration
import java.time.Instant

/** Чистые правила согласия (Требование 1). */
object ConsentPolicy {

    /** Через сколько после изменения переключателя новое значение точно применяется (1.13). */
    val TOGGLE_APPLY_DELAY: Duration = Duration.ofSeconds(1)

    /**
     * Информированное_согласие действительно: получено, не отозвано и дано для текущей
     * версии текста (1.4, 1.10).
     */
    fun isValid(state: ConsentState, currentTextVersion: String): Boolean {
        val informed = state.informed ?: return false
        return !state.revoked && informed.textVersion == currentTextVersion
    }

    /**
     * Можно ли начать Запись_сессии. Зависит только от Информированного_согласия;
     * переключатели OpenAI и уведомления куратора не влияют (1.11).
     */
    fun canStartSession(state: ConsentState, currentTextVersion: String): Boolean =
        isValid(state, currentTextVersion)

    /** Нужно ли показать экран согласия вместо запуска сессии (1.4, 1.7, 1.10). */
    fun mustShowConsentScreen(state: ConsentState, currentTextVersion: String): Boolean =
        !isValid(state, currentTextVersion)

    /** Кнопка подтверждения активна только при поставленной отметке (1.3). */
    fun canConfirm(checkboxChecked: Boolean): Boolean = checkboxChecked

    /** Действующее Согласие_на_OpenAI для запроса, начатого в [requestStartedAt] (1.13). */
    fun openAiAllowed(state: ConsentState, requestStartedAt: Instant): Boolean =
        effective(state.openAi, requestStartedAt)

    /** Действующее Согласие_на_уведомление_куратора для эскалации, начатой в [startedAt] (1.13). */
    fun curatorNotifyAllowed(state: ConsentState, startedAt: Instant): Boolean =
        effective(state.curatorNotify, startedAt)

    /**
     * Значение переключателя для действия, начатого в [startedAt].
     *
     * Новое значение применяется к действиям, начатым позже чем через 1 с после
     * [ToggleConsent.changedAt] (1.13). [Timestamp] хранит время с точностью до секунды
     * (усечение вниз), поэтому граница `changedAt + 1 с` не позже реального момента
     * изменения + 1 с. Внутри окна перехода значение консервативно считается выключенным:
     * данные наружу не уходят, пока изменение не вступило в силу.
     */
    fun effective(toggle: ToggleConsent, startedAt: Instant): Boolean {
        if (!toggle.enabled) return false
        val changedAt: Timestamp = toggle.changedAt ?: return true
        return startedAt > changedAt.toInstant().plus(TOGGLE_APPLY_DELAY)
    }
}
