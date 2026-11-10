package app.companion.core.consent

import app.companion.core.model.Language
import app.companion.core.time.Timestamp
import kotlinx.serialization.Serializable

/**
 * Состояние согласий Пользователя (Требование 1).
 *
 * [informed] — Информированное_согласие; `null`, если оно не получено.
 * [revoked] — Информированное_согласие отозвано в настройках (1.8); при отзыве сессию начать нельзя.
 * [openAi] и [curatorNotify] — отдельные переключатели, выключены по умолчанию (1.11).
 */
@Serializable
data class ConsentState(
    val informed: InformedConsent? = null,
    val openAi: ToggleConsent = ToggleConsent.Off,
    val curatorNotify: ToggleConsent = ToggleConsent.Off,
    val revoked: Boolean = false,
) {
    companion object {
        /** Начальное состояние: ничего не получено, оба переключателя выключены. */
        val Initial = ConsentState()
    }
}

/** Данные подтверждённого Информированного_согласия (1.5): момент, версия текста, язык показанного текста. */
@Serializable
data class InformedConsent(
    val at: Timestamp,
    val textVersion: String,
    val language: Language,
)

/** Отдельный переключатель согласия: значение и момент последнего изменения (1.13). */
@Serializable
data class ToggleConsent(
    val enabled: Boolean,
    val changedAt: Timestamp?,
) {
    companion object {
        /** Значение по умолчанию: выключено, не менялось (1.11). */
        val Off = ToggleConsent(enabled = false, changedAt = null)
    }
}
