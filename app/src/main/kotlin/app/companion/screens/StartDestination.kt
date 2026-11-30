package app.companion.screens

import app.companion.core.consent.ConsentPolicy
import app.companion.core.consent.ConsentState
import app.companion.core.model.Language
import app.companion.ui.navigation.Routes

/** С какого экрана начинается навигация и какой язык уже выбран. */
data class StartState(val route: String, val language: Language?)

object StartDestination {
    /**
     * `language` при первом запуске или если сохранённого языка нет среди доступных (19.2, 19.5);
     * `consent`, если согласие не получено, отозвано или дано для другой версии текста (1.1, 1.7, 1.10);
     * иначе `home`.
     */
    fun of(saved: Language?, available: List<Language>, consent: ConsentState, textVersion: String): StartState {
        val language = saved?.takeIf { it in available }
        val route = when {
            language == null -> Routes.LANGUAGE
            ConsentPolicy.mustShowConsentScreen(consent, textVersion) -> Routes.CONSENT
            else -> Routes.HOME
        }
        return StartState(route, language)
    }

    /** Язык, предложенный на экране выбора: сохранённый, иначе язык системы, если он доступен. */
    fun suggested(saved: Language?, systemTag: String, available: List<Language>): Language? =
        saved?.takeIf { it in available } ?: available.firstOrNull { it.tag == systemTag.substringBefore('-').lowercase() }
}
