package app.companion.ui.consent

import app.companion.ui.privacy.PrivacyPolicy

/**
 * Версия текста согласия, сохраняемая в `InformedConsent.textVersion` (1.5, 1.10).
 * Часть `consent-v3` меняется при правке строк `consent_*`, часть `policy-…` — вместе с [PrivacyPolicy.VERSION]:
 * новая Версия_политики делает сохранённое согласие недействительным через `ConsentPolicy.isValid`,
 * и экран согласия показывается снова со снятой отметкой (1.14, 25.17, 25.18).
 */
object ConsentText {
    const val VERSION: String = "consent-v3+policy-" + PrivacyPolicy.VERSION
}
