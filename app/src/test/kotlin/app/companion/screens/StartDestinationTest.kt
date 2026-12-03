package app.companion.screens

import app.companion.core.consent.ConsentState
import app.companion.core.consent.InformedConsent
import app.companion.core.model.Language
import app.companion.core.time.Timestamp
import app.companion.ui.consent.ConsentText
import app.companion.ui.navigation.Routes
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private val ALL = listOf(Language.UK, Language.RU, Language.EN)
private const val VERSION = "consent-v1"

private fun confirmed(version: String = VERSION) = ConsentState.Initial.copy(
    informed = InformedConsent(at = Timestamp(1_700_000_000, "Europe/Kyiv"), textVersion = version, language = Language.UK),
)

class StartDestinationTest : FunSpec({
    test("first launch starts with language selection (19.2)") {
        StartDestination.of(null, ALL, ConsentState.Initial, VERSION) shouldBe StartState(Routes.LANGUAGE, null)
    }

    test("a saved language that is not available returns to language selection (19.5)") {
        StartDestination.of(Language.UK, emptyList(), confirmed(), VERSION).route shouldBe Routes.LANGUAGE
    }

    test("no consent, revoked consent or a new consent text version show the consent screen (1.1, 1.7, 1.10)") {
        StartDestination.of(Language.UK, ALL, ConsentState.Initial, VERSION) shouldBe StartState(Routes.CONSENT, Language.UK)
        StartDestination.of(Language.UK, ALL, confirmed().copy(revoked = true), VERSION).route shouldBe Routes.CONSENT
        StartDestination.of(Language.UK, ALL, confirmed("consent-v0"), VERSION).route shouldBe Routes.CONSENT
    }

    test("consent given for another privacy policy version shows the consent screen again at start (25.17, 25.18)") {
        val current = ConsentText.VERSION
        StartDestination.of(Language.UK, ALL, confirmed(current), current).route shouldBe Routes.HOME
        StartDestination.of(Language.UK, ALL, confirmed("consent-v1"), current).route shouldBe Routes.CONSENT
        StartDestination.of(Language.UK, ALL, confirmed("consent-v2+policy-0.9"), current).route shouldBe Routes.CONSENT
        StartDestination.of(Language.UK, ALL, confirmed("consent-v2+policy-1.0"), current).route shouldBe Routes.CONSENT
    }

    test("valid consent opens the home screen") {
        StartDestination.of(Language.RU, ALL, confirmed(), VERSION) shouldBe StartState(Routes.HOME, Language.RU)
    }

    test("suggested language: saved one, else the system language when available") {
        StartDestination.suggested(Language.EN, "uk-UA", ALL) shouldBe Language.EN
        StartDestination.suggested(null, "uk-UA", ALL) shouldBe Language.UK
        StartDestination.suggested(null, "de", ALL) shouldBe null
    }
})
